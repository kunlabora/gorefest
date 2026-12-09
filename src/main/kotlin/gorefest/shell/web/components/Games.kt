package gorefest.shell.web.components

import gorefest.core.PlayerId
import gorefest.core.game.Game
import kotlinx.html.ButtonType
import kotlinx.html.DIV
import kotlinx.html.FlowContent
import kotlinx.html.HtmlBlockTag
import kotlinx.html.InputType
import kotlinx.html.P
import kotlinx.html.a
import kotlinx.html.article
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.h3
import kotlinx.html.id
import kotlinx.html.img
import kotlinx.html.input
import kotlinx.html.label
import kotlinx.html.p
import kotlinx.html.role
import kotlinx.html.span
import kotlinx.html.style

/** BGG's complexity in words, as the design uses it. */
val Game.weightLabel: String
    get() = when {
        weight == 0.0 -> ""
        weight < 1.8 -> "light"
        weight < 2.6 -> "medium-light"
        weight < 3.4 -> "medium"
        weight < 4.0 -> "medium-heavy"
        else -> "heavy"
    }

/** "60–90 min", or "~120 min" when BGG's range is too wide to mean anything (campaign games). */
val Game.playtimeText: String
    get() = when {
        hasWildPlaytimeRange -> "~$typicalMinutes min"
        minPlaytime == maxPlaytime -> "$minPlaytime min"
        else -> "$minPlaytime–$maxPlaytime min"
    }

/** "60–90 min · medium · 1–4" */
val Game.facts: String
    get() = listOf(
        playtimeText,
        weightLabel,
        if (minPlayers == maxPlayers) "$minPlayers" else "$minPlayers–$maxPlayers",
        if (onBgg) "" else "not on BGG",
    ).filter { it.isNotBlank() }.joinToString(" · ")

/** BGG category / mechanic name fragments, most telling first, and the short word each one gives. */
private val TYPE_WORDS = listOf(
    "cooperative" to "Cooperative",
    "party game" to "Party",
    "abstract strategy" to "Abstract",
    "wargame" to "Wargame",
    "legacy" to "Legacy",
    "hidden roles" to "Hidden roles",
    "deck" to "Deck building",
    "worker placement" to "Worker placement",
    "engine building" to "Engine building",
    "area majority" to "Area control",
    "tile placement" to "Tile placing",
    "drafting" to "Drafting",
    "set collection" to "Set collection",
    "push your luck" to "Push your luck",
    "network and route" to "Route building",
    "trick-taking" to "Trick-taking",
    "dice" to "Dice",
    "card game" to "Card game",
)

/**
 * One or two words saying what kind of game this is ("Card game", "Cooperative"), from BGG's categories and
 * mechanics, to help people choose. Empty when none of them says anything useful.
 */
val Game.typeWords: List<String>
    get() {
        val names = (categories + mechanics).map { it.lowercase() }
        return TYPE_WORDS.filter { (fragment, _) -> names.any { fragment in it } }.map { it.second }.distinct().take(2)
    }

/** "Card game · Cooperative", or "" when [typeWords] has nothing. */
val Game.typeText: String get() = typeWords.joinToString(" · ")

/** The game's page on BoardGameGeek, which we credit wherever its data is shown. */
val Game.bggUrl: String get() = "https://boardgamegeek.com/boardgame/${id.value}"

/**
 * The game's name as a link to its BGG page. For places that aren't buttons or labels themselves. A game that isn't on
 * BGG (U28) has no page there, so its name stands alone.
 */
fun FlowContent.bggNameLink(game: Game) {
    if (!game.onBgg) return span("gf-unlisted") { +game.name }
    a(game.bggUrl, target = "_blank", classes = "gf-bgglink") {
        attributes["rel"] = "noopener noreferrer"
        +game.name
    }
}

