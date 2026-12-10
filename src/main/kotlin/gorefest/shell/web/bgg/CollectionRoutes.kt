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
import gorefest.core.game.Game
import gorefest.core.game.UnlistedGame
import io.ktor.server.response.header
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
            val quiet = call.parameters["quiet"] == "true"
            respondFragment { collection(view, quiet) }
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
            val view = addedGamesView(app, contextOf<CurrentPlayer>())
            if (isHtmx) respondFragment { addedGames(view, announcement = "Your games not on BGG") } else redirect("/collection")
        }
    }

    /** The form for a game that isn't on BGG, in place of the button (U30). */
    get("/collection/unlisted") {
        authenticated {
            val view = addedGamesView(app, contextOf<CurrentPlayer>())
            if (isHtmx) respondFragment { addedGames(view, UnlistedGameForm(), announcement = "Add a game that's not on BGG") } else redirect("/collection")
        }
    }

    /** Adds a game that isn't on BGG, for everyone (or finds the added one by that name), and puts it in my collection (U30). */
    post("/collection/unlisted") {
        authenticated {
            val me = contextOf<CurrentPlayer>()
            val adding = addToCollection(app, me, call.receiveParameters().unlistedGameForm())
            val view = addedGamesView(app, me)
            when {
                adding is Adding.Refused && isHtmx -> respondFragment { addedGames(view, adding.form, "Check the game's details", adding.alert) }
                adding is Adding.Refused -> {
                    val bgg = collectionView(app, me)
                    call.respondHtml { collectionPage(bgg, view, me, app.bringRequests.accepts(me.id), addForm = adding.form, addAlert = adding.alert) }
                }
                !isHtmx -> redirect("/collection")
                else -> {
                    call.response.header("HX-Trigger", COLLECTION_CHANGED)
                    respondFragment { addedGames(view, announcement = "Added ${(adding as Adding.Added).game.name} to your collection") }
                }
            }
        }
    }

    /** Takes a game that isn't on BGG out of my collection (U30); it stays in search and on shelves. */
    post("/collection/{game}/remove") {
        authenticated {
            val me = contextOf<CurrentPlayer>()
            val game = call.parameters["game"]?.toIntOrNull()?.let { app.catalog[BggId(it)] }
            if (game == null || !app.collectionSync.remove(me.id, game.id)) return@authenticated call.respond(HttpStatusCode.NotFound)
            if (!isHtmx) return@authenticated redirect("/collection")
            call.response.header("HX-Trigger", COLLECTION_CHANGED)
            val view = addedGamesView(app, me)
            respondFragment { addedGames(view, announcement = "Removed ${game.name} from your collection") }
        }
    }
}

private sealed interface Adding {
    data class Added(val game: Game) : Adding
    /** The form to show again, with what's wrong next to a field, or an [alert] over the form. */
    data class Refused(val form: UnlistedGameForm, val alert: String? = null) : Adding
}

/**
 * Checks the typed game and adds it to [me]'s collection. BGG is asked about the name first, so a game BGG has is found
 * (and refused) even when nobody searched for it before, and nothing is added while BGG can't be asked.
 */
private suspend fun addToCollection(app: App, me: CurrentPlayer, typed: UnlistedGameForm): Adding {
    val numbers = typed.numbers()
    val problems = UnlistedGame.problems(typed.name, numbers[0], numbers[1], numbers[2])
    return when {
        problems.isNotEmpty() -> Adding.Refused(typed.copy(problems = problems))
        app.gameSearch.search(typed.name, askBgg = true).bggUnavailable ->
            Adding.Refused(typed, alert = "BGG isn't answering, so we can't check that name. Try again in a minute.")
        else -> {
            // No problems means all three are numbers.
            val (min, max, minutes) = numbers.filterNotNull()
            val game = app.unlistedGames.add(typed.name, min, max, minutes, me.id, app.clock.instant())
            if (game.onBgg) Adding.Refused(typed.copy(onBggAs = game.name)) else Adding.Added(game).also { app.collectionSync.add(me.id, game.id) }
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
