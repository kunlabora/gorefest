package gorefest.architecture

import com.lemonappdev.konsist.api.Konsist
import gorefest.contract.Obligation
import com.lemonappdev.konsist.api.declaration.KoFileDeclaration
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * CLAUDE.md's conventions that a machine can check (IMP Rule 19: standards are enforced by machines).
 * A rule that moves here can leave CLAUDE.md; a failure names the file and what to do instead.
 */
class ArchitectureTest {
    private val production = Konsist.scopeFromProduction()
    private val files = production.files

    private val KoFileDeclaration.pkg get() = packagee?.name.orEmpty()
    private val core = files.filter { it.pkg.startsWith("gorefest.core") }
    private val shell = files.filter { it.pkg.startsWith("gorefest.shell") }

    @Test
    fun `core imports only core, the Kotlin library, serialization and java time values`() {
        core.shouldNotBeEmpty()
        val allowed = listOf("gorefest.core.", "kotlin.", "kotlinx.serialization.", "java.time.")
        core.flatMap { file ->
            file.imports.map { it.name }
                .filter { name -> allowed.none { name.startsWith(it) } || name == "java.time.Clock" }
                .map { "${file.name}: $it" }
        }.shouldBeEmpty()
    }

    @Test
    fun `core has no clock, randomness or IO, even fully qualified`() {
        val forbidden = Regex("""\bjava\.(io|net|nio|sql)\.|\bjava\.time\.Clock\b|\bClock\b|\.now\(|\bRandom\b|Uuid\.random|\bgorefest\.shell\b|\bprintln\(""")
        core.flatMap { file -> forbidden.findAll(file.text).map { "${file.name}: ${it.value}" } }.shouldBeEmpty()
    }

    @Test
    fun `ids come from IdGenerator and time from the injected clock`() {
        val rules = mapOf(
            Regex("""Uuid\.random\(|UUID\.randomUUID\(""") to setOf("IdGenerator"),
            Regex("""\b(Instant|LocalDate|LocalDateTime|LocalTime|ZonedDateTime|OffsetDateTime)\.now\(\s*\)|System\.currentTimeMillis\(""") to emptySet(),
            Regex("""Clock\.system(UTC|DefaultZone)?\(""") to setOf("Main"),
            Regex("""\bSecureRandom\b""") to setOf("Secrets"),
        )
        rules.flatMap { (pattern, allowedIn) ->
            files.filter { it.name !in allowedIn }.flatMap { file -> pattern.findAll(file.text).map { "${file.name}: ${it.value}" } }
        }.shouldBeEmpty()
    }

    @Test
    fun `deciders are objects`() {
        production.objects().filter { it.isDecider() }.shouldNotBeEmpty()
        (production.classes().filter { it.isDecider() }.map { it.name } +
            production.interfaces().filter { it.isDecider() }.map { it.name }).shouldBeEmpty()
    }

    @Test
    fun `deciders and projections give their when over events an else branch`() {
        val folds = production.objects().filter { it.isDecider() || it.isProjection() }
        folds.shouldNotBeEmpty()
        folds.mapNotNull { fold ->
            val evolve = fold.functions().firstOrNull { it.name == "evolve" } ?: return@mapNotNull "${fold.name}: no evolve"
            val text = evolve.text
            if ("when" in text && !Regex("""\belse\s*->""").containsMatchIn(text)) fold.name else null
        }.shouldBeEmpty()
    }

    @Test
    fun `every event has a stored type name and tags`() {
        val events = production.classesAndObjects().filter { decl -> decl.pkg() == "gorefest.core" && decl.parents().any { it.name == "Event" } }
        events.shouldNotBeEmpty()
        events.filter { !it.hasAnnotationWithName("SerialName") }.map { "${it.name}: no @SerialName" }.shouldBeEmpty()
        events.filter { it.properties().none { p -> p.name == "tags" } && "tags" !in it.text }.map { "${it.name}: no tags" }.shouldBeEmpty()
    }

