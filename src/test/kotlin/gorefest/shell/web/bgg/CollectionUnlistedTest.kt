package gorefest.shell.web.bgg

import gorefest.contract.Obligation
import gorefest.core.BggAccountLinked
import gorefest.core.BggId
import gorefest.core.PlayerId
import gorefest.core.PlayerJoined
import gorefest.core.gameday.anna
import gorefest.core.gameday.gameDayCreated
import gorefest.core.gameday.gorefest7
import gorefest.shell.bgg.BggPriority
import gorefest.shell.bgg.DevCatalog
import gorefest.shell.web.TestApp
import gorefest.shell.web.fragment
import gorefest.shell.web.htmxPost
import gorefest.shell.web.one
import gorefest.shell.web.page
import gorefest.shell.web.shouldReplace
import gorefest.shell.web.texts
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.forms.submitForm
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.parameters
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.uuid.Uuid

/** A game that isn't on BGG, added from the collection page into my collection (U30). */
class CollectionUnlistedTest {
    private val test = TestApp()
    private val app = test.app
    private val sync = app.collectionSync
    private val kimId = PlayerId(Uuid.random())
    private val bramId = PlayerId(Uuid.random())
    private lateinit var kim: String
    private lateinit var bram: String

    private val brass = BggId(224517)
    private val azul = BggId(230802)

    @BeforeEach
    fun reset(): Unit = kotlinx.coroutines.runBlocking {
        test.reset()
        kim = test.loggedIn("Kim", id = kimId)
        bram = test.loggedIn("Bram", id = bramId)
        test.loggedIn("Anna", id = anna)
        app.db.transaction {
            app.store.append(
                listOf(
                    BggAccountLinked(kimId, "KimPlays"),
                    gameDayCreated(host = anna), PlayerJoined(gorefest7, anna), PlayerJoined(gorefest7, kimId), PlayerJoined(gorefest7, bramId),
                ),
            )
        }
        app.catchUp()
        test.bgg.setCollection("KimPlays", setOf(brass, azul))
        sync.request(kimId, "KimPlays", BggPriority.LINK).join()
    }

    private suspend fun HttpClient.htmxGet(url: String) = get(url) { header("HX-Request", "true") }

    private suspend fun HttpClient.add(name: String, min: String = "2", max: String = "4", minutes: String = "45") =
        htmxPost("/collection/unlisted", parameters { append("name", name); append("minPlayers", min); append("maxPlayers", max); append("minutes", minutes) })

    private suspend fun castles() = app.catalog.search("Kim's Castles").single()

    @Test
    @Obligation("SH-47")
    fun `the collection page offers to add a game that isn't on BGG, and it goes in my collection`() = test.webTest(session = kim) { client ->
        val page = client.get("/collection").page()
        val offer = page.one("#collection-added #unlisted-add")
        offer.text() shouldBe "Add a game that's not on BGG"
        offer.attr("hx-get") shouldBe "/collection/unlisted"

        val form = client.htmxGet("/collection/unlisted").fragment()
        form shouldReplace "collection-added"
        form.one("form").attr("hx-post") shouldBe "/collection/unlisted"
        form.select("input[type=number]").map { it.attr("name") } shouldContainExactly listOf("minPlayers", "maxPlayers", "minutes")

        val added = client.add("Kim's Castles").fragment()
        added shouldReplace "collection-added"
        added.attr("data-announce") shouldBe "Added Kim's Castles to your collection"
        added.texts(".gf-collection__list h2") shouldContainExactly listOf("Kim's Castles")

        val game = castles()
        game.onBgg shouldBe false
        sync.collection(kimId) shouldBe setOf(brass, azul, game.id)
        // The BGG part still counts only BGG's games, and the added one isn't listed twice.
        val again = client.get("/collection").page()
        again.texts("#collection .gf-collection__list h2") shouldContainExactly listOf("Azul", "Brass: Birmingham")
        again.texts("#collection-added .gf-collection__list h2") shouldContainExactly listOf("Kim's Castles")
    }

    @Test
    @Obligation("SH-47", "BGG-38")
    fun `without a BGG link the collection page opens, offers to link, and adds games that are then on my bring page`() = test.webTest(session = bram) { client ->
        val page = client.get("/collection").page()
        page.one("#collection a[href=/bgg?returnTo=%2Fcollection]").text() shouldBe "Link BGG"
        page.select("#collection-added #unlisted-add").size shouldBe 1

        client.add("Kim's Castles").status shouldBe HttpStatusCode.OK

        sync.collection(bramId) shouldBe setOf(castles().id)
        val bring = client.get("/gamedays/$gorefest7/bring").page()
        bring.texts("#bring-list .gf-tile__name") shouldContainExactly listOf("Kim's Castles")
        bring.one("#bring-list input[name=bringing]").hasAttr("checked") shouldBe false
    }

