package gorefest.shell.web.bgg

import gorefest.core.BggId
import gorefest.core.game.Game
import gorefest.shell.bgg.CollectionSyncState
import gorefest.shell.bgg.SyncStatus
import gorefest.shell.web.CurrentPlayer
import gorefest.shell.web.components.*
import gorefest.shell.web.request.bringRequestsSwitch
import gorefest.shell.web.shelf.UnlistedGameForm
import gorefest.shell.web.shelf.unlistedGameFields
import kotlinx.html.*

/**
 * [games]: the ones from BGG; [explains]: the games I said I can explain (U22); [explainsElsewhere]: those of them not in
 * my collection, so I can take the mark back; [linked]: whether there is a BGG account to sync from at all.
 */
data class CollectionView(
    val sync: CollectionSyncState?, val games: List<Game>, val explains: Set<BggId> = emptySet(), val explainsElsewhere: List<Game> = emptyList(),
    val linked: Boolean = true,
)

/** Sent when a game went in or out of my collection by hand (U30), so the BGG part, with its explain list, reloads. */
const val COLLECTION_CHANGED = "collection-changed"

/** The games not on BGG in my collection (U30), with the ones I added myself, which I can edit (U29). */
data class AddedGamesView(val games: List<Game>, val explains: Set<BggId>, val mine: Set<BggId>)

/** [onward] is where the player was going before linking BGG (bringing games, say): it gets the page's one brand button. */
fun HTML.collectionPage(
    view: CollectionView, added: AddedGamesView, me: CurrentPlayer, bringRequestsAllowed: Boolean, onward: String? = null,
    addForm: UnlistedGameForm? = null, addAlert: String? = null,
) = page("Your collection", site = SiteBar(me, Nav.COLLECTION)) {
    wrap("gf-collection") {
        p("gf-kicker") { +"BoardGameGeek" }
        pageHeading("Your collection")
        if (onward != null) div("gf-continue") {
            linkButton(onward, onwardLabel(onward), ButtonStyle.PRIMARY, ButtonSize.LARGE)
            p("gf-small gf-muted") { +"Your games are on their way from BGG; you can carry on while they load." }
        }
        consumer.bringRequestsSwitch(bringRequestsAllowed)
        // The games not on BGG first: a short list, so adding one isn't hidden under a long BGG collection.
        consumer.addedGames(added, addForm, alert = addAlert)
        sectionHeading("From BGG")
        consumer.collection(view)
    }
}

private fun onwardLabel(path: String) = if (path.endsWith("/bring")) "Back to bringing games" else "Carry on"

/**
 * Polls every 2 s while BGG is still working, then shows the games. Once it's done (or there's no BGG link), it reloads
 * quietly when a game went in or out of the collection by hand, which moves it in or out of the explain list (U30).
 */
fun TagConsumer<*>.collection(view: CollectionView, quiet: Boolean = false) = div("gf-stack") {
    id = "collection"
    val sync = view.sync
    val polling = view.linked && (sync == null || sync.status == SyncStatus.QUEUED)
    hx("get", if (polling) "/collection/status" else "/collection/status?quiet=true")
    hx("trigger", if (polling) "every 2s" else "$COLLECTION_CHANGED from:body")
    hx("swap", "outerHTML")
    if (quiet || !view.linked) refreshesQuietly() else announce(syncAnnouncement(view))
    when {
        !view.linked -> linkOffer(view)
        sync == null || sync.status == SyncStatus.QUEUED -> {
            busyNotice(sync?.message ?: "Asking BGG for your collection")
            p("gf-small gf-muted") { +"BGG can take a few minutes for big collections. You can leave this page; it carries on." }
        }
        sync.status == SyncStatus.FAILED -> {
            errorNotice(sync.message ?: "That didn't work.")
            syncButton("Try again")
        }
        else -> syncedGames(view, sync.username)
    }
}

/** Without a BGG link: the offer to link one, and any marks on games outside the collection. */
private fun FlowContent.linkOffer(view: CollectionView) {
    p("gf-muted") {
        +"Link your BGG account to bring in the games you own there. "
        a("/bgg?returnTo=%2Fcollection", classes = "gf-link") { +"Link BGG" }
    }
    explainsElsewhere(view.explainsElsewhere)
}

private fun syncAnnouncement(view: CollectionView): String = when (view.sync?.status) {
    SyncStatus.QUEUED, null -> view.sync?.message ?: "Asking BGG for your collection"
    SyncStatus.FAILED -> view.sync.message ?: "That didn't work."
    SyncStatus.DONE -> "${view.games.size.of("game")} from BGG"
}

