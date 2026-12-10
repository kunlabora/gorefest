package gorefest.shell.web.bgg

import gorefest.core.gameday.SetBringRequestsAllowed
import gorefest.core.gameday.SetBringRequestsAllowedDecider
import gorefest.core.BggId
import gorefest.core.player.SetCanExplain
import gorefest.core.player.SetCanExplainDecider
import gorefest.shell.web.components.explainAnnouncement
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import gorefest.shell.App
import gorefest.shell.auth.Login
import gorefest.shell.bgg.BggPriority
import gorefest.shell.bgg.CollectionSyncState
import gorefest.shell.bgg.SyncStatus
import gorefest.shell.web.CurrentPlayer
import gorefest.shell.web.authenticated
import gorefest.core.game.UnlistedGame
import gorefest.shell.web.isHtmx
import gorefest.shell.web.redirect
import gorefest.shell.web.shelf.UnlistedGameForm
import gorefest.shell.web.shelf.numbers
import gorefest.shell.web.shelf.unlistedGameForm
import gorefest.shell.web.request.bringRequestsSwitch
import gorefest.shell.web.respondFragment
import gorefest.shell.web.safeReturnTo
import io.ktor.server.html.respondHtml
import io.ktor.server.request.receiveParameters
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post

context(login: Login)
fun Route.collectionRoutes(app: App) {
    addedGameRoutes(app)

    get("/collection") {
        authenticated {
            val me = contextOf<CurrentPlayer>()
            val view = collectionView(app, me)
            val added = addedGamesView(app, me)
            val onward = call.parameters["returnTo"]?.let(::safeReturnTo)?.takeIf { it != "/" && it != "/collection" }
            call.respondHtml { collectionPage(view, added, me, app.bringRequests.accepts(me.id), onward) }
        }
    }

    get("/collection/status") {
        authenticated {
            val view = collectionView(app, contextOf<CurrentPlayer>())
            respondFragment { collection(view) }
        }
    }

    /** The switch for being asked to bring games; on until turned off. */
    post("/collection/bring-requests") {
        authenticated {
            val me = contextOf<CurrentPlayer>()
            val allowed = call.receiveParameters()["allowed"] != "false"
            app.commands.handle(SetBringRequestsAllowedDecider, SetBringRequestsAllowed(me.id, allowed))
            respondFragment { bringRequestsSwitch(app.bringRequests.accepts(me.id)) }
        }
    }

    /** "I can explain this" on a game in my collection (U22). */
    post("/collection/{game}/explain") {
        authenticated {
            val me = contextOf<CurrentPlayer>()
            val canExplain = call.receiveParameters()["canExplain"] == "true"
            // Marking needs the game in my collection; taking a mark back works for any game I marked (from a shelf, or since sold).
            val owned = app.collectionSync.collection(me.id)
            val id = call.parameters["game"]?.toIntOrNull()?.let(::BggId)
                ?.takeIf { it in owned || (!canExplain && app.explainers.canExplain(me.id, it)) }
            val game = id?.let { app.catalog[it] } ?: return@authenticated call.respond(HttpStatusCode.NotFound)
            app.commands.handle(SetCanExplainDecider, SetCanExplain(me.id, game.id, canExplain))
            val added = !game.onBgg && game.id in owned
            val editable = added && app.unlistedGames.addedBy(game.id) == me.id
            val marked = app.explainers.canExplain(me.id, game.id)
            respondFragment { collectionItem(game, marked, explainAnnouncement(game, canExplain), removable = added, editable = editable) }
        }
    }

    post("/collection/sync") {
        authenticated {
            val me = contextOf<CurrentPlayer>()
            val username = app.collectionSync.status(me.id)?.username ?: return@authenticated redirect("/bgg?returnTo=%2Fcollection")
            app.collectionSync.request(me.id, username, BggPriority.LINK)
            respondFragment { collection(CollectionView(CollectionSyncState(username, SyncStatus.QUEUED, "Asking BGG for your collection", null), emptyList())) }
        }
    }
}

/** The games not on BGG in my collection (U30): adding one, and taking one out. */
context(login: Login)
private fun Route.addedGameRoutes(app: App) {
    /** The games not on BGG in my collection, with the button to add one (U30): "Never mind" on the form. */
    get("/collection/added") {
        authenticated {
            val me = contextOf<CurrentPlayer>()
            addedGamesView(app, me).let { view -> respondFragment { addedGames(view, announcement = "Your games not on BGG") } }
        }
    }

    /** The form for a game that isn't on BGG, in place of the button (U30). */
    get("/collection/unlisted") {
        authenticated {
            val me = contextOf<CurrentPlayer>()
            addedGamesView(app, me).let { view -> respondFragment { addedGames(view, UnlistedGameForm(), announcement = "Add a game that's not on BGG") } }
        }
    }

    /** Adds a game that isn't on BGG, for everyone (or finds the added one by that name), and puts it in my collection (U30). */
    post("/collection/unlisted") {
        authenticated {
            val me = contextOf<CurrentPlayer>()
            val typed = call.receiveParameters().unlistedGameForm()
            val numbers = typed.numbers()
            val problems = UnlistedGame.problems(typed.name, numbers[0], numbers[1], numbers[2])
            val checkAgain = "Check the game's details"
            if (problems.isNotEmpty()) return@authenticated addedGamesView(app, me).let { view -> respondFragment { addedGames(view, typed.copy(problems = problems), checkAgain) } }
            // No problems means all three are numbers.
            val (min, max, minutes) = numbers.filterNotNull()
            val game = app.unlistedGames.add(typed.name, min, max, minutes, me.id, app.clock.instant())
            if (game.onBgg) return@authenticated addedGamesView(app, me).let { view -> respondFragment { addedGames(view, typed.copy(onBggAs = game.name), checkAgain) } }
            app.collectionSync.add(me.id, game.id)
            if (!isHtmx) return@authenticated redirect("/collection")
            addedGamesView(app, me).let { view -> respondFragment { addedGames(view, announcement = "Added ${game.name} to your collection") } }
        }
    }

    /** Takes a game that isn't on BGG out of my collection (U30); it stays in search and on shelves. */
    post("/collection/{game}/remove") {
        authenticated {
            val me = contextOf<CurrentPlayer>()
            val game = call.parameters["game"]?.toIntOrNull()?.let { app.catalog[BggId(it)] }
            if (game == null || !app.collectionSync.remove(me.id, game.id)) return@authenticated call.respond(HttpStatusCode.NotFound)
            if (!isHtmx) return@authenticated redirect("/collection")
            addedGamesView(app, me).let { view -> respondFragment { addedGames(view, announcement = "Removed ${game.name} from your collection") } }
        }
    }
}

private suspend fun collectionView(app: App, me: CurrentPlayer): CollectionView {
    val owned = app.collectionSync.collection(me.id)
    val explains = app.explainers.gamesOf(me.id)
    return CollectionView(
        app.collectionSync.status(me.id), games(app, owned.filter { it.value > 0 }), explains, explainsElsewhere = games(app, explains - owned),
        linked = app.bggAccounts.isLinked(me.id),
    )
}

private suspend fun addedGamesView(app: App, me: CurrentPlayer): AddedGamesView {
    val added = games(app, app.collectionSync.collection(me.id).filter { it.value < 0 })
    return AddedGamesView(added, app.explainers.gamesOf(me.id), added.filter { app.unlistedGames.addedBy(it.id) == me.id }.map { it.id }.toSet())
}

private fun games(app: App, ids: Collection<BggId>) = ids.mapNotNull(app.catalog::get).sortedBy { it.name.lowercase() }
