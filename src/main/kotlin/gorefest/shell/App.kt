package gorefest.shell

import gorefest.core.GameDayId
import gorefest.core.gameday.GameDaySummary
import gorefest.core.datepoll.DatePollBoard
import gorefest.core.datepoll.DatePolls
import gorefest.core.gamenight.GameNightBoard
import gorefest.core.gamenight.GameNights
import gorefest.core.gameday.BringRequests
import gorefest.core.gameday.GameDayBringRequests
import gorefest.core.gameday.GameDays
import gorefest.core.gameday.Plays
import gorefest.core.gameday.GameDayPlays
import gorefest.core.gameday.GameDayShelves
import gorefest.core.gameday.Shelves
import gorefest.core.matching.Matcher
import gorefest.core.player.BggAccounts
import gorefest.core.player.Explainers
import gorefest.core.player.GameExplainers
import gorefest.core.player.LinkedBggAccounts
import gorefest.core.taste.FeatureModel
import gorefest.core.taste.Predictor
import gorefest.core.taste.PlayerTastes
import gorefest.core.taste.TasteModel
import gorefest.core.taste.Tastes
import gorefest.core.taste.Wizard
import gorefest.shell.account.AccountRequests
import gorefest.shell.account.Newcomers
import gorefest.shell.account.InactiveAccounts
import gorefest.shell.account.PersonalDataExport
import gorefest.shell.auth.AccountEraser
import gorefest.shell.auth.AdminNotifier
import gorefest.shell.auth.EmailChange
import gorefest.shell.auth.Login
import gorefest.shell.auth.MailAdminNotifier
import gorefest.shell.auth.FallbackNotifier
import gorefest.shell.auth.Mailer
import gorefest.shell.bgg.BggApi
import gorefest.shell.bgg.BggGateway
import gorefest.shell.bgg.BggUsernameKey
import gorefest.shell.bgg.Catalog
import gorefest.shell.bgg.UnlistedGames
import gorefest.shell.bgg.CollectionSync
import gorefest.shell.bgg.GameSearch
import gorefest.shell.db.Database
import gorefest.shell.eventstore.CommandHandler
import gorefest.shell.eventstore.EventStore
import gorefest.shell.eventstore.Projector
import gorefest.shell.gameday.GameDayCloser
import gorefest.shell.gameday.InviteLinks
import gorefest.shell.gameday.TitleGenerator
import gorefest.shell.gameday.RecapMailer
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import kotlin.random.Random

/** Everything the web layer needs, wired once at startup. */
class App(
    val db: Database,
    val clock: Clock,
    val ids: IdGenerator = IdGenerator.random,
    val config: AppConfig = AppConfig.dev(),
    val mailer: Mailer,
    val bggApi: BggApi,
    bggInterval: Duration = Duration.ofSeconds(5),
    bggRetry: Duration = Duration.ofSeconds(5),
    random: Random = Random.Default,
    /** Where news for the admin goes first (a chat webhook); the admin's mail is the fallback and the default. */
    adminNotifier: AdminNotifier? = null,
) {
    /** Background work (the BGG worker); cancelled by [stop]. */
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> LoggerFactory.getLogger(App::class.java).error("Background job failed", e) },
    )

    val store = EventStore()
    private val gameDayProjector = Projector(GameDays, db, store)
    private val bggAccountProjector = Projector(BggAccounts, db, store)
    private val shelfProjector = Projector(Shelves, db, store)
    private val bringRequestProjector = Projector(BringRequests, db, store)
    private val tasteProjector = Projector(Tastes, db, store)
    private val explainerProjector = Projector(Explainers, db, store)
    private val playProjector = Projector(Plays, db, store)
    private val datePollProjector = Projector(DatePolls, db, store)
    private val gameNightProjector = Projector(GameNights, db, store)
    private val projectors = listOf(gameDayProjector, bggAccountProjector, shelfProjector, bringRequestProjector, tasteProjector, explainerProjector, playProjector, datePollProjector, gameNightProjector)

    /** Read models: the latest snapshot of each projection, kept current by [commands] and [start]. */
    val gameDaysById: Map<GameDayId, GameDaySummary> get() = gameDayProjector.state
    val bggAccounts: LinkedBggAccounts get() = bggAccountProjector.state
    val shelves: GameDayShelves get() = shelfProjector.state
    val bringRequests: GameDayBringRequests get() = bringRequestProjector.state
    val tastes: PlayerTastes get() = tasteProjector.state
    val explainers: GameExplainers get() = explainerProjector.state
    val plays: GameDayPlays get() = playProjector.state
    val datePolls: DatePollBoard get() = datePollProjector.state
    val gameNights: GameNightBoard get() = gameNightProjector.state

    val commands = CommandHandler(db, store, afterAppend = { catchUp() })

    /** How the admin hears things: the chat webhook if there is one, else mail. */
    private val admin: AdminNotifier = MailAdminNotifier(mailer, config, clock).let { mail -> adminNotifier?.let { FallbackNotifier(it, mail) } ?: mail }

    val login = Login(db, commands, mailer, config, clock, ids, admin = admin)
    val accountEraser = AccountEraser(db, commands, admin, login.players)
    val inactiveAccounts = InactiveAccounts(
        db, login.players, accountEraser, mailer, config, clock,
        hostsUpcomingGameDay = { player -> gameDaysById.values.any { it.host == player && !it.closed } },
    )
    val emailChange = EmailChange(db, login.players, mailer, config, clock)
    val newcomers = Newcomers(db, login.players, accountEraser, mailer, clock)
    val accountRequests = AccountRequests(db, login.players, admin, accountEraser, mailer, config, clock)
    val invites = InviteLinks(config.secretKey)
    val titles = TitleGenerator(random)
    val bgg = BggGateway(bggApi, bggInterval)
    val bggUsernameKey = BggUsernameKey(config.secretKey)
    val catalog = Catalog(db)
    val unlistedGames = UnlistedGames(db, catalog)
    val collectionSync = CollectionSync(db, bgg, catalog, clock, scope, bggRetry)
    val gameSearch = GameSearch(catalog, bgg, clock)
    val personalData = PersonalDataExport(db, store, login.players, collectionSync, catalog, unlistedGames, gameDays = { gameDaysById }, datePolls = { datePolls })

    /** The taste model in use: v1 (features) since it beat v0 on replay. Swap here to compare versions. */
    val tasteModel: TasteModel = FeatureModel(catalog::get)
    val wizard = Wizard(tasteModel)
    val topUpWizard = Wizard(tasteModel, minPairs = 3, maxPairs = 5)
    val predictor = Predictor(tasteModel)
    val matcher = Matcher(predictor)
    val closer = GameDayCloser(
        commands, gameDays = { gameDaysById },
        recaps = RecapMailer(db, login.players, plays = { plays }, catalog, mailer, config, clock),
        clock, scope,
    )

    suspend fun start() {
        db.migrate()
        catchUp()
        catalog.load()
        bgg.start(scope)
    }

    /** Background jobs that shouldn't run in tests: the periodic collection refresh. */
    fun startBackgroundJobs() {
        collectionSync.startRefreshing()
        closer.start()
        login.startPurging(scope)
        inactiveAccounts.start(scope)
    }

    fun stop() = scope.cancel()

    /** How fast these players play compared to BGG's box times, learned from all their play logs. */
    fun groupSpeed(players: List<gorefest.core.PlayerId>): Double =
        gorefest.core.gameday.groupSpeed(plays.all, catalog::get, players)

    /** Bring every read model up to date with the log; for code that appends events outside [commands]. */
    suspend fun catchUp() = projectors.forEach { it.catchUp() }
}
