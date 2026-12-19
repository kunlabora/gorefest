package gorefest.shell.web.checkpoint

import gorefest.contract.Obligation
import gorefest.core.Basis
import gorefest.core.ComparisonRecorded
import gorefest.core.ComparisonResult
import gorefest.core.GameBrought
import gorefest.core.GameDayEnded
import gorefest.core.GamePlayStatusDeclared
import gorefest.core.PlayLogged
import gorefest.core.GameDayCancelled
import gorefest.shell.web.checkpoint.JUST_YOU
import gorefest.shell.web.checkpoint.tooFew
import gorefest.core.PlayerErased
import gorefest.core.PlayerId
import gorefest.core.PlayerJoined
import gorefest.core.gameday.anna
import gorefest.core.gameday.gameDayCreated
import gorefest.core.gameday.gorefest7
import gorefest.shell.bgg.DevCatalog
import gorefest.shell.web.TestApp
import gorefest.shell.web.components.notice
import gorefest.shell.web.components.page
import gorefest.shell.web.fragment
import gorefest.shell.web.htmxPost
import gorefest.shell.web.one
import gorefest.shell.web.page
import gorefest.shell.web.shouldReplace
import gorefest.shell.web.suggestions.suggestions
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.client.request.header
import io.ktor.http.HttpStatusCode
import io.ktor.http.parameters
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Duration
import kotlin.uuid.Uuid

class CheckpointRoutesTest {
    private val test = TestApp()
    private val app = test.app
    private val kimId = PlayerId(Uuid.random())
    private lateinit var kim: String
    private fun id(name: String) = DevCatalog.games.first { it.name == name }.id
    private val azul = id("Azul")
    private val cascadia = id("Cascadia")

    @BeforeEach
    fun reset(): Unit = kotlinx.coroutines.runBlocking {
        test.reset()
        kim = test.loggedIn("Kim", id = kimId)
        test.loggedIn("Anna", id = anna)
        app.catalog.put(DevCatalog.games, test.clock.instant())
        given(gameDayCreated(host = anna), PlayerJoined(gorefest7, anna), PlayerJoined(gorefest7, kimId), GameBrought(gorefest7, anna, azul), GameBrought(gorefest7, anna, cascadia))
        // The game day is on 27 September; it's now 12:00 in Brussels that day.
        test.clock.advance(Duration.ofDays(3))
    }

    private suspend fun given(vararg events: gorefest.core.Event) {
        app.db.transaction { app.store.append(events.toList()) }
        app.catchUp()
    }

    private val log = "/gamedays/$gorefest7/log"

    @Test
    @Obligation("PL-8")
    fun `on the day, someone with no taste yet is still offered the taste round, with the log one tap away`() = test.webTest(session = kim) { client ->
        val page = client.get("/gamedays/$gorefest7").page()

        page.one(".gf-next a").attr("href") shouldBe "/gamedays/$gorefest7/taste"
        page.one(".gf-hub__hero a[href=$log]").text() shouldBe "Log a game"
    }

    @Test
    @Obligation("PL-8")
    fun `on the day, once there is a taste the hub asks what you played`() = test.webTest(session = kim) { client ->
        given(*Array(10) { ComparisonRecorded(kimId, azul, cascadia, ComparisonResult.A, Basis.VIBE, test.clock.instant()) })

        val next = client.get("/gamedays/$gorefest7").page().one(".gf-next")

        next.one(".gf-kicker").text() shouldBe "Lunch checkpoint"
        next.one("a").attr("href") shouldBe log
    }

    @Test
    @Obligation("PL-19")
    fun `the log form offers the shelf, me at the table and a duration`() = test.webTest(session = kim) { client ->
        val form = client.get(log).page().one("#log-form")

        form.select(".gf-tile .gf-tile__name").map { it.text() } shouldBe listOf("Azul", "Cascadia")
        form.one("input[name=game][checked]").`val`() shouldBe azul.toString()
        form.select("input[name=players][checked]").map { it.`val`() } shouldBe listOf(kimId.toString())
        form.one("input[name=duration][checked]").`val`() shouldBe "45m"
    }

