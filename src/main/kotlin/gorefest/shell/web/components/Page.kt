package gorefest.shell.web.components

import kotlinx.html.ButtonType
import gorefest.shell.web.CurrentPlayer
import kotlinx.html.DIV
import kotlinx.html.nav
import kotlinx.html.FlowContent
import kotlinx.html.footer
import kotlinx.html.FormMethod
import kotlinx.html.HEAD
import kotlinx.html.HTML
import kotlinx.html.HTMLTag
import kotlinx.html.MAIN
import kotlinx.html.a
import kotlinx.html.body
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.head
import kotlinx.html.header
import kotlinx.html.id
import kotlinx.html.img
import kotlinx.html.lang
import kotlinx.html.link
import kotlinx.html.main
import kotlinx.html.meta
import kotlinx.html.p
import kotlinx.html.role
import kotlinx.html.script
import kotlinx.html.span
import kotlinx.html.style
import kotlinx.html.title
import kotlinx.html.unsafe
import java.util.concurrent.ConcurrentHashMap

/**
 * The page shell from the design system (docs/design): an app bar, the scrolling body,
 * and an optional dock at the bottom for the screen's primary action.
 * A page with a [site] bar is the redesigned shell: wordmark, nav and your avatar, and the wide frame. [appBar] then only holds the page's own actions.
 * A [wide] page drops the phone-width column on desktop and lays out its own bands (the login landing).
 */
fun HTML.page(
    title: String,
    appBar: FlowContent.() -> Unit = {},
    dock: (DIV.() -> Unit)? = null,
    head: HEAD.() -> Unit = {},
    mainClasses: String = "",
    mainId: String? = null,
    wide: Boolean = false,
    site: SiteBar? = null,
    content: MAIN.() -> Unit,
) {
    lang = "en"
    head {
        meta(charset = "utf-8")
        meta(name = "viewport", content = "width=device-width, initial-scale=1")
        title(title)
        // The app is for one friend group: keep it out of search engines (see also robots.txt and X-Robots-Tag).
        meta(name = "robots", content = "noindex, nofollow, noarchive, noimageindex")
        // First, and blocking: it sets the saved theme before anything paints.
        script(src = "/static/js/theme.js") {}
        // The two fonts every page uses, fetched while the stylesheet still loads (fonts need crossorigin even from the same origin).
        PRELOADED_FONTS.forEach { font ->
            link(rel = "preload", href = "/static/fonts/$font", type = "font/woff2") { attributes["as"] = "font"; attributes["crossorigin"] = "" }
        }
        link(rel = "icon", href = "/static/icons/favicon.svg", type = "image/svg+xml")
        link(rel = "icon", href = "/static/icons/favicon.ico") { attributes["sizes"] = "any" }
        link(rel = "apple-touch-icon", href = "/static/icons/apple-touch-icon.png")
        link(rel = "stylesheet", href = "/static/css/tokens.css")
        link(rel = "stylesheet", href = "/static/css/gorefest.css")
        script(src = "/webjars/htmx.org/dist/htmx.min.js") {}
        script(src = "/static/js/htmx-config.js") {}
        script(src = "/webjars/hyperscript.org/dist/_hyperscript.min.js") {}
        script(src = "/static/js/forms.js") {}
        head()
    }
    body {
        div(if (wide || site != null) "gf-screen gf-screen--wide" else "gf-screen") {
            header("gf-appbar") {
                if (site != null) siteBar(site, appBar) else {
                    appBar()
                    themeToggle()
                }
            }
            main("gf-body $mainClasses".trim()) {
                if (mainId != null) id = mainId
                content()
            }
            if (dock != null) div("gf-dock") { dock() }
            // The one place a swap's [announce] sentence is read out (static/js/htmx-config.js): it stays put while regions are replaced.
            p("gf-vh") { id = ANNOUNCER; role = "status" }
            footer("gf-footer") {
                bggCredit()
                p("gf-credit") { a("/privacy") { +"Privacy" } }
                p("gf-credit gf-credit--version") { a("/release-notes") { +"Boardfest v$APP_VERSION" } }
            }
        }
    }
}

/** Read from `version.properties`, which Gradle fills from the project version, so the footer always shows the built jar's version. */
val APP_VERSION: String = object {}.javaClass.getResourceAsStream("/version.properties")
    ?.use { java.util.Properties().apply { load(it) }.getProperty("version") } ?: "dev"

private val PRELOADED_FONTS = listOf("atkinson-hyperlegible-next-latin.woff2", "bricolage-grotesque-latin.woff2")

/** BoardGameGeek's data and box art are on every screen, so every screen carries its "Powered by BGG" logo, linked to the site. */
fun FlowContent.bggCredit() = p("gf-credit") {
    a("https://boardgamegeek.com", target = "_blank", classes = "gf-credit__logo") {
        attributes["rel"] = "noopener noreferrer"
        image("/static/poweredbybgg.webp", Alt.Text("Powered by BGG")) { width = "120"; height = "35"; attributes["loading"] = "lazy" }
    }
}