    @Test
    fun `shell services take what they use, not App`() {
        shell.filter { !it.pkg.startsWith("gorefest.shell.web") && it.name != "App" }
            .flatMap { file ->
                file.classes().filter { c -> c.primaryConstructor?.parameters?.any { it.type.name == "App" } == true }.map { "${file.name}: ${it.name}" }
            }.shouldBeEmpty()
    }

    @Test
    fun `views render, they don't route, read the database or run commands`() {
        val forbidden = listOf("io.ktor.server.routing", "io.ktor.server.application", "gorefest.shell.App", "gorefest.shell.db", "gorefest.shell.eventstore")
        files.filter { it.pkg.startsWith("gorefest.shell.web.") && it.name.endsWith("Views") }
            .flatMap { file -> file.imports.map { it.name }.filter { name -> forbidden.any { name.startsWith(it) } }.map { "${file.name}: $it" } }
            .shouldBeEmpty()
    }

    @Test
    fun `nothing outside App reads a projector's state`() {
        files.filter { it.name != "App" && it.name != "Projector" && Regex("""\bprojector\w*\.state\b""", RegexOption.IGNORE_CASE).containsMatchIn(it.text) }
            .map { it.name }.shouldBeEmpty()
    }

    @Test
    @Obligation("A11Y-1", "A11Y-2", "A11Y-3")
    fun `views render form controls only through the components that label them`() {
        val components = shell.filter { it.pkg == "gorefest.shell.web.components" }
        components.filter { RAW_FORM_TAG.containsMatchIn(it.text) }.shouldNotBeEmpty()
        views().flatMap { file ->
            RAW_FORM_TAG.findAll(file.code).map { "${file.name}: ${it.value.trim()}. Use field, signinField, switchRow, switchTile, gameTiles or a chip group from web.components" }
        }.shouldBeEmpty()
    }

    @Test
    @Obligation("A11Y-4", "A11Y-5")
    fun `views render buttons and images only through the components that name them`() {
        val components = shell.filter { it.pkg == "gorefest.shell.web.components" }
        components.filter { RAW_NAMED_TAG.containsMatchIn(it.text) }.shouldNotBeEmpty()
        views().flatMap { file ->
            RAW_NAMED_TAG.findAll(file.code).map { "${file.name}: ${it.value.trim()}. Use actionButton, textButton, iconButton, chipToggle or image from web.components" }
        }.shouldBeEmpty()
    }

    @Test
    fun `comments are skipped, strings that hold a double slash are not`() {
        val code = withoutComments("a(\"https://x\") { }; button { } // button(\n/* img( */ h3(\"x\")")
        RAW_NAMED_TAG.findAll(code).map { it.value.trim() }.toList() shouldBe listOf("button {")
        RAW_HEADING.findAll(code).count() shouldBe 1
    }

    @Test
    @Obligation("A11Y-4", "A11Y-5", "A11Y-6")
    fun `views leave ARIA to the components`() {
        views().flatMap { file ->
            RAW_ARIA.findAll(file.code).map { "${file.name}: ${it.value.trim()}. Pass says, controls or pressed to a component, or use decoration or a live region" }
        }.shouldBeEmpty()
    }

    @Test
    fun `SQL takes its values as parameters, never pasted into its text`() {
        val calls = shell.flatMap { file -> SQL_CALL.findAll(file.code).map { file to it } }
        calls.shouldNotBeEmpty()
        calls.flatMap { (file, call) ->
            val sql = call.groups["sql"]?.value
            when {
                call.value.startsWith("createStatement") -> listOf("${file.name}: createStatement. Use prepareStatement with ? parameters")
                sql == null -> listOf("${file.name}: ${call.value.trim()}…. Pass the SQL as a literal, with ? for the values")
                else -> INTERPOLATION.findAll(sql).map { it.value }.filterNot { it in (SQL_FRAGMENTS[file.name] ?: emptySet()) }
                    .map { "${file.name}: $it in SQL. Bind it with ? instead; only fixed fragments (SQL_FRAGMENTS) may be pasted in" }.toList()
            }
        }.shouldBeEmpty()
    }