    @Test
    @Obligation("PL-7")
    fun `the log page has three numbered steps, a summary card and a dock that submit the same form`() = test.webTest(session = kim) { client ->
        val page = client.get(log).page()

        page.one(".gf-nav a[aria-current=page]").text() shouldBe "Game days"
        page.select("#log-form .gf-stepper__item .gf-stepper__title").map { it.text() } shouldBe listOf("Who played?", "The game", "Roughly how long?")
        val summary = page.one("#log-form .gf-log__summary")
        summary.one("[data-log=game]").text() shouldBe "Azul"
        summary.one("[data-log=about]").text() shouldBe "1 player · about 45 min"
        summary.one("button[type=submit]").text() shouldBe "Log it"
        // On a phone the dock holds the button and says what will be logged; the hyperscript keeps both current.
        page.one(".gf-dock.gf-phone-only button").attr("form") shouldBe "log-form"
        page.one(".gf-dock [data-log=dock]").text() shouldBe "Just you? Log Azul · 1 player · 45m"
        page.one("#log-form").attr("_") shouldContain "on change call gorefestLogSummary(me)"
    }

    @Test
    @Obligation("PL-12")
    fun `the quick question page keeps the shell and the duel`() = test.webTest(session = kim) { client ->
        val logged = client.htmxPost(log, parameters { append("game", azul.toString()); append("players", kimId.toString()); append("players", anna.toString()); append("duration", "45m") })
        given(GamePlayStatusDeclared(kimId, cascadia, played = true))

        val page = client.get(logged.headers["HX-Redirect"]!!).page()

        page.one(".gf-nav a[aria-current=page]").text() shouldBe "Game days"
        page.select(".gf-pick__name").map { it.text() } shouldBe listOf("Azul", "Cascadia")
    }

    @Test
    @Obligation("A11Y-3")
    fun `the game tiles to log are one group that asks which game, on the shelf and in a search`() = test.webTest(session = kim) { client ->
        val form = client.get(log).page().one("#log-form")
        val results = client.get("$log/search?q=brass").fragment()

        listOf(form, results).forEach { html ->
            html.select("input[name=game]").map { input -> input.parents().first { it.attr("role") == "group" }.attr("aria-label") }.toSet() shouldBe
                setOf("Which game did you play?")
        }
    }

    @Test
    @Obligation("PL-19")
    fun `a game that isn't on the shelf can be found by search and logged`() = test.webTest(session = kim) { client ->
        val form = client.get(log).page().one("#log-form")
        form.one("input[type=search]").attr("hx-get") shouldBe "$log/search"
        form.one("input[type=search]").attr("hx-target") shouldBe "#log-search-results"
        form.one(".gf-search .gf-spin.htmx-indicator")

        // Shelf games are tiles already, so the results only add others.
        val results = client.get("$log/search?q=brass").fragment()
        results shouldReplace "log-search-results"
        results.select(".gf-tile .gf-tile__name").map { it.text() } shouldBe listOf("Brass: Birmingham")
        // ...and the shelf's own games never repeat as results.
        client.get("$log/search?q=azul").fragment().select(".gf-tile") shouldHaveSize 0
        // A search that finds nothing says so; a shelf game that was left out is not "nothing".
        client.get("$log/search?q=zzzzzz").fragment().one(".gf-search-empty").text() shouldContain "Nothing found for"
        client.get("$log/search?q=azul").fragment().select(".gf-search-empty").shouldBeEmpty()

        val brass = id("Brass: Birmingham")
        val logged = client.htmxPost(log, parameters { append("game", brass.toString()); append("players", kimId.toString()); append("players", anna.toString()); append("duration", "90m") })
        logged.headers["HX-Redirect"]!! shouldStartWith "/gamedays/$gorefest7/log/compare?game=$brass"
        app.plays.on(gorefest7).single().game shouldBe brass
    }

    @Test
    @Obligation("PL-2")
    fun `a rejected log keeps the off-shelf game's tile`() = test.webTest(session = kim) { client ->
        val brass = id("Brass: Birmingham")

        val form = client.htmxPost(log, parameters { append("game", brass.toString()); append("duration", "45m") }).fragment()

        form.select("[role=alert]") shouldHaveSize 1
        form.select(".gf-tile .gf-tile__name").map { it.text() } shouldBe listOf("Azul", "Cascadia", "Brass: Birmingham")
        form.one("input[name=game][checked]").`val`() shouldBe brass.toString()
    }

