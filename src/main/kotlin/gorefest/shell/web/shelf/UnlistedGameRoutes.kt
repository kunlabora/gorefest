package gorefest.shell.web.shelf

import gorefest.core.eventsourcing.Decision
import gorefest.core.game.UnlistedGame
import gorefest.core.gameday.BringGame
import gorefest.core.gameday.BringGameDecider
import gorefest.shell.App
import gorefest.shell.auth.Login
import gorefest.shell.web.CurrentPlayer
import gorefest.shell.web.authenticated
import gorefest.shell.web.isHtmx
import gorefest.shell.web.memberGameDay
import gorefest.shell.web.message
import gorefest.shell.web.redirect
import gorefest.shell.web.respondFragment
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receiveParameters
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post

/** Adding a game that isn't on BGG from the bring page's search (U28). */
context(login: Login)
fun Route.unlistedGameRoutes(app: App) {
    /** The form for a game that isn't on BGG (U28), with the search's words as its name. */
    get("/gamedays/{id}/bring/unlisted") {
        authenticated {
            val me = contextOf<CurrentPlayer>()
            val gameDay = memberGameDay(app, me)?.takeUnless { it.closed } ?: return@authenticated call.respond(HttpStatusCode.NotFound)
            if (!isHtmx) return@authenticated redirect("/gamedays/${gameDay.id}/bring")
            respondFragment { unlistedGameForm(gameDay, UnlistedGameForm(name = UnlistedGame.name(call.parameters["name"].orEmpty()).take(UnlistedGame.MAX_NAME_LENGTH))) }
        }
    }

    /** Adds a game that isn't on BGG, for everyone (or finds the one by that name), and brings it to this game day. */
    post("/gamedays/{id}/bring/unlisted") {
        authenticated {
            val me = contextOf<CurrentPlayer>()
            val gameDay = memberGameDay(app, me)?.takeUnless { it.closed } ?: return@authenticated call.respond(HttpStatusCode.NotFound)
            val params = call.receiveParameters()
            val typed = UnlistedGameForm(params["name"].orEmpty(), params["minPlayers"].orEmpty().trim(), params["maxPlayers"].orEmpty().trim(), params["minutes"].orEmpty().trim())
            val numbers = listOf(typed.minPlayers, typed.maxPlayers, typed.minutes).map { it.toIntOrNull() }
            val problems = UnlistedGame.problems(typed.name, numbers[0], numbers[1], numbers[2])
            if (problems.isNotEmpty()) return@authenticated respondFragment { unlistedGameForm(gameDay, typed.copy(problems = problems)) }
            // No problems means all three are numbers.
            val (min, max, minutes) = numbers.filterNotNull()
            val game = app.catalog.addUnlisted(typed.name, min, max, minutes, app.clock.instant())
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