    @Test
    fun `the SQL rule sees pasted values in plain and raw strings, and calls without a literal`() {
        val code = "c.prepareStatement(\"select 1 where a = \$x\")\nc.prepareStatement(\n  \"\"\"\n  select \${y.z} \"\"\"\n)\nc.prepareStatement(sql)\nc.prepareStatement(\"select ?\")"
        val calls = SQL_CALL.findAll(code).toList()
        calls.map { call -> call.groups["sql"]?.value?.let { sql -> INTERPOLATION.findAll(sql).map { it.value }.toList() } } shouldBe
            listOf(listOf("\$x"), listOf("\${y.z}"), null, emptyList())
    }

    @Test
    fun `only components write raw HTML`() {
        shell.filter { it.pkg != "gorefest.shell.web.components" && it.name !in RAW_HTML_ALLOWED }.flatMap { file ->
            RAW_HTML.findAll(file.code).map { "${file.name}: ${it.value.trim()}. Build it with kotlinx.html, which escapes, or add a component that writes fixed markup" }
        }.shouldBeEmpty()
    }

    @Test
    @Obligation("WEB-21", "WEB-24")
    fun `hyperscript and htmx run without eval, which the Content-Security-Policy forbids`() {
        shell.flatMap { file ->
            EVAL_SCRIPT.findAll(file.code).map { "${file.name}: ${it.value.trim()}. Call a named function from /static/js instead" }
        }.shouldBeEmpty()
    }

    @Test
    @Obligation("WEB-24")
    fun `the eval rule sees a js block however the script is held`() {
        listOf(
            "hyperscript(\"on click js alert(1) end\")",
            "private const val X = \"on click js alert(1) end\"",
            "private const val X = \"\"\"on input\n  js(d) return d end\n  put it into #pv-date\"\"\"",
            "private const val X = \"\"\"def update()\n  js(me)\n    me.reset();\n  end\nend\"\"\"",
            "hx(\"on:click\", \"alert(1)\")",
            "hx(\"vals\", \"javascript:{a: 1}\")",
            "hx(\"trigger\", \"keyup[key=='Enter']\")",
        ).forEach { code -> withClue(code) { EVAL_SCRIPT.containsMatchIn(code) shouldBe true } }
        listOf(
            "script(src = \"/static/js/forms.js\") {}",
            "hyperscript(\"on input call gorefestPreviewDate(d) put it into #pv-date\")",
            "hx(\"trigger\", \"keyup changed delay:300ms\")",
        ).forEach { code -> withClue(code) { EVAL_SCRIPT.containsMatchIn(code) shouldBe false } }
    }

    /** The file's text without comments, so a KDoc that mentions `button(` isn't a call. */
    private val KoFileDeclaration.code get() = withoutComments(text)

    @Test
    @Obligation("A11Y-7", "A11Y-8")
    fun `views render headings only through the components that take a level`() {
        views().flatMap { file ->
            RAW_HEADING.findAll(file.code).map { "${file.name}: ${it.value.trim()}. Use pageHeading, sectionHeading or heading(Level.Hn, …) from web.components" }
        }.shouldBeEmpty()
    }

    private fun views() = shell.filter { it.pkg.startsWith("gorefest.shell.web") && it.pkg != "gorefest.shell.web.components" }

    private fun com.lemonappdev.konsist.api.provider.KoParentProvider.isDecider() = parents().any { it.name.substringBefore("<").substringAfterLast(".") == "Decider" }
    private fun com.lemonappdev.konsist.api.provider.KoParentProvider.isProjection() = parents().any { it.name.substringBefore("<").substringAfterLast(".") == "Projection" }
    private fun com.lemonappdev.konsist.api.provider.KoContainingFileProvider.pkg() = containingFile.packagee?.name.orEmpty()