    @Test
    @Obligation("PL-1", "PL-12")
    fun `logging a game asks one comparison, then shows fresh suggestions for that table`() = test.webTest(session = kim) { client ->
        given(GamePlayStatusDeclared(kimId, cascadia, played = true))

        val logged = client.htmxPost(log, parameters {
            append("game", azul.toString()); append("players", kimId.toString()); append("players", anna.toString()); append("duration", "45m")
        })
        val compare = logged.headers["HX-Redirect"]!!
        compare shouldStartWith "/gamedays/$gorefest7/log/compare?game=$azul"
        app.plays.on(gorefest7).single().let { (it.players to it.minutes) shouldBe (listOf(kimId, anna) to 45) }

        val page = client.get(compare).page()
        page.one(".gf-notice--good").text() shouldBe "Logged Azul: 2 players, 45 min."
        page.select(".gf-pick__name").map { it.text() } shouldBe listOf("Azul", "Cascadia")

        val done = client.submitForm("/gamedays/$gorefest7/log/compare", parameters {
            page.select("form input[type=hidden]").forEach { append(it.attr("name"), it.`val`()) }
            append("answer", "A")
        })
        done.headers["Location"] shouldBe "/gamedays/$gorefest7/table?players=$kimId&players=$anna"
        app.tastes.of(kimId).comparisons.single().let { (it.basis to it.a) shouldBe (Basis.PLAYED to azul) }
    }

    @Test
    @Obligation("PL-4", "PL-9", "PL-12")
    fun `after the game day ended, a forgotten play can still be logged, and the hub shows it`() = test.webTest(session = kim) { client ->
        given(GamePlayStatusDeclared(kimId, cascadia, played = true), GameDayEnded(gorefest7))
        test.clock.advance(Duration.ofDays(1))

        client.get("/gamedays/$gorefest7").page().one(".gf-hub__hero a[href=$log]").text() shouldBe "Log a game"
        client.get(log).page().one(".gf-log__head .gf-kicker").text() shouldBe "After the game day"
        val compare = client.htmxPost(log, parameters {
            append("game", azul.toString()); append("players", kimId.toString()); append("players", anna.toString()); append("duration", "45m")
        }).headers["HX-Redirect"]!!
        val page = client.get(compare).page()
        val done = client.submitForm("/gamedays/$gorefest7/log/compare", parameters {
            page.select("form input[type=hidden]").forEach { append(it.attr("name"), it.`val`()) }
            append("answer", "A")
        })

        done.headers["Location"] shouldBe "/gamedays/$gorefest7"
        app.tastes.of(kimId).comparisons.single().basis shouldBe Basis.PLAYED
        val hub = client.get("/gamedays/$gorefest7").page()
        val played = hub.select(".gf-hub__rest > .gf-section").first()!!
        played.select("h2").text() shouldBe "Played"
        played.select(".gf-list li").single().text() shouldContain "Azul"
    }

    @Test
    @Obligation("PL-13")
    fun `logging a table you weren't at asks you nothing and records nothing`() = test.webTest(session = kim) { client ->
        given(GamePlayStatusDeclared(kimId, azul, played = true))

        val compare = client.htmxPost(log, parameters { append("game", cascadia.toString()); append("players", anna.toString()); append("duration", "45m") })
            .headers["HX-Redirect"]!!
        client.get(compare).headers["Location"] shouldBe "/gamedays/$gorefest7/table?players=$anna"

        // A hand-made answer for a game you didn't play is ignored too.
        client.submitForm("/gamedays/$gorefest7/log/compare", parameters {
            append("a", cascadia.toString()); append("b", azul.toString()); append("answer", "A")
        }).status shouldBe HttpStatusCode.Found
        app.tastes.of(kimId).comparisons shouldHaveSize 0
    }

    @Test
    @Obligation("PL-13")
    fun `with nothing to compare against, it goes straight to suggestions`() = test.webTest(session = kim) { client ->
        client.htmxPost(log, parameters { append("game", cascadia.toString()); append("players", kimId.toString()); append("duration", "30m") })

        client.get("/gamedays/$gorefest7/log/compare?game=$cascadia&minutes=30&players=$kimId").headers["Location"] shouldBe
            "/gamedays/$gorefest7/table?players=$kimId"
    }