    @Test
    @Obligation("SH-47")
    fun `an added game is mine like any owned game - to ask for, to explain and to propose on a poll`() = test.webTest(session = kim) { client ->
        client.add("Kim's Castles")
        val game = castles()

        client.htmxPost("/collection/${game.id}/explain", parameters { append("canExplain", "true") }).status shouldBe HttpStatusCode.OK
        app.explainers.canExplain(kimId, game.id) shouldBe true

        client.get("/polls/new").page().select(".gf-poll-form__gamepick input[name=game]").map { it.`val`() } shouldContain game.id.toString()

        test.webTest(session = bram) { other ->
            other.get("/gamedays/$gorefest7/ask/from/$kimId").page().select("#ask-$kimId-${game.id}").size shouldBe 1
        }
    }

    @Test
    @Obligation("SH-47")
    fun `adding a name an added game has uses that game`() = test.webTest(session = kim) { client ->
        val anna = app.unlistedGames.add("Kim's Castles", 2, 4, 45, anna, test.clock.instant())

        client.add(" kim's  castles ")

        app.catalog.search("castles").map { it.id } shouldContainExactly listOf(anna.id)
        sync.collection(kimId) shouldContain anna.id
    }

    @Test
    @Obligation("SH-47")
    fun `a name BGG has is refused, and nothing is added`() = test.webTest(session = kim) { client ->
        val wingspan = DevCatalog.games.first { it.name == "Wingspan" }
        app.catalog.put(listOf(wingspan), test.clock.instant())

        val refused = client.add("wingspan").fragment()

        refused shouldReplace "collection-added"
        refused.one("#unlisted-name-error").text() shouldBe "That's on BGG as Wingspan. Mark it as owned there, then sync."
        refused.one("input[name=name]").`val`() shouldBe "wingspan"
        sync.collection(kimId) shouldBe setOf(brass, azul)
    }

    @Test
    @Obligation("SH-47")
    fun `the form says what's wrong next to the field and keeps what was typed`() = test.webTest(session = kim) { client ->
        val refused = client.add("Kim's Castles", min = "5", max = "2").fragment()

        refused shouldReplace "collection-added"
        refused.one("#unlisted-max-players-error").text() shouldBe "The most players can't be fewer than the fewest."
        refused.one("input[name=minPlayers]").`val`() shouldBe "5"
        app.catalog.search("Kim's Castles").shouldBeEmpty()
    }

    @Test
    @Obligation("SH-48")
    fun `a BGG sync keeps the games not on BGG`() = test.webTest(session = kim) { client ->
        client.add("Kim's Castles")
        test.bgg.setCollection("KimPlays", setOf(brass))

        sync.request(kimId, "KimPlays", BggPriority.LINK).join()

        sync.collection(kimId) shouldBe setOf(brass, castles().id)
    }

    @Test
    @Obligation("SH-48", "BGG-37")
    fun `unlinking forgets the BGG games and keeps the games not on BGG`() = test.webTest(session = kim) { client ->
        client.add("Kim's Castles")

        client.submitForm("/bgg/unlink", Parameters.Empty)

        app.bggAccounts.isLinked(kimId) shouldBe false
        sync.collection(kimId) shouldBe setOf(castles().id)
        client.get("/collection").page().texts("#collection-added .gf-collection__list h2") shouldContainExactly listOf("Kim's Castles")
    }

    @Test
    @Obligation("SH-48")
    fun `removing takes it out of my collection only`() = test.webTest(session = kim) { client ->
        client.add("Kim's Castles")
        val game = castles()
        client.htmxPost("/gamedays/$gorefest7/shelf/${game.id}", parameters { append("bringing", "true") })

        val removed = client.htmxPost("/collection/${game.id}/remove", Parameters.Empty).fragment()

        removed shouldReplace "collection-added"
        removed.attr("data-announce") shouldBe "Removed Kim's Castles from your collection"
        removed.select(".gf-collection__list").shouldBeEmpty()
        sync.collection(kimId) shouldBe setOf(brass, azul)
        app.catalog.search("Kim's Castles").map { it.id } shouldContainExactly listOf(game.id)
        app.shelves.of(gorefest7).map { it.game } shouldContainExactly listOf(game.id)
    }

    @Test
    @Obligation("SH-48")
    fun `only a game not on BGG in my own collection can be removed`() = test.webTest(session = kim) { client ->
        val bramsGame = app.unlistedGames.add("Bram's Boats", 2, 4, 45, bramId, test.clock.instant())

        client.htmxPost("/collection/$azul/remove", Parameters.Empty).status shouldBe HttpStatusCode.NotFound
        client.htmxPost("/collection/${bramsGame.id}/remove", Parameters.Empty).status shouldBe HttpStatusCode.NotFound
        sync.collection(kimId) shouldBe setOf(brass, azul)
    }

