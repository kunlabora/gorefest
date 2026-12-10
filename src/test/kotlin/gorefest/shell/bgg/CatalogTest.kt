package gorefest.shell.bgg

import gorefest.contract.Obligation
import gorefest.core.PlayerId
import gorefest.shell.auth.Players
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid
import gorefest.core.game.UnlistedGame
import gorefest.shell.TestDatabase
import gorefest.shell.db.Tx
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

class CatalogTest {
    private val brass = DevCatalog.games.first { it.name == "Brass: Birmingham" }

    private var kim = PlayerId(Uuid.NIL)

    @BeforeEach
    fun reset() = kotlinx.coroutines.runBlocking {
        TestDatabase.reset()
        kim = player("kim")
    }

    private suspend fun player(name: String) = TestDatabase.db.transaction { Players().findOrCreate("$name@example.com", PlayerId(Uuid.random())).id }

    @Test
    @Obligation("BGG-18")
    suspend fun `cached games survive a restart, with the stored format unchanged`() {
        Catalog(TestDatabase.db).put(listOf(brass), Instant.EPOCH)

        val reloaded = Catalog(TestDatabase.db).also { it.load() }
        reloaded[brass.id] shouldBe brass

        val json = TestDatabase.db.transaction {
            contextOf<Tx>().connection.createStatement().use { st -> st.executeQuery("select data from games").use { it.next(); it.getString(1) } }
        }
        json shouldContain "\"rank\""
    }

    @Test
    @Obligation("BGG-18")
    suspend fun `refreshing replaces the games we hold and adds none`() {
        val catalog = Catalog(TestDatabase.db)
        val other = DevCatalog.games.first { it.name == "Azul" }
        catalog.put(listOf(brass), Instant.EPOCH)

        catalog.refreshCached(listOf(brass.copy(thumbnail = "/new.webp"), other), Instant.EPOCH)

        catalog[brass.id]?.thumbnail shouldBe "/new.webp"
        catalog[other.id] shouldBe null
        Catalog(TestDatabase.db).also { it.load() }[brass.id]?.thumbnail shouldBe "/new.webp"
    }

    @Test
    @Obligation("SH-38", "SH-44")
    suspend fun `an added game gets an id below zero, is found by search, and survives a restart`() {
        val catalog = Catalog(TestDatabase.db)

        val castles = UnlistedGames(TestDatabase.db, catalog).add("Kim's Castles", 2, 4, 45, kim, Instant.EPOCH)
        val other = UnlistedGames(TestDatabase.db, catalog).add("Moat", 1, 2, 20, kim, Instant.EPOCH)

        castles.id.value shouldBe -1
        other.id.value shouldBe -2
        catalog.search("castles") shouldBe listOf(castles)
        Catalog(TestDatabase.db).also { it.load() }[castles.id] shouldBe castles
    }

    @Test
    @Obligation("SH-39")
    suspend fun `adding a name that is already there gives back that game, unchanged`() {
        val catalog = Catalog(TestDatabase.db)
        val castles = UnlistedGames(TestDatabase.db, catalog).add("Kim's Castles", 2, 4, 45, kim, Instant.EPOCH)

        UnlistedGames(TestDatabase.db, catalog).add("  kim's   castles", 3, 6, 90, kim, Instant.EPOCH) shouldBe castles
        catalog.all().size shouldBe 1
    }

    @Test
    @Obligation("SH-39")
    suspend fun `two people adding the same game at once get the same one`() {
        val one = Catalog(TestDatabase.db)
        val other = Catalog(TestDatabase.db)

        val added = coroutineScope {
            (1..8).map { i -> async(Dispatchers.IO) { UnlistedGames(TestDatabase.db, if (i % 2 == 0) one else other).add("Kim's Castles", 2, 4, 45, kim, Instant.EPOCH) } }.awaitAll()
        }

        added.map { it.id }.toSet().size shouldBe 1
        Catalog(TestDatabase.db).also { it.load() }.all().size shouldBe 1
    }

    @Test
    @Obligation("SH-44")
    suspend fun `data from BGG never replaces an added game`() {
        val catalog = Catalog(TestDatabase.db)
        val castles = UnlistedGames(TestDatabase.db, catalog).add("Kim's Castles", 2, 4, 45, kim, Instant.EPOCH)

        catalog.put(listOf(brass.copy(id = castles.id)), Instant.EPOCH)
        catalog.refreshCached(listOf(brass.copy(id = castles.id)), Instant.EPOCH)

        catalog[castles.id] shouldBe castles
        Catalog(TestDatabase.db).also { it.load() }[castles.id] shouldBe castles
    }