    @Test
    @Obligation("PL-2")
    fun `a log without players is refused with the form kept`() = test.webTest(session = kim) { client ->
        val form = client.htmxPost(log, parameters { append("game", cascadia.toString()); append("duration", "1h") }).fragment()

        form shouldReplace "log-form"
        form.one("[role=alert]").text() shouldBe "Tick who played"
        form.one("input[name=game][checked]").`val`() shouldBe cascadia.toString()
        form.one("input[name=duration][checked]").`val`() shouldBe "1h"
    }

    @Test
    @Obligation("PL-9")
    fun `the hub lists what was played today`() = test.webTest(session = kim) { client ->
        given(PlayLogged(gorefest7, cascadia, listOf(kimId, anna), 40, kimId, test.clock.instant()))

        val rows = client.get("/gamedays/$gorefest7").page().select("section:has(h2:containsOwn(Played today)) .gf-game")

        rows shouldHaveSize 1
        rows.single().one(".gf-game__meta").text() shouldBe "Kim, Anna · 40 min"
    }

    @Test
    @Obligation("PL-5", "PR-9")
    fun `a player without a name shows as someone in what was played`() = test.webTest(session = kim) { client ->
        val erased = PlayerId(Uuid.random())
        given(PlayLogged(gorefest7, cascadia, listOf(kimId, erased), 40, kimId, test.clock.instant()), PlayerErased(erased))

        client.get("/gamedays/$gorefest7").page().one("section:has(h2:containsOwn(Played today)) .gf-game__meta").text() shouldBe "Kim, Someone · 40 min"
    }

    @Test
    @Obligation("PL-14")
    fun `the compare link ignores strangers, junk and out-of-range minutes`() = test.webTest(session = kim) { client ->
        val stranger = PlayerId(Uuid.random())
        client.htmxPost(log, parameters { append("game", cascadia.toString()); append("players", kimId.toString()); append("duration", "30m") })

        client.get("/gamedays/$gorefest7/log/compare?game=$cascadia&minutes=x&players=$kimId&players=$stranger&players=%22%3E%3Cscript%3E").headers["Location"] shouldBe
            "/gamedays/$gorefest7/table?players=$kimId"
    }

    @Test
    @Obligation("PL-14")
    fun `minutes out of range show as zero`() = test.webTest(session = kim) { client ->
        given(GamePlayStatusDeclared(kimId, cascadia, played = true))

        val page = client.get("/gamedays/$gorefest7/log/compare?game=$azul&minutes=999999&players=$kimId").page()
        page.one(".gf-notice--good").text() shouldBe "Logged Azul: 1 player, 0 min."
    }

    @Test
    @Obligation("PL-8")
    fun `during the game day a play can be logged, and the hub keeps the log one tap away`() = test.webTest(session = kim) { client ->
        given(*Array(10) { ComparisonRecorded(kimId, azul, cascadia, ComparisonResult.A, Basis.VIBE, test.clock.instant()) })
        val response = client.htmxPost(log, parameters { append("game", cascadia.toString()); append("players", kimId.toString()); append("duration", "30m") })
        response.status shouldBe io.ktor.http.HttpStatusCode.NoContent
        app.plays.on(gorefest7) shouldHaveSize 1

        val section = client.get("/gamedays/$gorefest7").page().one("section:has(h2:containsOwn(Played today))")
        section.one("a.gf-link").attr("href") shouldBe log
    }

    @Test
    @Obligation("PL-3")
    fun `before the game day nothing can be logged`() = test.webTest(session = kim) { client ->
        test.clock.advance(Duration.ofDays(-3))

        val response = client.htmxPost(log, parameters { append("game", azul.toString()); append("players", kimId.toString()); append("duration", "30m") })

        response.fragment().one(".gf-notice").text() shouldBe "The game day hasn't started yet"
        app.plays.on(gorefest7) shouldHaveSize 0
        client.get("/gamedays/$gorefest7").page().select(".gf-next a[href=$log]").size shouldBe 0
    }

    // Watched a table play (U9)

    private val watched = "/gamedays/$gorefest7/watched"

    @Test
    @Obligation("PL-15")
    fun `on the day the hub offers to tell what you watched`() = test.webTest(session = kim) { client ->
        client.get("/gamedays/$gorefest7").page().one("a[href=$watched]").text() shouldBe "Watched a game?"
    }

