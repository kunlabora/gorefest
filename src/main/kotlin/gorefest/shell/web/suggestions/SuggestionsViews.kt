package gorefest.shell.web.suggestions

import gorefest.core.PlayerId
import gorefest.core.gameday.GameDaySummary
import gorefest.core.matching.Suggestion
import gorefest.core.matching.Suggestions
import gorefest.shell.web.CurrentPlayer
import gorefest.shell.web.components.*
import kotlinx.html.*

/** Hidden marker in the table form: present-but-empty `players` means nobody is ticked, not everybody. */
const val TABLE_SET = "tableSet"

/** Time options: label to budget in minutes (null: any). */
val TIMES = listOf("Any" to null, "45m" to 45, "90m" to 90, "2h" to 120, "3h+" to 240)

/**
 * What a table is picked for: a game day or a game night (U11). [base] is its page; [tasteRound] is where to learn your
 * taste for it, if anywhere; [log] is where to log a play, once plays can be logged (U23).
 */
data class TableEvent(val base: String, val title: String, val players: List<PlayerId>, val tasteRound: String?, val log: String? = null) {
    companion object {
        fun of(gameDay: GameDaySummary, logOpen: Boolean = false) = TableEvent(
            "/gamedays/${gameDay.id}", gameDay.title, gameDay.players, "/gamedays/${gameDay.id}/taste",
            log = "/gamedays/${gameDay.id}/log".takeIf { logOpen && !gameDay.cancelled },
        )
    }
}

/** The table picker: who's playing, how long, and the suggestions for that. [chosen] is null for "everyone"; [table] is who that comes to. */
data class TableView(
    val event: TableEvent,
    val names: Map<PlayerId, String>,
    val chosen: Set<String>?,
    val table: List<PlayerId>,
    val time: String,
    val suggestions: Suggestions,
    val tableSize: Int,
    val me: CurrentPlayer,
    /** Played without an account at this table (U31): they count in [tableSize] and the matching, and ride along to "We played this". */
    val guests: Int = 0,
)

fun HTML.tablePage(view: TableView) = page(
    "Pick a game",
    site = SiteBar(view.me, Nav.GAME_DAYS),
    mainClasses = "gf-body--pick",
) {
    wrap {
        crumb(view.event.base, view.event.title)
        heading(Level.H1, "gf-h1 gf-picker__title") { +"Pick a game" }
        div("gf-picker") {
            form(classes = "gf-picker__side") {
                id = "table-form"
                hx("get", "${view.event.base}/suggestions")
                hx("trigger", "change")
                hx("target", "#suggestions")
                hx("swap", "outerHTML")
                hiddenInput(TABLE_SET, "1")
                section("gf-card gf-picker__panel") {
                    sectionHeading("Who's at the table?")
                    playerChips(view.event.players, view.names, checked = { view.chosen == null || it.toString() in view.chosen })
                    guestsChoice(view.guests, idPrefix = "guests")
                    sectionHeading("How long?")
                    segmented("time", "Time", TIMES.map { it.first }, checked = view.time, idPrefix = "time")
                }
            }
            consumer.suggestions(view)
        }
    }
}

/** What a screen reader hears when the picks change: the games in order, or why nothing fits. */
private fun TableView.announcement(): String = when (val s = suggestions) {
    is Suggestions.Found -> "Play this: ${s.top.map { it.game.name }.joinAnd()}"
    is Suggestions.NothingFits -> s.title()
}

/**
 * The answer, swapped whenever the table form changes: the collapsed table bar (phone) and the picks.
 * The root lays out as the page's own grid cells (`display: contents`), so the bar sits above the form on the phone.
 */