/**
 * An image URL that is safe in `src` and inside a CSS `url('...')`: http(s) from BGG, or our own `/static/` files.
 * Quotes, backslashes, whitespace and the like are percent-encoded; parentheses stay, because BGG signs its paths
 * (`filters:strip_icc()`) and its CDN rejects them encoded. They're harmless inside a quoted `url('...')`.
 */
fun safeImageUrl(url: String): String? {
    val trimmed = url.trim()
    val ok = trimmed.startsWith("https://") || trimmed.startsWith("http://") || trimmed.startsWith("/static/")
    if (!ok) return null
    return buildString {
        for (c in trimmed) {
            if (c.code <= 0x20 || c in "'\"\\<>;{}") append('%').append("%02X".format(c.code)) else append(c)
        }
    }
}

/** Box art in its frame: the image letterboxed on a blurred copy, or a monogram when BGG has none. */
fun FlowContent.art(game: Game, extraClasses: String = "", extraStyle: String = "") {
    val image = (game.thumbnail ?: game.image)?.let(::safeImageUrl)
    if (image != null) {
        span("gf-art $extraClasses".trim()) {
            style = "--art:url('$image');$extraStyle"
            image(image, Alt.Decorative) { attributes["loading"] = "lazy" }
        }
    } else {
        span("gf-art gf-art--missing $extraClasses".trim()) {
            if (extraStyle.isNotBlank()) style = extraStyle
            attributes["data-hue"] = Math.floorMod(game.id.value, 3).toString()
            span("gf-art__mono") { attributes["aria-hidden"] = "true"; +initials(game.name) }
        }
    }
}

/** A compact game row: art, name, facts, and whatever goes on the right (a switch, a time). */
fun FlowContent.gameRow(game: Game, meta: String = game.facts, level: Level = Level.H3, trailing: HtmlBlockTag.() -> Unit = {}) = div("gf-game gf-game--compact") {
    art(game)
    div("gf-game__body") {
        heading(level, "gf-game__name") { bggNameLink(game) }
        if (meta.isNotBlank()) p("gf-game__meta") { +meta }
    }
    trailing()
}

/** A game on a shelf: art, the owner's avatar, name. */
fun FlowContent.gameTile(game: Game, owner: PlayerId?, ownerName: String?) = div("gf-tile") {
    art(game)
    span("gf-tile__owner") { if (owner != null) avatar(owner, ownerName) }
    span("gf-tile__name") { bggNameLink(game) }
}

/**
 * Game tiles to pick from, as one group named [question]: radios sent as [name] for "which game?", checkboxes with [multiple]
 * for "which games?". A search's results are a group of their own, asking the same question.
 */
fun FlowContent.gameTiles(question: String, name: String, multiple: Boolean = false, id: String? = null, tiles: context(TileGroup) DIV.() -> Unit) =
    div("gf-tiles") {
        if (id != null) this.id = id
        role = "group"
        attributes["aria-label"] = AccessibleName(question).text
        tiles(TileGroup(name, multiple), this)
    }

/** One game in its [gameTiles] group, ticked when [checked]. */
context(group: TileGroup)
fun FlowContent.gameTileChoice(game: Game, checked: Boolean) = label("gf-tile") {
    input(if (group.multiple) InputType.checkBox else InputType.radio, name = group.name) {
        value = game.id.toString()
        this.checked = checked
        // The log form warns when fewer are ticked than the game needs (U23).
        attributes["data-min-players"] = game.minPlayers.toString()
    }
    art(game)
    span("gf-tile__name") { +game.name }
}

/**
 * A numbered pick (payoff podium, suggestions): the first one large with wide art.
 * [meta] fills the facts line, [reason] says why.
 */