    @Test
    @Obligation("PL-15")
    fun `the watched page shows the whole shelf except what you played, and a search`() = test.webTest(session = kim) { client ->
        given(GamePlayStatusDeclared(kimId, cascadia, played = true))

        val page = client.get(watched).page()

        page.select("#watched-form .gf-tiles .gf-tile__name").map { it.text() } shouldBe listOf("Azul")
        page.one("#watched-form").attr("action") shouldBe "$watched/compare"
        page.one("input[type=search]").attr("hx-get") shouldBe "$watched/search"
    }

    @Test
    @Obligation("PL-15")
    fun `a game that isn't on the shelf can be found by search`() = test.webTest(session = kim) { client ->
        val results = client.get("$watched/search?q=Brass") { header("HX-Request", "true") }.fragment()

        results shouldReplace "watched-search-results"
        results.select(".gf-tile__name").map { it.text() } shouldContain "Brass: Birmingham"
        results.select("input[name=game]").map { it.`val`() }.contains(azul.toString()) shouldBe false
    }

    @Test
    @Obligation("PL-16", "TA-5")
    fun `a watched game is held against one you played, and counts for taste without making it played`() = test.webTest(session = kim) { client ->
        given(GamePlayStatusDeclared(kimId, cascadia, played = true))

        val page = client.get("$watched/compare?game=$azul").page()
        page.one("h1").text() shouldBe "Now that you've seen it, which would you rather play?"
        page.select(".gf-pick__name").map { it.text() } shouldBe listOf("Azul", "Cascadia")

        val done = client.submitForm("$watched/compare", parameters {
            page.select("form input[type=hidden]").forEach { append(it.attr("name"), it.`val`()) }
            append("answer", "A")
        })

        done.headers["Location"] shouldBe "/gamedays/$gorefest7"
        app.tastes.of(kimId).comparisons.single().let { (it.basis to it.a to it.b) shouldBe (Basis.WATCHED to azul to cascadia) }
        app.tastes.of(kimId).played[azul] shouldBe null
    }

    @Test
    @Obligation("PL-17")
    fun `can't tell yet records nothing`() = test.webTest(session = kim) { client ->
        client.submitForm("$watched/compare", parameters { append("a", azul.toString()); append("b", cascadia.toString()); append("answer", "UNPLAYED") })

        app.tastes.of(kimId).comparisons.shouldBeEmpty()
        app.tastes.of(kimId).played shouldBe emptyMap()
    }

    @Test
    @Obligation("PL-17")
    fun `with nothing you played to compare against, it says so`() = test.webTest(session = kim) { client ->
        client.get("$watched/compare?game=$azul").page().one(".gf-empty").text() shouldContain "Nothing to compare yet"
    }

    @Test
    @Obligation("PL-18")
    fun `after the game day nothing can be told anymore`() = test.webTest(session = kim) { client ->
        given(GamePlayStatusDeclared(kimId, cascadia, played = true), GameDayEnded(gorefest7))

        client.get(watched).headers["Location"] shouldBe "/gamedays/$gorefest7"
        client.submitForm("$watched/compare", parameters { append("a", azul.toString()); append("b", cascadia.toString()); append("answer", "A") })
        app.tastes.of(kimId).comparisons.shouldBeEmpty()
    }

    @Test
    @Obligation("PL-17")
    fun `a game you only own isn't something you played, so it's not held against the watched one`() = test.webTest(session = kim) { client ->
        app.db.transaction { gorefest.shell.bgg.Collections().replace(kimId, setOf(cascadia)) }

        client.get("$watched/compare?game=$azul").page().one(".gf-empty").text() shouldContain "Nothing to compare yet"
    }

    @Test
    @Obligation("PL-17")
    fun `a watched answer only counts for a known game you haven't played, against one you have`() = test.webTest(session = kim) { client ->
        given(GamePlayStatusDeclared(kimId, cascadia, played = true))
        suspend fun answer(a: String, b: String) = client.submitForm("$watched/compare", parameters { append("a", a); append("b", b); append("answer", "A") })

        answer("-7", "99999999")
        answer(cascadia.toString(), azul.toString())  // the other way round: Cascadia you played, Azul you didn't
        app.tastes.of(kimId).comparisons.shouldBeEmpty()

        answer(azul.toString(), cascadia.toString())
        app.tastes.of(kimId).comparisons.single().let { (it.a to it.b) shouldBe (azul to cascadia) }
    }

    // A table of one by mistake (U23)