    @Test
    @Obligation("SH-47")
    fun `a name BGG has is refused even when nobody searched for it before`() = test.webTest(session = kim) { client ->
        app.catalog.search("Wingspan").shouldBeEmpty()

        val refused = client.add("Wingspan").fragment()

        refused.one("#unlisted-name-error").text() shouldBe "That's on BGG as Wingspan. Mark it as owned there, then sync."
        app.catalog.search("Wingspan").map { it.onBgg } shouldContainExactly listOf(true)
        sync.collection(kimId) shouldBe setOf(brass, azul)
    }

    @Test
    @Obligation("SH-47")
    fun `nothing is added while BGG isn't answering`() = test.webTest(session = kim) { client ->
        test.bgg.searchDown = true

        val refused = client.add("Kim's Castles").fragment()

        refused shouldReplace "collection-added"
        refused.one("#collection-added [role=alert]").text() shouldBe "BGG isn't answering, so we can't check that name. Try again in a minute."
        refused.one("input[name=name]").`val`() shouldBe "Kim's Castles"
        app.catalog.search("Kim's Castles").shouldBeEmpty()
    }

    @Test
    @Obligation("SH-47")
    fun `without htmx the form comes plain, and a refusal shows the whole page with the form kept`() = test.webTest(session = kim) { client ->
        client.get("/collection/unlisted").headers["Location"] shouldBe "/collection"
        client.get("/collection/added").headers["Location"] shouldBe "/collection"

        val page = client.submitForm("/collection/unlisted", parameters { append("name", ""); append("minPlayers", "2"); append("maxPlayers", "4"); append("minutes", "45") }).page()

        page.one("#collection-added #unlisted-name-error").text() shouldBe "Give the game a name."
        page.one("#collection-added input[name=minPlayers]").`val`() shouldBe "2"
        client.submitForm("/collection/unlisted", parameters { append("name", "Kim's Castles"); append("minPlayers", "2"); append("maxPlayers", "4"); append("minutes", "45") })
            .headers["Location"] shouldBe "/collection"
    }

    @Test
    @Obligation("SH-48")
    fun `adding or removing a marked game moves it in and out of the explain list outside the collection, without a reload`() = test.webTest(session = kim) { client ->
        val castles = app.unlistedGames.add("Kim's Castles", 2, 4, 45, bramId, test.clock.instant())
        app.commands.handle(gorefest.core.player.SetCanExplainDecider, gorefest.core.player.SetCanExplain(kimId, castles.id, true))
        val outside = "#collection .gf-collection__list #collection-${castles.id}"
        client.get("/collection").page().select(outside).size shouldBe 1
        client.get("/collection").page().one("#collection").attr("hx-trigger") shouldBe "$COLLECTION_CHANGED from:body"

        val added = client.add("Kim's Castles")
        added.headers["HX-Trigger"] shouldBe COLLECTION_CHANGED
        val refreshed = client.htmxGet(client.get("/collection").page().one("#collection").attr("hx-get")).fragment()
        refreshed shouldReplace "collection"
        refreshed.attr("data-quiet") shouldBe "true"
        refreshed.select("#collection-${castles.id}").shouldBeEmpty()
        client.get("/collection").page().select("#collection-${castles.id}").size shouldBe 1

        client.htmxPost("/collection/${castles.id}/remove", Parameters.Empty).headers["HX-Trigger"] shouldBe COLLECTION_CHANGED
        client.htmxGet("/collection/status?quiet=true").fragment().select("#collection-${castles.id}").size shouldBe 1
    }

    @Test
    @Obligation("BGG-38")
    fun `without a BGG link the offer to link sits under the games not on BGG`() = test.webTest(session = bram) { client ->
        val page = client.get("/collection").page()
        page.select("#collection-added, #collection").map { it.id() } shouldContainExactly listOf("collection-added", "collection")
    }

    @Test
    @Obligation("SH-49")
    fun `erasing a player empties their collection, and the games not on BGG stay in search`() = test.webTest(session = kim) { client ->
        client.add("Kim's Castles")
        app.db.transaction { app.store.append(listOf(gorefest.core.PlayerRegistered(kimId))) }
        app.catchUp()

        app.accountEraser.erase(kimId) shouldBe gorefest.shell.auth.AccountEraser.Result.Erased

        sync.collection(kimId).shouldBeEmpty()
        app.catalog.search("Kim's Castles").map { it.name } shouldContainExactly listOf("Kim's Castles")
    }
}
