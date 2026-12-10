package gorefest.shell.web.shelf

import gorefest.contract.Obligation
import gorefest.core.GameDayCancelled
import gorefest.core.GameDayEnded
import gorefest.core.PlayerId
import gorefest.core.PlayerJoined
import gorefest.core.gameday.anna
import gorefest.core.gameday.gameDayCreated
import gorefest.core.gameday.gorefest7
import gorefest.shell.web.TestApp
import gorefest.shell.web.fragment
import gorefest.shell.web.htmxGet
import gorefest.shell.web.htmxPost
import gorefest.shell.web.one
import gorefest.shell.web.page
import gorefest.shell.web.shouldReplace
import gorefest.shell.web.texts
import gorefest.shell.web.urlEncoded
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.http.parameters
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.uuid.Uuid

class UnlistedGameTest {
    private val test = TestApp()
    private val app = test.app
    private val kimId = PlayerId(Uuid.random())
    private lateinit var kim: String
    private lateinit var tim: String

    @BeforeEach
    fun reset(): Unit = kotlinx.coroutines.runBlocking {
        test.reset()
        kim = test.loggedIn("Kim", id = kimId)
        tim = test.loggedIn("Tim")
        test.loggedIn("Anna", id = anna)
        app.db.transaction { app.store.append(listOf(gameDayCreated(host = anna), PlayerJoined(gorefest7, anna), PlayerJoined(gorefest7, kimId))) }
        app.catchUp()
    }

    private suspend fun HttpClient.add(name: String, min: String = "2", max: String = "4", minutes: String = "45") =
        htmxPost("/gamedays/$gorefest7/bring/unlisted", parameters { append("name", name); append("minPlayers", min); append("maxPlayers", max); append("minutes", minutes) })