/** [note]: a second line under the reason, such as who can explain it (U22). */
fun FlowContent.rankedGame(rank: Int, game: Game, reason: String, level: Level = Level.H3, note: String? = null, meta: P.() -> Unit = { +game.facts }) =
    article(if (rank == 1) "gf-game gf-game--large" else "gf-game") {
        span("gf-game__rank") { +"$rank" }
        art(game, if (rank == 1) "gf-art--wide" else "")
        div("gf-game__body") {
            heading(level, "gf-game__name") { bggNameLink(game) }
            if (game.typeText.isNotEmpty()) p("gf-game__type") { +game.typeText }
            p("gf-game__meta") { meta() }
            p("gf-game__reason") { icon("spark"); +reason }
            if (note != null) p("gf-game__reason") { icon("users"); +note }
        }
    }

/**
 * "Which of these two?": two big pick buttons (answer A or B) with "or" between them, dealt in.
 * With [keyIds], the picks get ids `pick-a` / `pick-b` for the keyboard shortcuts.
 */
fun FlowContent.duel(a: Game, b: Game, keyIds: Boolean = false) = div("gf-duel gf-deal") {
    pick(a, "A", keyIds)
    span("gf-duel__or") { attributes["aria-hidden"] = "true"; +"or" }
    pick(b, "B", keyIds)
}

/** One "Haven't played this" button under each game of a duel (answers `UNPLAYED_A` and `UNPLAYED_B`), for when only one of the two is new to you. */
fun FlowContent.duelUnplayed(a: Game, b: Game) = div("gf-unplayed") {
    listOf("A" to a, "B" to b).forEach { (key, game) ->
        button(type = ButtonType.submit, classes = "gf-unplayed__button") {
            name = "answer"
            value = "UNPLAYED_$key"
            attributes["aria-label"] = "Haven't played ${game.name}"
            icon("unplayed")
            +"Haven't played this"
        }
    }
}

/** The three answers under a duel: [firstLabel] says "haven't played" (it covers both games), then both meh and both great. With [keyIds], "both meh" and "both great" get ids `answer-meh` / `answer-great` for the 2 and 1 keys. */
fun FlowContent.duelAnswers(firstLabel: String = "Haven't played", keyIds: Boolean = false) = div("gf-answers") {
    answer("UNPLAYED", firstLabel, "unplayed")
    answer("BOTH_MEH", "Both meh", "meh", id = if (keyIds) "answer-meh" else null)
    answer("BOTH_GREAT", "Both great", "star", great = true, id = if (keyIds) "answer-great" else null)
}

private fun FlowContent.pick(game: Game, key: String, keyId: Boolean) = button(type = ButtonType.submit, classes = "gf-pick") {
    if (keyId) id = "pick-${key.lowercase()}"
    name = "answer"
    value = key
    span("gf-pick__key") { attributes["aria-hidden"] = "true"; +key }
    art(game)
    span("gf-pick__name") { +game.name }
    if (game.typeText.isNotEmpty()) span("gf-pick__type") { +game.typeText }
    span("gf-pick__facts") { +game.facts }
    spinner()
}

private fun FlowContent.answer(value: String, label: String, iconName: String, great: Boolean = false, id: String? = null) =
    button(type = ButtonType.submit, classes = if (great) "gf-answer gf-answer--great" else "gf-answer") {
        if (id != null) this.id = id
        name = "answer"
        this.value = value
        icon(iconName)
        +label
    }

/**
 * "I can explain this" on a game row (U22): posts the other answer to [action] and swaps the row [rowId] for the answer,
 * so the toggle keeps an id and focus comes back to it.
 */
fun FlowContent.explainToggle(game: Game, canExplain: Boolean, action: String, rowId: String) =
    chipToggle("I can explain this", pressed = canExplain, says = "I can explain ${game.name}") {
        id = "$rowId-explain"
        hx("post", action)
        hx("vals", """{"canExplain": "${!canExplain}"}""")
        hx("target", "#$rowId")
        hx("swap", "outerHTML")
    }

/** What an "I can explain this" toggle announces once it saved (U22). */
fun explainAnnouncement(game: Game, canExplain: Boolean) =
    if (canExplain) "You can explain ${game.name}" else "${game.name} is no longer marked as one you can explain"
