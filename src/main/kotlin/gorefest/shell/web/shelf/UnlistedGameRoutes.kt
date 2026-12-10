package gorefest.shell.web.shelf

import gorefest.core.BggId
import gorefest.core.eventsourcing.Decision
import gorefest.core.game.Game
import gorefest.core.game.UnlistedGame
import gorefest.core.gameday.BringGame
import gorefest.core.gameday.BringGameDecider
import gorefest.shell.App
import gorefest.shell.auth.Login
import gorefest.shell.bgg.UnlistedGames
import gorefest.shell.web.CurrentPlayer
import gorefest.shell.web.authenticated
import gorefest.shell.web.isHtmx
import gorefest.shell.web.memberGameDay
import gorefest.shell.web.message
import gorefest.shell.web.redirect
import gorefest.shell.web.respondFragment
import gorefest.shell.web.safeReturnTo
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.server.html.respondHtml
import io.ktor.server.request.receiveParameters
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.get
import io.ktor.server.routing.post

/** Adding a game that isn't on BGG from the bring page's search (U28), and editing it by whoever added it (U29). */
context(login: Login)
fun Route.unlistedGameRoutes(app: App) {
    editUnlistedGameRoutes(app)

    /** The form for a game that isn't on BGG (U28), with the search's words as its name. */
    get("/gamedays/{id}/bring/unlisted") {
        authenticated {
            val me = contextOf<CurrentPlayer>()
            val gameDay = memberGameDay(app, me)?.takeUnless { it.closed } ?: return@authenticated call.respond(HttpStatusCode.NotFound)
            if (!isHtmx) return@authenticated redirect("/gamedays/${gameDay.id}/bring")
            respondFragment { unlistedGameForm(gameDay, UnlistedGameForm(name = UnlistedGame.name(call.parameters["name"].orEmpty()).take(UnlistedGame.MAX_NAME_LENGTH))) }
        }
    }

    /** Adds a game that isn't on BGG, for everyone (or finds the one by that name), puts it in my collection and brings it to this game day. */
    post("/gamedays/{id}/bring/unlisted") {
        authenticated {
            val me = contextOf<CurrentPlayer>()
            val gameDay = memberGameDay(app, me)?.takeUnless { it.closed } ?: return@authenticated call.respond(HttpStatusCode.NotFound)
            val typed = call.receiveParameters().unlistedGameForm().checked()
            if (typed.problems.isNotEmpty()) return@authenticated respondFragment { unlistedGameForm(gameDay, typed) }
            // No problems means all three are numbers.
            val (min, max, minutes) = typed.numbers().filterNotNull()
            val game = app.unlistedGames.add(typed.name, min, max, minutes, me.id, app.clock.instant())
            // It's theirs, so it goes in their collection too (SH-50); a BGG game there only ever comes from BGG.
            if (!game.onBgg) app.collectionSync.add(me.id, game.id)
            val decision = app.commands.handle(BringGameDecider, BringGame(gameDay.id, me.id, game.id, bringing = true))
            if (!isHtmx) return@authenticated redirect("/gamedays/${gameDay.id}/bring")
            call.response.header("HX-Trigger", BRING_LIST_CHANGED)
            val rejected = (decision as? Decision.Rejected)?.reason?.message()
            respondFragment {
                searchResults(
                    gameDay, listOf(bringRow(game, app.shelves.of(gameDay.id), me)), bggUnavailable = false,
                    announcement = rejected ?: "Added ${game.name}, and you're bringing it",
                )
            }
        }
    }
}

/** Editing a game by whoever added it (U29). */
context(login: Login)
fun Route.editUnlistedGameRoutes(app: App) {
    /** Editing a game I added because it isn't on BGG (U29); anyone else gets nothing. */
    get("/games/{game}/edit") {
        authenticated {
            val me = contextOf<CurrentPlayer>()
            val game = myUnlistedGame(app, me) ?: return@authenticated call.respond(HttpStatusCode.NotFound)
            val returnTo = safeReturnTo(call.parameters["returnTo"])
            call.respondHtml { editUnlistedGamePage(me, game, game.unlistedGameForm(), returnTo) }
        }
    }

    post("/games/{game}/edit") {
        authenticated {
            val me = contextOf<CurrentPlayer>()
            val game = myUnlistedGame(app, me) ?: return@authenticated call.respond(HttpStatusCode.NotFound)
            val params = call.receiveParameters()
            val returnTo = safeReturnTo(params["returnTo"])
            val typed = params.unlistedGameForm().checked()
            if (typed.problems.isNotEmpty()) return@authenticated respondFragment { editUnlistedGameForm(game, typed, returnTo) }
            val (min, max, minutes) = typed.numbers().filterNotNull()
            when (val edit = app.unlistedGames.edit(game.id, me.id, typed.name, min, max, minutes, app.clock.instant())) {
                is UnlistedGames.Edit.Edited -> redirect(returnTo)
                is UnlistedGames.Edit.NameTaken -> respondFragment { editUnlistedGameForm(game, typed.copy(nameTakenBy = edit.other.name), returnTo) }
                UnlistedGames.Edit.NotYours -> call.respond(HttpStatusCode.NotFound)
            }
        }
    }
}

/** The game in the path, if it isn't on BGG and [me] added it. */
private suspend fun RoutingContext.myUnlistedGame(app: App, me: CurrentPlayer): Game? =
    call.parameters["game"]?.toIntOrNull()?.let { app.catalog[BggId(it)] }
        ?.takeIf { !it.onBgg && app.unlistedGames.addedBy(it.id) == me.id }

/** The add or edit form's fields as typed. */
fun Parameters.unlistedGameForm() =
    UnlistedGameForm(this["name"].orEmpty(), this["minPlayers"].orEmpty().trim(), this["maxPlayers"].orEmpty().trim(), this["minutes"].orEmpty().trim())

/** The fewest and most players and the minutes, each null when it isn't a whole number. */
fun UnlistedGameForm.numbers() = listOf(minPlayers, maxPlayers, minutes).map { it.toIntOrNull() }

/** The form with what's wrong with the typed game in [UnlistedGameForm.problems]. */
fun UnlistedGameForm.checked(): UnlistedGameForm = copy(problems = numbers().let { UnlistedGame.problems(name, it[0], it[1], it[2]) })
