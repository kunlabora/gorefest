package gorefest.shell.web

import gorefest.contract.Obligation
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.ktor.client.request.get
import org.jsoup.Jsoup
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File

/** Phones hide the nav, so the wordmark is the way home on every page (reported as "stuck" on the collection page). */
class WayHomeTest {
    private val test = TestApp()

    @BeforeEach
    fun reset() = kotlinx.coroutines.runBlocking { test.reset() }

    @Test
    @Obligation("WEB-23")
    suspend fun `signed in or out, the wordmark leads home`() {
        test.webTest(session = test.loggedIn("Kim")) { client ->
            listOf("/", "/bgg", "/account", "/no-such-page").forEach { url ->
                client.get(url).page().select(".gf-appbar a.gf-wordmark").map { it.attr("href") to it.text() } shouldBe listOf("/" to "Boardfest")
            }
        }
        test.webTest { client ->
            client.get("/login").page().select(".gf-appbar a.gf-wordmark").map { it.attr("href") } shouldBe listOf("/")
        }
    }

    @Test
    @Obligation("WEB-23")
    fun `every parsed page is checked for a way home that doesn't depend on the nav`() {
        fun html(bar: String) = Jsoup.parse("""<html lang=en><body><header class="gf-appbar">$bar</header></body></html>""")
        shouldThrow<AssertionError> { html("""<span class="gf-wordmark">Boardfest</span>""").shouldHaveAWayHome() }
        shouldThrow<AssertionError> { html("""<nav class="gf-nav"><a href="/">Game days</a></nav>""").shouldHaveAWayHome() }
        html("""<a class="gf-wordmark" href="/">Boardfest</a><nav class="gf-nav"></nav>""").shouldHaveAWayHome()
    }

    @Test
    @Obligation("WEB-23")
    fun `no style hides the wordmark, at any width`() {
        val css = File("docs/design/css/gorefest.css").readText().replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
        val hiding = Regex("""([^{}]*)\{([^{}]*)\}""").findAll(css)
            .filter { rule -> rule.groupValues[1].contains("gf-wordmark") && !rule.groupValues[1].contains("gf-wordmark__") }
            .filter { rule -> Regex("""display:\s*none|visibility:\s*hidden""").containsMatchIn(rule.groupValues[2]) }
            .map { it.groupValues[1].trim() }.toList()
        hiding.shouldBeEmpty()
    }
}