    private val bramId = PlayerId(Uuid.random())
    private val playedAt = java.time.Instant.parse("2026-09-27T09:00:00Z")
    private fun play(game: gorefest.core.BggId, players: List<PlayerId>, by: PlayerId = kimId) = PlayLogged(gorefest7, game, players, 45, by, playedAt)

    @Test
    @Obligation("PL-19")
    fun `a suggestion links to the log with its game and table, which the form fills in`() = test.webTest(session = kim) { client ->
        val picks = client.get("/gamedays/$gorefest7/suggestions?players=$kimId&players=$anna").fragment()
        val link = picks.select("a").first { it.text() == "We played this" }
        link.attr("href") shouldStartWith "$log?game="
        link.attr("href") shouldContain "players=$kimId"
        link.attr("href") shouldContain "players=$anna"

        val stranger = PlayerId(Uuid.random())
        val form = client.get("$log?game=$cascadia&players=$kimId&players=$anna&players=$stranger&duration=2h").page().one("#log-form")
        form.one("input[name=game][checked]").`val`() shouldBe cascadia.toString()
        form.select("input[name=players][checked]").map { it.`val`() }.toSet() shouldBe setOf(kimId.toString(), anna.toString())
        form.one("input[name=duration][checked]").`val`() shouldBe "2h"
    }

    @Test
    @Obligation("PL-19")
    fun `from the hub the log starts with the table of my last play`() = test.webTest(session = kim) { client ->
        given(play(azul, listOf(kimId, anna), by = anna))

        client.get(log).page().select("#log-form input[name=players][checked]").map { it.`val`() }.toSet() shouldBe setOf(kimId.toString(), anna.toString())
    }

    @Test
    @Obligation("PL-20")
    fun `fewer players than the game needs is a warning, not a refusal`() = test.webTest(session = kim) { client ->
        val check = client.get("$log?game=$azul&players=$kimId").page().one("#log-form [data-log=check]")
        check.text() shouldBe tooFew("Azul", 2)
        check.hasAttr("hidden") shouldBe false
        client.get("$log?game=$azul&players=$kimId&players=$anna").page().one("#log-form [data-log=check]").hasAttr("hidden") shouldBe true
        client.get("/static/js/forms.js").bodyAsText() shouldContain "dataset.minPlayers"
        // The browser fills in the same sentence the server says.
        client.get(log).page().one("#log-form").attr("data-too-few").replace("{game}", "Azul").replace("{min}", "2") shouldBe tooFew("Azul", 2)
        client.get(log).page().one("#log-form input[name=game][value=$azul]").attr("data-min-players") shouldBe "2"

        // Someone without an account played too: it logs as it is.
        val logged = client.htmxPost(log, parameters { append("game", azul.toString()); append("players", kimId.toString()); append("duration", "45m") })
        logged.headers["HX-Redirect"]!! shouldStartWith "$log/compare"
        app.plays.on(gorefest7).single().players shouldBe listOf(kimId)
    }

    @Test
    @Obligation("PL-21")
    fun `just me ticked on a game day with others asks "Just you?" but still logs`() = test.webTest(session = kim) { client ->
        val page = client.get("$log?game=$cascadia").page()
        page.one("#log-form [data-log=check]").text() shouldBe JUST_YOU
        page.one("#log-form [data-log=check]").hasAttr("hidden") shouldBe false
        page.one(".gf-dock [data-log=dock]").text() shouldBe "Just you? Log Cascadia · 1 player · 45m"
        page.one("#log-form").attr("data-just-you") shouldBe JUST_YOU
        client.get("/static/js/forms.js").bodyAsText() shouldContain "[data-log=check]"

        client.get("$log?game=$cascadia&players=$kimId&players=$anna").page().one("#log-form [data-log=check]").hasAttr("hidden") shouldBe true

        // Cascadia plays solo: a table of one logs.
        val logged = client.htmxPost(log, parameters { append("game", cascadia.toString()); append("players", kimId.toString()); append("duration", "45m") })
        logged.headers["HX-Redirect"]!! shouldStartWith "$log/compare"
        app.plays.on(gorefest7).single().players shouldBe listOf(kimId)
    }

