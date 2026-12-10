package gorefest.shell.web.shelf

import gorefest.contract.Obligation
import gorefest.core.GameBrought
import gorefest.core.PlayerId
import gorefest.core.PlayerJoined
import gorefest.core.PlayerRegistered
import gorefest.shell.auth.AccountEraser
import gorefest.core.gameday.anna
import gorefest.core.gameday.gameDayCreated
import gorefest.core.gameday.gorefest7
import gorefest.core.game.Game
import gorefest.shell.web.TestApp
import gorefest.shell.web.fragment
import gorefest.shell.web.htmxPost
import gorefest.shell.web.one
import gorefest.shell.web.page
import gorefest.shell.web.urlEncoded
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.http.parameters
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.uuid.Uuid

class EditUnlistedGameTest {
    private val test = TestApp()
    private val app = test.app
    private val kimId = PlayerId(Uuid.random())
    private lateinit var kim: String
    private lateinit var annaSession: String
    private lateinit var castles: Game
    private val bring = "/gamedays/$gorefest7/bring"

    @BeforeEach
    fun reset(): Unit = kotlinx.coroutines.runBlocking {
        test.reset()
        kim = test.loggedIn("Kim", id = kimId)
        annaSession = test.loggedIn("Anna", id = anna)
        castles = app.unlistedGames.add("Kim's Castles", 2, 4, 45, kimId, test.clock.instant())
        app.db.transaction {
            app.store.append(listOf(gameDayCreated(host = anna), PlayerJoined(gorefest7, anna), PlayerJoined(gorefest7, kimId), GameBrought(gorefest7, kimId, castles.id)))
        }
        app.catchUp()
    }

    private fun edit(game: Game = castles) = "/games/${game.id}/edit"

    private suspend fun io.ktor.client.HttpClient.save(name: String, min: String = "2", max: String = "4", minutes: String = "45") =
        htmxPost(edit(), parameters {
            append("name", name); append("minPlayers", min); append("maxPlayers", max); append("minutes", minutes); append("returnTo", bring)
        })

    @Test
    @Obligation("SH-45")
    fun `the adder sees Edit on the bring page and gets the form filled in`() = test.webTest(session = kim) { client ->
        val link = client.get(bring).page().one("#wish-${castles.id} .gf-btn")
        link.text() shouldBe "Edit game"
        link.attr("aria-label") shouldBe "Edit Kim's Castles"
        link.attr("href") shouldBe "${edit()}?returnTo=${bring.urlEncoded()}"

        val form = client.get(link.attr("href")).page().one("#unlisted-edit-form")
        form.one("input[name=name]").`val`() shouldBe "Kim's Castles"
        form.one("input[name=minPlayers]").`val`() shouldBe "2"
        form.one("input[name=maxPlayers]").`val`() shouldBe "4"
        form.one("input[name=minutes]").`val`() shouldBe "45"
        form.one("input[name=returnTo]").`val`() shouldBe bring
    }

    @Test
    @Obligation("SH-45")
    fun `saving changes the game everywhere and keeps it on the shelf`() = test.webTest(session = kim) { client ->
        val response = client.save("Kim's Keeps", max = "6", minutes = "60")

        response.headers["HX-Redirect"] shouldBe bring
        app.catalog[castles.id]!!.let { it.name shouldBe "Kim's Keeps"; it.maxPlayers shouldBe 6; it.playingTime shouldBe 60 }
        app.shelves.of(gorefest7).map { it.game } shouldContainExactly listOf(castles.id)
        test.webTest(session = annaSession) { anna ->
            anna.get(bring).page().one("#wish-${castles.id} .gf-game__name").text() shouldBe "Kim's Keeps"
        }
    }

    @Test
    @Obligation("SH-45")
    fun `nobody else sees Edit or can open or post the edit`() = test.webTest(session = annaSession) { client ->
        client.get(bring).page().select("a[href^='/games/${castles.id}/edit']").shouldBeEmpty()
        client.get(edit()).status shouldBe HttpStatusCode.NotFound
        client.save("Anna's Castles").status shouldBe HttpStatusCode.NotFound
        app.catalog[castles.id]!!.name shouldBe "Kim's Castles"
    }

    @Test
    @Obligation("SH-45")
    fun `a BGG game can't be edited`() = test.webTest(session = kim) { client ->
        val azul = gorefest.shell.bgg.DevCatalog.games.first { it.name == "Azul" }
        app.catalog.put(listOf(azul), test.clock.instant())

        client.get(edit(azul)).status shouldBe HttpStatusCode.NotFound
    }

    @Test
    @Obligation("SH-45")
    fun `after the adder's account is deleted, the game stays and nobody can edit it`() = test.webTest(session = annaSession) { client ->
        app.db.transaction { app.store.append(listOf(PlayerRegistered(kimId))) }
        app.accountEraser.erase(kimId) shouldBe AccountEraser.Result.Erased

        app.unlistedGames.addedBy(castles.id) shouldBe null
        app.catalog[castles.id]!!.name shouldBe "Kim's Castles"
        client.get(edit()).status shouldBe HttpStatusCode.NotFound
    }

    @Test
    @Obligation("SH-46")
    fun `editing says what's wrong next to the field and keeps what was typed`() = test.webTest(session = kim) { client ->
        app.unlistedGames.add("Moat", 1, 2, 20, anna, test.clock.instant())

        client.save(" moat ").fragment().let {
            it.id() shouldBe "unlisted-edit-form"
            it.one("#unlisted-name-error").text() shouldBe "There's already a game called “Moat”."
            it.one("input[name=name]").`val`() shouldBe " moat "
        }
        client.save("Kim's Castles", min = "5", max = "3").fragment().one("#unlisted-max-players-error").text() shouldBe
            "The most players can't be fewer than the fewest."
        client.save("", minutes = "").fragment().let {
            it.one("#unlisted-name-error").text() shouldBe "Give the game a name."
            it.one("#unlisted-minutes-error").text() shouldBe "A game takes between 5 and 1440 minutes."
        }
        app.catalog[castles.id]!!.name shouldBe "Kim's Castles"
    }

    @Test
    @Obligation("SH-45")
    fun `a return address elsewhere goes home instead`() = test.webTest(session = kim) { client ->
        client.htmxPost(edit(), parameters {
            append("name", "Kim's Castles"); append("minPlayers", "2"); append("maxPlayers", "4"); append("minutes", "45"); append("returnTo", "//evil.example")
        }).headers["HX-Redirect"] shouldBe "/"
    }
}