fun TagConsumer<*>.suggestions(view: TableView) = section("gf-picker__answer") {
    id = "suggestions"
    announce(view.announcement())
    tableBar(view)
    div("gf-picker__results") {
        when (val suggestions = view.suggestions) {
            is Suggestions.Found -> {
                sectionHeading("Play this")
                if (suggestions.unknown.isNotEmpty()) unknownTaste(suggestions.unknown, view.table.size, view.event, view.names, view.me.id)
                suggestions.top.take(1).forEach { s ->
                    rankedGame(1, s.game, s.reason.text(), note = s.explainerNote()) { icon("clock"); +"~${s.minutes} min ${if (view.tableSize == 1) "for you" else "for the ${view.tableSize} of you"}" }
                    playedThis(view, s)
                }
                if (suggestions.top.size > 1) div("gf-picker__more") {
                    suggestions.top.drop(1).forEachIndexed { i, s ->
                        rankedGame(i + 2, s.game, s.reason.text(), note = s.explainerNote()) { icon("clock"); +"~${s.minutes} min ${if (view.tableSize == 1) "for you" else "for ${view.tableSize}"}" }
                        playedThis(view, s)
                    }
                }
            }
            is Suggestions.NothingFits -> emptyState(suggestions.title(), suggestions.text(), level = Level.H3) {
                if (suggestions !is Suggestions.NothingFits.NoGameInTime) return@emptyState
                val relax = suggestions.relaxTo ?: return@emptyState
                val fitsThen = suggestions.fitsThen
                val label = TIMES.firstOrNull { it.second == relax }?.first ?: "Any"
                div("gf-stack") {
                    style = "width: 100%"
                    relaxButton(label, "Try ${relax.asDuration()}: $fitsThen ${if (fitsThen == 1) "game fits" else "games fit"}")
                }
            }
        }
    }
}

/** On the phone the table form folds away: this bar says who and how long, and "Change" unfolds it. */
private fun FlowContent.tableBar(view: TableView) = div("gf-tablebar") {
    avatarStack(view.table, view.names, max = 4)
    div("gf-tablebar__text") {
        b { +if (view.tableSize == 0) "Nobody at the table" else "${view.tableSize} at the table" }
        span("gf-muted gf-small") {
            +when (view.time) {
                "Any" -> "Any length"
                "3h+" -> "3 hours or more"
                else -> TIMES.firstOrNull { it.first == view.time }?.second?.let { "Up to ${it.asDuration()}" } ?: "Any length"
            }
        }
    }
    actionButton("Change", ButtonStyle.SECONDARY, ButtonSize.SMALL, controls = "table-form") {
        hyperscript("on click toggle .is-open on #table-form")
    }
}

/** Picks that time option in the form above, which re-asks for suggestions. */
private fun FlowContent.relaxButton(timeLabel: String, text: String) = actionButton(text, ButtonStyle.PRIMARY, block = true) {
    hyperscript("on click set #time-${timeLabel.idSlug()}.checked to true then send change to #table-form")
}

/**
 * Says what the picks lean on when taste is missing, and lets the viewer fix their own part:
 * a few pairs turn "fits the table" into "you'll like it".
 */
private fun FlowContent.unknownTaste(unknown: List<PlayerId>, tableSize: Int, event: TableEvent, names: Map<PlayerId, String>, me: PlayerId) {
    val text = if (unknown.size == tableSize) {
        "${if (tableSize == 1) "We don't know your taste yet" else "Nobody at this table has done a taste round yet"}, so these picks go by player count, playing time and who's keen to play what."
    } else {
        val who = unknown.map { if (it == me) "you" else names[it] ?: "someone" }.sortedBy { it != "you" }.joinAnd()
        "Picks for $who go by player count and playing time: we haven't learned ${if (me in unknown) "your" else "their"} taste yet."
    }
    notice("spark") { +text }
    if (me in unknown && event.tasteRound != null) linkButton(event.tasteRound, "Take the 2-minute taste round", ButtonStyle.SECONDARY)
}

/** Who at the table can explain it, when someone there is new to it (U22). */
private fun Suggestion.explainerNote() = explainers.takeIf { it.isNotEmpty() }?.let(::canExplainText)

/** "We played this": the log with this game and this table filled in, so nobody logs a table of one by mistake (U23). */
private fun FlowContent.playedThis(view: TableView, s: Suggestion) {
    val log = view.event.log ?: return
    val href = "$log?game=${s.game.id}&" + (if (view.guests > 0) "guests=${view.guests}&" else "") + view.table.joinToString("&") { "players=$it" }
    linkButton(href, if (view.tableSize == 1) "I played this" else "We played this", ButtonStyle.GHOST, ButtonSize.SMALL, says = "Log ${s.game.name} for this table")
}