    @Test
    @Obligation("PL-25")
    fun `those without an account are counted at the table, in the summary and the log`() = test.webTest(session = kim) { client ->
        val page = client.get("$log?game=$azul&players=$kimId&guests=2").page()
        page.select("#log-form input[name=guests]").map { it.`val`() } shouldBe (0..6).map(Int::toString)
        page.one("#log-form input[name=guests][checked]").`val`() shouldBe "2"
        page.one("#log-form [data-log=about]").text() shouldBe "3 players · about 45 min"
        // Not "Just you?", and Azul's two are there.
        page.one("#log-form [data-log=check]").hasAttr("hidden") shouldBe true
        client.get("/static/js/forms.js").bodyAsText() shouldContain "input[name=guests]:checked"

        val logged = client.htmxPost(log, parameters {
            append("game", azul.toString()); append("players", kimId.toString()); append("guests", "2"); append("duration", "45m")
        })
        logged.headers["HX-Redirect"]!! shouldContain "guests=2"
        app.plays.on(gorefest7).single().guests shouldBe 2

        // The next log starts with that table again, those without an account included: from the hub, and from a suggestion.
        client.get(log).page().one("#log-form input[name=guests][checked]").`val`() shouldBe "2"
        client.get("/gamedays/$gorefest7/log/compare?game=$azul&minutes=45&guests=2&players=$kimId").headers["Location"]!! shouldContain "guests=2"
        val table = client.get("/gamedays/$gorefest7/table?guests=2&players=$kimId").page()
        table.one("#table-form input[name=guests][checked]").`val`() shouldBe "2"
        val playedThis = table.select("a").first { it.text() == "We played this" }.attr("href")
        client.get(playedThis).page().one("#log-form input[name=guests][checked]").`val`() shouldBe "2"
    }

    @Test
    @Obligation("PL-25")
    fun `too many without an account is refused with the form kept`() = test.webTest(session = kim) { client ->
        val form = client.htmxPost(log, parameters {
            append("game", azul.toString()); append("players", kimId.toString()); append("guests", "7"); append("duration", "45m")
        }).fragment()

        form.one("[role=alert]").text() shouldBe "That's more people without an account than one table holds"
        // The summary agrees with what's ticked.
        form.one("input[name=guests][checked]").`val`() shouldBe "0"
        form.one("[data-log=about]").text() shouldBe "1 player · about 45 min"
        app.plays.on(gorefest7).shouldBeEmpty()
    }

    @Test
    @Obligation("PL-26")
    fun `the hub says how many played without an account, and removing such a play brings them back to the form`() = test.webTest(session = kim) { client ->
        val play = PlayLogged(gorefest7, azul, listOf(kimId), 40, kimId, test.clock.instant(), guests = 2)
        given(play)

        client.get("/gamedays/$gorefest7").page().one("section:has(h2:containsOwn(Played today)) .gf-game__meta").text() shouldBe "Kim + 2 without an account · 40 min"

        val again = client.remove(play).headers["Location"]!!
        client.get(again).page().one("#log-form input[name=guests][checked]").`val`() shouldBe "2"
    }

    private suspend fun io.ktor.client.HttpClient.remove(play: PlayLogged) = submitForm("/gamedays/$gorefest7/plays/remove", parameters {
        append("game", play.game.toString()); append("loggedBy", play.loggedBy.toString()); append("at", play.at.toString())
    })

    @Test
    @Obligation("PL-22", "PL-23", "PL-24")
    fun `whoever logged a play removes it from the hub, then logs it again without the question`() = test.webTest(session = kim) { client ->
        val solo = play(azul, listOf(kimId))
        given(solo)
        app.tastes.of(kimId).played[azul] shouldBe true

        val form = client.get("/gamedays/$gorefest7").page().one("form[action=/gamedays/$gorefest7/plays/remove]")
        form.one("input[name=game]").`val`() shouldBe azul.toString()
        form.one("button").text() shouldBe "Remove"

        val removed = client.remove(solo)
        removed.status shouldBe HttpStatusCode.Found
        val again = removed.headers["Location"]!!
        again shouldStartWith "$log?removed=true&game=$azul&duration=45m&again=$azul"
        app.plays.on(gorefest7).shouldBeEmpty()
        app.tastes.of(kimId).played[azul] shouldBe null
        client.get("/gamedays/$gorefest7").page().select("form[action=/gamedays/$gorefest7/plays/remove]").shouldBeEmpty()

        val page = client.get(again).page()
        page.one(".gf-notice").text() shouldContain "Removed Azul from what was played"
        page.one("#log-form input[name=again]").`val`() shouldBe azul.toString()
        page.select("#log-form .gf-hint").map { it.text() }.contains("Then one quick question about it.") shouldBe false

        val relogged = client.htmxPost(log, parameters {
            append("again", azul.toString()); append("game", azul.toString()); append("players", kimId.toString()); append("players", anna.toString()); append("duration", "45m")
        })
        relogged.headers["HX-Redirect"]!! shouldStartWith "/gamedays/$gorefest7/table?"
        app.plays.on(gorefest7).single().players shouldBe listOf(kimId, anna)

        // Twice changes nothing: back to the hub.
        client.remove(solo).headers["Location"] shouldBe "/gamedays/$gorefest7"
        app.plays.on(gorefest7) shouldHaveSize 1
    }