    @Test
    @Obligation("SH-38")
    fun `after a search, the results offer to add a game that isn't on BGG, named as searched`() = test.webTest(session = kim) { client ->
        val results = client.htmxGet("/gamedays/$gorefest7/bring/search?q=${"Kim's Castles".urlEncoded()}").fragment()

        val offer = results.one("#unlisted-offer")
        offer.text() shouldBe "Add it yourself"
        offer.attr("hx-target") shouldBe "#search-results"

        val form = client.htmxGet(offer.attr("hx-get")).fragment()
        form shouldReplace "search-results"
        form.one("form").attr("hx-post") shouldBe "/gamedays/$gorefest7/bring/unlisted"
        form.one("input[name=name]").`val`() shouldBe "Kim's Castles"
        form.select("input[type=number]").map { it.attr("name") } shouldContainExactly listOf("minPlayers", "maxPlayers", "minutes")
    }

    @Test
    @Obligation("SH-38")
    fun `a short search doesn't offer it`() = test.webTest(session = kim) { client ->
        client.htmxGet("/gamedays/$gorefest7/bring/search?q=k").fragment().select("#unlisted-offer").shouldBeEmpty()
    }

    @Test
    @Obligation("SH-38")
    fun `adding a game brings it at once, and everyone finds it afterwards`() = test.webTest(session = kim) { client ->
        val response = client.add("Kim's Castles")
        val results = response.fragment()

        results shouldReplace "search-results"
        results.attr("data-announce") shouldBe "Added Kim's Castles, and you're bringing it"
        results.one("input[name=bringing]").hasAttr("checked") shouldBe true
        response.headers["HX-Trigger"] shouldBe BRING_LIST_CHANGED
        val game = app.catalog.search("Kim's Castles").single()
        app.shelves.of(gorefest7).single { it.game == game.id }.owners shouldBe setOf(kimId)
        client.get("/gamedays/$gorefest7/bring").page().texts("#bring-list .gf-tile__name") shouldContainExactly listOf("Kim's Castles")

        test.webTest(session = test.loggedIn("Anna", id = anna)) { anna ->
            anna.htmxGet("/gamedays/$gorefest7/bring/search?q=castles").fragment().texts(".gf-tile__name") shouldContainExactly listOf("Kim's Castles")
        }
    }

    @Test
    @Obligation("SH-39")
    fun `adding a name that's already there brings that game`() = test.webTest(session = kim) { client ->
        val first = app.unlistedGames.add("Kim's Castles", 2, 4, 45, anna, test.clock.instant())

        client.add("  kim's  castles ", max = "6").fragment()

        app.catalog.search("castles") shouldContainExactly listOf(first)
        app.shelves.of(gorefest7).map { it.game } shouldContainExactly listOf(first.id)
    }

    @Test
    @Obligation("SH-50")
    fun `adding a game from the bring page puts it in my collection too`() = test.webTest(session = kim) { client ->
        val anna = app.unlistedGames.add("Anna's Abbey", 2, 4, 45, anna, test.clock.instant())

        client.add("Kim's Castles")
        client.add("anna's abbey")

        val castles = app.catalog.search("Kim's Castles").single()
        app.collectionSync.collection(kimId) shouldBe setOf(castles.id, anna.id)
        client.get("/collection").page().texts("#collection-added .gf-collection__list h2") shouldContainExactly listOf("Anna's Abbey", "Kim's Castles")
    }

    @Test
    @Obligation("SH-50")
    fun `a name BGG has brings the BGG game without putting it in my collection`() = test.webTest(session = kim) { client ->
        val azul = gorefest.shell.bgg.DevCatalog.games.first { it.name == "Azul" }
        app.catalog.put(listOf(azul), test.clock.instant())

        client.add("Azul")

        app.collectionSync.collection(kimId) shouldBe emptySet()
    }

    @Test
    @Obligation("SH-40")
    fun `the form says what's wrong next to the field and keeps what was typed`() = test.webTest(session = kim) { client ->
        val form = client.add("Kim's Castles", min = "5", max = "3", minutes = "2").fragment()

        form shouldReplace "search-results"
        form.one("input[name=name]").`val`() shouldBe "Kim's Castles"
        form.one("input[name=minPlayers]").`val`() shouldBe "5"
        form.one("#unlisted-max-players-error").text() shouldBe "The most players can't be fewer than the fewest."
        form.one("#unlisted-minutes-error").text() shouldBe "A game takes between 5 and 1440 minutes."
        form.one("#unlisted-max-players").attr("aria-invalid") shouldBe "true"
        app.catalog.all().shouldBeEmpty()
        app.shelves.of(gorefest7).shouldBeEmpty()

        client.add(" ", min = "0").fragment().let {
            it.one("#unlisted-name-error").text() shouldBe "Give the game a name."
            it.one("#unlisted-min-players-error").text() shouldBe "Players go from 1 to 20."
        }
        client.add("x".repeat(81)).fragment().one("#unlisted-name-error").text() shouldBe "Keep the name to 80 characters."
        client.add("Kim's Castles", minutes = "").fragment().one("#unlisted-minutes-error").text() shouldBe "A game takes between 5 and 1440 minutes."
        client.add("Kim's Castles", max = "abc").fragment().let {
            it.one("#unlisted-max-players-error").text() shouldBe "Players go from 1 to 20."
            it.one("input[name=maxPlayers]").`val`() shouldBe "abc"
        }
        app.catalog.all().shouldBeEmpty()
    }

    @Test
    @Obligation("SH-44")
    fun `a game not on BGG has no BGG link and says so`() = test.webTest(session = kim) { client ->
        client.add("Kim's Castles")

        val page = client.get("/gamedays/$gorefest7/bring").page()
        val name = page.one("#wish-list .gf-game__name")
        name.text() shouldBe "Kim's Castles"
        name.select("a").shouldBeEmpty()
        page.one("#wish-list .gf-game").text() shouldContain "not on BGG"
    }

    @Test
    @Obligation("SH-42")
    fun `outsiders can't add a game to a game day`() = test.webTest(session = tim) { client ->
        client.add("Kim's Castles").status shouldBe HttpStatusCode.NotFound
        client.htmxGet("/gamedays/$gorefest7/bring/unlisted?name=x").status shouldBe HttpStatusCode.NotFound
        app.catalog.all().shouldBeEmpty()
    }

    @Test
    @Obligation("SH-42")
    fun `nothing is added once the game day has ended`() = closed(GameDayEnded(gorefest7))

    @Test
    @Obligation("SH-42")
    fun `nothing is added on a cancelled game day`() = closed(GameDayCancelled(gorefest7))

    private fun closed(closing: gorefest.core.Event) {
        kotlinx.coroutines.runBlocking { app.db.transaction { app.store.append(listOf(closing)) }; app.catchUp() }
        test.webTest(session = kim) { client ->
            client.add("Kim's Castles").status shouldBe HttpStatusCode.NotFound
            client.htmxGet("/gamedays/$gorefest7/bring/unlisted?name=x").status shouldBe HttpStatusCode.NotFound
            // A cancelled game day has no bring page at all; an ended one searches without the offer.
            val search = client.htmxGet("/gamedays/$gorefest7/bring/search?q=Kim")
            if (search.status == HttpStatusCode.OK) search.fragment().select("#unlisted-offer").shouldBeEmpty()
            else search.status shouldBe HttpStatusCode.NotFound
        }
        app.catalog.all().shouldBeEmpty()
    }

    @Test
    @Obligation("SH-43")
    fun `a name BGG has brings the BGG game`() = test.webTest(session = kim) { client ->
        val azul = gorefest.shell.bgg.DevCatalog.games.first { it.name == "Azul" }
        app.catalog.put(listOf(azul), test.clock.instant())

        client.add(" azul ").fragment()

        app.catalog.all().map { it.id } shouldContainExactly listOf(azul.id)
        app.shelves.of(gorefest7).map { it.game } shouldContainExactly listOf(azul.id)
    }

    @Test
    @Obligation("SH-43")
    fun `adding isn't offered while BGG isn't answering`() {
        val gameDay = app.gameDaysById.getValue(gorefest7)
        fun render(down: Boolean) = org.jsoup.Jsoup.parse(kotlinx.html.stream.createHTML().apply { searchResults(gameDay, emptyList(), down, "castles", "castles") }.finalize())

        render(down = false).select("#unlisted-offer").size shouldBe 1
        render(down = true).select("#unlisted-offer").shouldBeEmpty()
    }
}