    @Test
    @Obligation("SH-45")
    suspend fun `only the adder can edit an added game, and it keeps its id`() {
        val catalog = Catalog(TestDatabase.db)
        val castles = UnlistedGames(TestDatabase.db, catalog).add("Kim's Castles", 2, 4, 45, kim, Instant.EPOCH)
        val anna = player("anna")

        UnlistedGames(TestDatabase.db, catalog).addedBy(castles.id) shouldBe kim
        UnlistedGames(TestDatabase.db, catalog).edit(castles.id, anna, "Anna's Castles", 2, 4, 45, Instant.EPOCH) shouldBe UnlistedGames.Edit.NotYours
        val edited = UnlistedGames(TestDatabase.db, catalog).edit(castles.id, kim, "Kim's  Keeps", 3, 6, 60, Instant.EPOCH)

        edited shouldBe UnlistedGames.Edit.Edited(UnlistedGame.game(castles.id, "Kim's Keeps", 3, 6, 60))
        catalog[castles.id]?.name shouldBe "Kim's Keeps"
        Catalog(TestDatabase.db).also { it.load() }[castles.id]?.maxPlayers shouldBe 6
        UnlistedGames(TestDatabase.db, catalog).edit(brass.id, kim, "Brass", 2, 4, 60, Instant.EPOCH) shouldBe UnlistedGames.Edit.NotYours
    }

    @Test
    @Obligation("SH-46")
    suspend fun `an edit can't take another game's name, but can change its own name's case`() {
        val catalog = Catalog(TestDatabase.db)
        catalog.put(listOf(brass), Instant.EPOCH)
        val castles = UnlistedGames(TestDatabase.db, catalog).add("Kim's Castles", 2, 4, 45, kim, Instant.EPOCH)
        val moat = UnlistedGames(TestDatabase.db, catalog).add("Moat", 1, 2, 20, kim, Instant.EPOCH)

        UnlistedGames(TestDatabase.db, catalog).edit(castles.id, kim, "moat", 2, 4, 45, Instant.EPOCH) shouldBe UnlistedGames.Edit.NameTaken(moat)
        UnlistedGames(TestDatabase.db, catalog).edit(castles.id, kim, "brass: birmingham", 2, 4, 45, Instant.EPOCH) shouldBe UnlistedGames.Edit.NameTaken(brass)
        (UnlistedGames(TestDatabase.db, catalog).edit(castles.id, kim, "KIM'S CASTLES", 2, 4, 45, Instant.EPOCH) as UnlistedGames.Edit.Edited).game.name shouldBe "KIM'S CASTLES"
    }

    @Test
    @Obligation("SH-45")
    suspend fun `once the adder's account is deleted, nobody can edit the game, and it stays`() {
        val catalog = Catalog(TestDatabase.db)
        val castles = UnlistedGames(TestDatabase.db, catalog).add("Kim's Castles", 2, 4, 45, kim, Instant.EPOCH)

        TestDatabase.db.transaction {
            contextOf<Tx>().connection.prepareStatement("delete from players where id = ?").use { it.setObject(1, kim.value.toJavaUuid()); it.executeUpdate() }
        }

        UnlistedGames(TestDatabase.db, catalog).addedBy(castles.id) shouldBe null
        UnlistedGames(TestDatabase.db, catalog).edit(castles.id, kim, "Kim's Keeps", 2, 4, 45, Instant.EPOCH) shouldBe UnlistedGames.Edit.NotYours
        Catalog(TestDatabase.db).also { it.load() }[castles.id] shouldBe castles
    }

    @Test
    @Obligation("SH-45")
    suspend fun `a game added before adders were kept can't be edited`() {
        val catalog = Catalog(TestDatabase.db)
        val old = UnlistedGame.game(gorefest.core.BggId(-7), "Old Castles", 2, 4, 45)
        TestDatabase.db.transaction {
            contextOf<Tx>().connection.prepareStatement("insert into games (bgg_id, data, fetched_at) values (-7, ?::jsonb, now())").use {
                it.setString(1, kotlinx.serialization.json.Json.encodeToString(gorefest.core.game.Game.serializer(), old)); it.executeUpdate()
            }
        }
        catalog.load()

        UnlistedGames(TestDatabase.db, catalog).addedBy(old.id) shouldBe null
        UnlistedGames(TestDatabase.db, catalog).edit(old.id, kim, "New Castles", 2, 4, 45, Instant.EPOCH) shouldBe UnlistedGames.Edit.NotYours
        catalog[old.id] shouldBe old
    }

    @Test
    @Obligation("PR-30")
    suspend fun `the games a player added are theirs to list`() {
        val catalog = Catalog(TestDatabase.db)
        val unlisted = UnlistedGames(TestDatabase.db, catalog)
        val castles = unlisted.add("Kim's Castles", 2, 4, 45, kim, Instant.EPOCH)
        unlisted.add("Moat", 1, 2, 20, player("anna"), Instant.EPOCH)

        unlisted.addedBy(kim) shouldBe listOf(castles)
    }
}