    @Test
    @Obligation("PL-22")
    fun `someone who played in it can remove it too, but nobody else, and not on a cancelled game day`() {
        val annasPlay = play(azul, listOf(anna, kimId), by = anna)
        val annaAlone = play(cascadia, listOf(anna), by = anna)
        kotlinx.coroutines.runBlocking {
            test.loggedIn("Bram", id = bramId)
            given(PlayerJoined(gorefest7, bramId), annasPlay, annaAlone)
        }
        test.webTest(session = kim) { client ->
            val forms = client.get("/gamedays/$gorefest7").page().select("form[action=/gamedays/$gorefest7/plays/remove]")
            forms.map { it.one("input[name=game]").`val`() } shouldBe listOf(azul.toString())

            // Refused: back to the hub, nothing changed.
            client.remove(annaAlone).headers["Location"] shouldBe "/gamedays/$gorefest7"
            client.remove(annasPlay).headers["Location"]!! shouldStartWith "$log?removed=true"
            app.plays.on(gorefest7).map { it.game } shouldBe listOf(cascadia)
        }
        val stranger = kotlinx.coroutines.runBlocking { test.loggedIn("Stranger") }
        test.webTest(session = stranger) { client -> client.remove(annaAlone).status shouldBe HttpStatusCode.NotFound }
        kotlinx.coroutines.runBlocking { given(GameDayCancelled(gorefest7)) }
        val annaSession = kotlinx.coroutines.runBlocking { test.loggedIn("Anna", id = anna) }
        test.webTest(session = annaSession) { client ->
            client.get("/gamedays/$gorefest7").page().select("form[action=/gamedays/$gorefest7/plays/remove]").shouldBeEmpty()
            client.remove(annaAlone).status shouldBe HttpStatusCode.NotFound
        }
        app.plays.on(gorefest7).map { it.game } shouldBe listOf(cascadia)
    }

    @Test
    @Obligation("PL-24")
    fun `logging a different game after removing one asks the question as usual, and so does a player who wasn't asked`() {
        val solo = play(azul, listOf(kimId))
        val annasLog = play(cascadia, listOf(anna, kimId), by = anna)
        kotlinx.coroutines.runBlocking { given(solo, annasLog) }
        test.webTest(session = kim) { client ->
            client.remove(solo)
            val other = client.htmxPost(log, parameters {
                append("again", azul.toString()); append("game", cascadia.toString()); append("players", kimId.toString()); append("duration", "45m")
            })
            other.headers["HX-Redirect"]!! shouldStartWith "$log/compare"

            // Anna logged it, so Kim was never asked: removing and logging it again asks Kim now.
            val again = client.remove(annasLog).headers["Location"]!!
            again shouldStartWith "$log?removed=true"
            again shouldNotContain "again="
            client.get(again).page().select("#log-form input[name=again]").shouldBeEmpty()
        }
    }

    @Test
    @Obligation("PL-19")
    fun `a removed play's game that isn't on the shelf shows once, and the search doesn't offer it again`() = test.webTest(session = kim) { client ->
        val brass = id("Brass: Birmingham")
        val form = client.get("$log?removed=true&game=$brass&players=$kimId&players=$anna").page().one("#log-form")
        form.select("input[name=game][value=$brass]") shouldHaveSize 1
        val search = form.one("input[type=search]").attr("hx-get")
        search shouldBe "$log/search?also=$brass"

        client.get("$search&q=brass").fragment().select("input[name=game][value=$brass]").shouldBeEmpty()
    }
}
