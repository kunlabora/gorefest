package gorefest.shell.bgg

import gorefest.contract.Obligation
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

    @BeforeEach
    fun reset() = kotlinx.coroutines.runBlocking { TestDatabase.reset() }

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
    @Obligation("SH-38", "SH-41")
    suspend fun `an added game gets an id below zero, is found by search, and survives a restart`() {
        val catalog = Catalog(TestDatabase.db)

        val castles = catalog.addUnlisted("Kim's Castles", 2, 4, 45, Instant.EPOCH)
        val other = catalog.addUnlisted("Moat", 1, 2, 20, Instant.EPOCH)

        castles.id.value shouldBe -1
        other.id.value shouldBe -2
        catalog.search("castles") shouldBe listOf(castles)
        Catalog(TestDatabase.db).also { it.load() }[castles.id] shouldBe castles
    }

    @Test
    @Obligation("SH-39")
    suspend fun `adding a name that is already there gives back that game, unchanged`() {
        val catalog = Catalog(TestDatabase.db)
        val castles = catalog.addUnlisted("Kim's Castles", 2, 4, 45, Instant.EPOCH)

        catalog.addUnlisted("  kim's   castles", 3, 6, 90, Instant.EPOCH) shouldBe castles
        catalog.all().size shouldBe 1
    }

    @Test
    @Obligation("SH-39")
    suspend fun `two people adding the same game at once get the same one`() {
        val one = Catalog(TestDatabase.db)
        val other = Catalog(TestDatabase.db)

        val added = coroutineScope {
            (1..8).map { i -> async(Dispatchers.IO) { (if (i % 2 == 0) one else other).addUnlisted("Kim's Castles", 2, 4, 45, Instant.EPOCH) } }.awaitAll()
        }

        added.map { it.id }.toSet().size shouldBe 1
        Catalog(TestDatabase.db).also { it.load() }.all().size shouldBe 1
    }

    @Test
    @Obligation("SH-41")
    suspend fun `data from BGG never replaces an added game`() {
        val catalog = Catalog(TestDatabase.db)
        val castles = catalog.addUnlisted("Kim's Castles", 2, 4, 45, Instant.EPOCH)

        catalog.put(listOf(brass.copy(id = castles.id)), Instant.EPOCH)
        catalog.refreshCached(listOf(brass.copy(id = castles.id)), Instant.EPOCH)

        catalog[castles.id] shouldBe castles
        Catalog(TestDatabase.db).also { it.load() }[castles.id] shouldBe castles
    }
}