    private companion object {
        /**
         * kotlinx.html's own form tags and typed input builders, called directly (with or without a receiver, with or without
         * arguments) rather than through a component. `fieldInput`, `codeInput` and `hiddenInput` don't match.
         */
        val RAW_FORM_TAG = Regex(
            """(?<!\w)(input|select|textarea|textArea|label|fieldSet|""" +
                """(text|checkBox|radio|email|date|dateTime|dateTimeLocal|time|month|week|search|number|range|password|tel|url|color|file|submit|reset|button|image)Input)""" +
                """\s*[({]""",
        )

        /** kotlinx.html's button and image tags, which leave the name or alt to whoever remembers it. */
        val RAW_NAMED_TAG = Regex("""(?<!\w)(button|img)\s*[({]""")

        /** kotlinx.html's h1 to h6, which leave the level to whoever writes the view. */
        val RAW_HEADING = Regex("""(?<![\w.])h[1-6]\s*[({]""")

        /** Strings first, so a `//` inside `"https://…"` isn't taken for a comment; only the comments are dropped. */
        val COMMENT_OR_STRING = Regex("(?s)\"\"\".*?\"\"\"|\"(?:\\\\.|[^\"\\\\\n])*\"|/\\*.*?\\*/|//[^\n]*")

        fun withoutComments(code: String) = COMMENT_OR_STRING.replace(code) { if (it.value.startsWith("/")) "" else it.value }

        /** A JDBC call that takes SQL text: the first argument when it is a string literal (`sql`), or the start of anything else. */
        val SQL_CALL = Regex("(?s)(?:prepareStatement|prepareCall)\\(\\s*(?:(?<sql>\"\"\".*?\"\"\"|\"(?:\\\\.|[^\"\\\\\n])*\")|[^\"\\s])|createStatement\\(")

        /** A Kotlin string template: `$name` or `${…}`. */
        val INTERPOLATION = Regex("""\$(\{[^}]*}|\w+)""")

        /** The only values pasted into SQL text, per file: fixed table names, placeholder shapes and constants, never input. */
        val SQL_FRAGMENTS = mapOf(
            "Catalog" to setOf("\$table"), // from a fixed list of the player's tables
            "EventStore" to setOf("\$where", "\$APPEND_LOCK"), // "(type = any(?) and tags @> ?)" per item, and a constant
            "Repositories" to setOf("\$where"), // "id = ?" or "token_hash = ?", from the login attempts' own finders
        )

        /** kotlinx.html's escape hatch: whatever goes in is written as is. */
        val RAW_HTML = Regex("""\bunsafe\s*\{""")

        /** Re-inserts a fragment that kotlinx.html has already rendered, and so escaped. */
        val RAW_HTML_ALLOWED = setOf("Responses")

        /**
         * Script the browser can only run through eval: a hyperscript `js` block, htmx's `hx-on`, a `js:` value. The `js`
         * block is matched wherever it is written, not only inline in `hyperscript("…")`: a script kept in a named
         * constant (`PREVIEW_SYNC`, `LOG_SUMMARY_SCRIPT`) slipped past that (WEB-24). Kotlin has no `js(` call, no line
         * that starts with `js ` and no ` js … end`, so each is hyperscript.
         */
        val EVAL_SCRIPT = Regex("""(?m)\bjs\(|^\s*js\s|\sjs\s[^"\n]*\bend\b|hyperscript\("[^"]*\bjs\b[^"]*"|hx\("on|"hx-on|"js:|"javascript:|hx\("trigger",\s*"[^"]*\[""")

        /** ARIA written by hand: `aria-*` and `role` attributes. */
        val RAW_ARIA = Regex("""attributes\["(aria-[a-z]+|role)"]|\brole\s*=""")
    }
}