fun FlowContent.appBarTitle(text: String) = span("gf-appbar__title") { +text }

/** Which nav item is current, and who is looking: the redesigned app bar (docs/design/Gorefest App Redesign.html). */
data class SiteBar(val me: CurrentPlayer, val current: Nav?)

enum class Nav(val href: String, val label: String) { GAME_DAYS("/", "Game days"), COLLECTION("/collection", "Collection") }

private fun FlowContent.siteBar(site: SiteBar, actions: FlowContent.() -> Unit) {
    wordmark()
    nav("gf-nav") {
        attributes["aria-label"] = "Main"
        Nav.entries.forEach { item ->
            a(item.href) {
                if (item == site.current) attributes["aria-current"] = "page"
                +item.label
            }
        }
    }
    span("gf-appbar__end gf-appbar__actions") {
        actions()
        a("/account", classes = "gf-appbar__account") {
            attributes["aria-label"] = "Your account"
            avatar(site.me.id, site.me.name)
        }
        themeToggle()
    }
}

/** A quiet "back" link above a page's heading (replaces the app bar's back arrow on redesigned pages). */
fun FlowContent.crumb(href: String, label: String) = a(href, classes = "gf-crumb") { icon("back"); +label }

/** A centred 1080px column; the unit every redesigned page is built from. */
fun FlowContent.wrap(classes: String = "", content: DIV.() -> Unit) = div(("gf-wrap " + classes).trim()) { content() }

/** A full-width band across the page; [sunk] puts it on the sunk surface to group secondary material. */
fun FlowContent.band(sunk: Boolean = false, classes: String = "", content: DIV.() -> Unit) =
    div(("gf-band " + (if (sunk) "gf-band--sunk " else "") + classes).trim()) { wrap { content() } }

/** Copy on one side, the picture on the other: two columns from 720px, stacked below. */
fun FlowContent.split(classes: String = "", content: DIV.() -> Unit) = div(("gf-split " + classes).trim()) { content() }

/** The brand in the app bar, and the way home on every page at any width: phones hide the nav (WEB-23). Signed out, home is sign-in. */
fun FlowContent.wordmark() = a("/", classes = "gf-wordmark") {
    unsafe {
        +"""<svg class="gf-wordmark__logo" viewBox="0 0 32 32" aria-hidden="true"><rect width="32" height="32" rx="7"/><g><circle cx="10" cy="10" r="2.9"/><circle cx="22" cy="10" r="2.9"/><circle cx="16" cy="16" r="2.9"/><circle cx="10" cy="22" r="2.9"/><circle cx="22" cy="22" r="2.9"/></g></svg>"""
    }
    +"Boardfest"
}

fun FlowContent.backLink(href: String, label: String) = a(href, classes = "gf-iconbtn") {
    attributes["aria-label"] = label
    icon("back")
}

/** A small ghost action at the right end of the app bar ("Edit", "Done for now", "Skip"). */
fun FlowContent.appBarAction(href: String, label: String) = a(href, classes = "gf-btn gf-btn--ghost gf-btn--sm gf-appbar__end") { +label }

/** An icon from docs/design/icons, inlined so it takes the text colour. */
fun HTMLTag.icon(name: String) = unsafe { +Icons.svg(name) }

object Icons {
    private val cache = ConcurrentHashMap<String, String>()

    fun svg(name: String): String = cache.getOrPut(name) {
        val file = Icons::class.java.getResource("/static/icons/$name.svg")?.readText()
            ?: error("No icon '$name' in docs/design/icons")
        file.trim()
            .replace("stroke=\"#38023b\"", "stroke=\"currentColor\"")
            .replaceFirst("<svg ", "<svg class=\"gf-icon\" aria-hidden=\"true\" ")
    }
}

fun FlowContent.logoutButton() = form(action = "/logout", method = FormMethod.post, classes = "gf-appbar__end") {
    button(type = ButtonType.submit, classes = "gf-btn gf-btn--ghost gf-btn--sm") { +"Log out" }
}

/** htmx attribute, e.g. `hx("post", "/gamedays")` → `hx-post="/gamedays"`. */
fun HTMLTag.hx(name: String, value: String) {
    attributes["hx-$name"] = value
}

/** hyperscript `_` attribute. */
fun HTMLTag.hyperscript(script: String) {
    attributes["_"] = script
}

/**
 * Asks [message] before the form submits, and stops it on "Cancel". The message goes into a single-quoted hyperscript
 * string, so backslashes and quotes are escaped: any text, a player's name included, stays text (BUG-032).
 */
fun HTMLTag.confirmOnSubmit(message: String) =
    hyperscript("on submit if not confirm('${message.replace("\\", "\\\\").replace("'", "\\'")}') halt the event")

/** An Open Graph `<meta>` for the link preview of a page that is shared (an invite). */
fun HEAD.openGraph(property: String, value: String) = meta {
    attributes["property"] = property
    content = value
}
