package gorefest.shell.web.shelf

import gorefest.core.game.Game
import gorefest.core.game.UnlistedGame
import gorefest.core.game.UnlistedGame.Problem
import gorefest.core.gameday.GameDaySummary
import gorefest.shell.web.CurrentPlayer
import gorefest.shell.web.components.*
import kotlinx.html.*

/** The form filled in with [this] game, for editing it (U29). */
fun Game.unlistedGameForm() = UnlistedGameForm(name, "$minPlayers", "$maxPlayers", "$typicalMinutes")

/** The form for a game that isn't on BGG (U28), in place of the search results; adding it also brings it, and puts it in my collection. */
fun TagConsumer<*>.unlistedGameForm(gameDay: GameDaySummary, form: UnlistedGameForm) = div("gf-bring__results") {
    id = "search-results"
    announce(if (form.problems.isEmpty()) "Add a game that's not on BGG" else "Check the game's details")
    form(action = "/gamedays/${gameDay.id}/bring/unlisted", method = FormMethod.post, classes = "gf-card gf-unlisted-form") {
        hx("post", "/gamedays/${gameDay.id}/bring/unlisted")
        hx("target", "#search-results")
        hx("swap", "outerHTML")
        sectionHeading("Add a game that's not on BGG")
        p("gf-small gf-muted") { +"It goes in your collection, and everyone can find it in search afterwards and bring their own copy. Players and time help pick it for the right table." }
        unlistedGameFields(form)
        div("gf-unlisted-form__actions") {
            actionButton("Add and bring it", ButtonStyle.PRIMARY, submit = true, spinner = true)
            textButton("Never mind") {
                hx("get", "/gamedays/${gameDay.id}/bring/search")
                hx("target", "#search-results")
                hx("swap", "outerHTML")
            }
        }
    }
}

/** The name, players and minutes of a game that isn't on BGG, for adding it (U28) and editing it (U29). */
fun FlowContent.unlistedGameFields(form: UnlistedGameForm) {
    field("unlisted-name", "Name", error = form.problems.firstOrNull { it == Problem.NAME_MISSING || it == Problem.NAME_TOO_LONG }?.text()
        ?: form.nameTakenBy?.let { "There's already a game called \u201c$it\u201d." }
        ?: form.onBggAs?.let { "That's on BGG as $it. Mark it as owned there, then sync." }) {
        fieldInput("name") { required = true; maxLength = UnlistedGame.MAX_NAME_LENGTH.toString(); value = form.name }
    }
    val minBad = form.minPlayers.toIntOrNull()?.let { it in 1..UnlistedGame.MAX_PLAYERS } != true
    val playersError = form.problems.firstOrNull { it == Problem.PLAYERS_OUT_OF_RANGE || it == Problem.PLAYERS_THE_WRONG_WAY_ROUND }?.text()
    div("gf-newform__two") {
        field("unlisted-min-players", "Fewest players", error = playersError?.takeIf { minBad }) {
            wholeNumberInput("minPlayers", form.minPlayers, 1, UnlistedGame.MAX_PLAYERS)
        }
        field("unlisted-max-players", "Most players", error = playersError?.takeIf { !minBad }) {
            wholeNumberInput("maxPlayers", form.maxPlayers, 1, UnlistedGame.MAX_PLAYERS)
        }
    }
    field("unlisted-minutes", "Minutes for a game", hint = "Roughly, for a group that knows it.", error = form.problems.firstOrNull { it == Problem.MINUTES_OUT_OF_RANGE }?.text()) {
        wholeNumberInput("minutes", form.minutes, UnlistedGame.MIN_MINUTES, UnlistedGame.MAX_MINUTES)
    }
}

fun Problem.text(): String = when (this) {
    Problem.NAME_MISSING -> "Give the game a name."
    Problem.NAME_TOO_LONG -> "Keep the name to ${UnlistedGame.MAX_NAME_LENGTH} characters."
    Problem.PLAYERS_OUT_OF_RANGE -> "Players go from 1 to ${UnlistedGame.MAX_PLAYERS}."
    Problem.PLAYERS_THE_WRONG_WAY_ROUND -> "The most players can't be fewer than the fewest."
    Problem.MINUTES_OUT_OF_RANGE -> "A game takes between ${UnlistedGame.MIN_MINUTES} and ${UnlistedGame.MAX_MINUTES} minutes."
}

/** One game as a tile with its tick. Search results use [prefix] "search" so they don't share ids with the same game in the list. */
fun TagConsumer<*>.bringItem(gameDay: GameDaySummary, row: BringRow, readOnly: Boolean, error: String? = null, prefix: String = "bring") = li {
    val rowId = "$prefix-${row.game.id}"
    id = rowId
    announce(if (row.bringing) "Bringing ${row.game.name}" else "Not bringing ${row.game.name}")
    switchTile("bringing", "Bringing ${row.game.name}", checked = row.bringing, classes = "gf-tile gf-bringtile", id = "$rowId-switch", disabled = readOnly, configure = {
        hx("post", "/gamedays/${gameDay.id}/shelf/${row.game.id}")
        hx("trigger", "change")
        hx("target", "#$rowId")
        hx("swap", "outerHTML")
        hx("vals", """{"row": "$prefix"}""")
    }) {
        art(row.game)
        span("gf-tile__name") { bggNameLink(row.game) }
    }
    if (error != null) fieldError(error)
}

/** Editing a game I added because it isn't on BGG (U29): the same fields as adding it. */
fun HTML.editUnlistedGamePage(me: CurrentPlayer, game: Game, form: UnlistedGameForm, returnTo: String) =
    page("Edit ${game.name}", site = SiteBar(me, Nav.GAME_DAYS)) {
        wrap {
            crumb(returnTo, "Back")
            pageHeading("Edit ${game.name}")
            p("gf-lede gf-muted") { +"You added this game, so you can fix it. It changes for everyone, on every game day it's on." }
            consumer.editUnlistedGameForm(game, form, returnTo)
        }
    }

fun TagConsumer<*>.editUnlistedGameForm(game: Game, form: UnlistedGameForm, returnTo: String) =
    form(action = "/games/${game.id}/edit", method = FormMethod.post, classes = "gf-card gf-unlisted-form gf-unlisted-form--page") {
        id = "unlisted-edit-form"
        announce(if (form.problems.isEmpty() && form.nameTakenBy == null) "Edit ${game.name}" else "Check the game's details")
        hx("post", "/games/${game.id}/edit")
        hx("swap", "outerHTML")
        hiddenInput("returnTo", returnTo)
        unlistedGameFields(form)
        div("gf-unlisted-form__actions") {
            actionButton("Save", ButtonStyle.PRIMARY, submit = true, spinner = true)
            a(returnTo, classes = "gf-link") { +"Never mind" }
        }
    }