private fun FlowContent.syncedGames(view: CollectionView, username: String) {
    p("gf-muted") { +"${view.games.size} games from $username on BGG." }
    if (view.games.isEmpty()) emptyState("No games in your BGG collection", "Mark games as owned on BGG, then sync again.")
    else ul("gf-list gf-collection__list") { view.games.forEach { consumer.collectionItem(it, canExplain = it.id in view.explains) } }
    explainsElsewhere(view.explainsElsewhere)
    syncButton("Sync again")
}

/**
 * One game in my collection, with "I can explain this" (U22). Answers the toggle on its own, so it keeps an id. A game not
 * on BGG can be taken out ([removable], U30), and edited by whoever added it ([editable], U29).
 */
fun TagConsumer<*>.collectionItem(game: Game, canExplain: Boolean, announcement: String? = null, removable: Boolean = false, editable: Boolean = false) = li {
    val rowId = "collection-${game.id}"
    id = rowId
    if (announcement != null) announce(announcement)
    gameRow(game, level = Level.H2) {
        explainToggle(game, canExplain, "/collection/${game.id}/explain", rowId)
    }
    if (editable || removable) div("gf-wish") {
        if (editable) linkButton("/games/${game.id}/edit?returnTo=%2Fcollection", "Edit game", ButtonStyle.GHOST, ButtonSize.SMALL, says = "Edit ${game.name}")
        if (removable) actionButton("Remove", ButtonStyle.GHOST, ButtonSize.SMALL, says = "Remove ${game.name} from your collection") {
            id = "$rowId-remove"
            hx("post", "/collection/${game.id}/remove")
            hx("target", "#collection-added")
            hx("swap", "outerHTML")
        }
    }
}

/**
 * The games not on BGG in my collection (U30), and the way to add one: the button, or the form in its place ([form]).
 * Outside `#collection`, so the sync's polling doesn't redraw it.
 */
fun TagConsumer<*>.addedGames(view: AddedGamesView, form: UnlistedGameForm? = null, announcement: String? = null, alert: String? = null) = section("gf-stack") {
    id = "collection-added"
    if (announcement != null) announce(announcement)
    sectionHeading("Not on BGG")
    p("gf-small gf-muted") { +"Games you own that BGG doesn't have, like a friend's own design. Syncing with BGG leaves them here." }
    if (view.games.isNotEmpty()) ul("gf-list gf-collection__list") {
        view.games.forEach { collectionItem(it, canExplain = it.id in view.explains, removable = true, editable = it.id in view.mine) }
    }
    if (form == null) {
        actionButton("Add a game that's not on BGG", ButtonStyle.SECONDARY, icon = "plus") {
            id = "unlisted-add"
            hx("get", "/collection/unlisted")
            hx("target", "#collection-added")
            hx("swap", "outerHTML")
        }
    } else {
        form(action = "/collection/unlisted", method = FormMethod.post, classes = "gf-card gf-unlisted-form") {
            hx("post", "/collection/unlisted")
            hx("target", "#collection-added")
            hx("swap", "outerHTML")
            heading(Level.H3, "Add a game that's not on BGG")
            if (alert != null) errorNotice(alert)
            p("gf-small gf-muted") { +"It goes in your collection, and everyone can find it in search. Players and time help pick it for the right table." }
            unlistedGameFields(form)
            div("gf-unlisted-form__actions") {
                actionButton("Add it", ButtonStyle.PRIMARY, submit = true, spinner = true)
                textButton("Never mind") {
                    hx("get", "/collection/added")
                    hx("target", "#collection-added")
                    hx("swap", "outerHTML")
                }
            }
        }
    }
}

/** Marked games outside the collection (U22): listed so every mark can be taken back. */
private fun FlowContent.explainsElsewhere(games: List<Game>) {
    if (games.isEmpty()) return
    sectionHeading("You can also explain")
    p("gf-small gf-muted") { +"Games you marked on a shelf, or that left your collection. Untick one to take the mark back." }
    ul("gf-list gf-collection__list") { games.forEach { consumer.collectionItem(it, canExplain = true) } }
}

private fun FlowContent.syncButton(label: String) = actionButton(label, ButtonStyle.SECONDARY, block = true, icon = "refresh") {
    hx("post", "/collection/sync")
    hx("target", "#collection")
    hx("swap", "outerHTML")
}
