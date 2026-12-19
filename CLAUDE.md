# Boardgame game-day matcher

Helps a group of boardgamers pick the games they'll enjoy most at a game day, using per-player taste profiles built from pairwise comparisons.

## Vocabulary (use these terms in code)

- **Game day**: an event hosted by one player. Has a free-text title (e.g. "Gorefest #7").
- **Date poll**: a host asks a group which of a few dates suits them, before there is a game day. People answer yes/no per date; the host picks, and the game day is created from the pick. A poll can also ask about games (U11): the host proposes games (ticked on the poll form from their own collection, likely favourites first, or found by BGG search), people say yes (a wish, `MAX_WISHES`) or no per game and offer to bring them, and the pick makes a game night instead.
- **Game night**: the small evening a date poll with games makes (U11), next to the game day, not one. Made whole at the pick: who can come, the **plan** (each game with the first one coming who offered to bring it, and who said yes) and the games nobody coming can bring. Only "pick a game for my table" so far; no checkpoints, play log, closing or recap.
- **Collection**: games a player owns: synced from BGG, plus games not on BGG they added, on the collection page or a bring page (U30, SH-50), which sit in `collections` with their ids below zero and which a sync or unlinking leaves alone. The collection page opens without a BGG link too.
- **Game not on BGG** (*unlisted game*, U28): a game a player added from the bring page's search because BGG doesn't have it (a friend's own design): name, player range, minutes. One for everyone (same name ignoring case and spacing is the same game), found by search like any game. A plain `Game` with an id below zero (`Game.onBgg`, `core.game.UnlistedGame`) in the `games` table (`UnlistedGames` in `shell.bgg`, sequence `unlisted_game_ids`); BGG data never overwrites it and its name has no BGG link. Only whoever added it edits it (U29, `/games/{id}/edit`, linked from the bring page's shelf list; `games.added_by`, set to null when their account goes, after which nobody can). No events: the shelf, wishes, comparisons and matching use its id like any other.
- **Shelf**: games brought to a specific game day.
- **Bring request**: one player on a game day asking another to bring one game from their collection (U20). *Open* until the owner brings it (*answered*), says "not this time" (*declined*), or the asker takes it back (*withdrawn*). At most 3 standing per asker and 5 per owner per game day; withdrawn ones don't count.
- **Candidates**: shelf games that fit a table (player count, time budget).
- **Suggestions**: top-ranked candidates shown to a table (top 3, each with a one-line reason).
- **Comparison**: a pairwise answer, with basis `VIBE` (unplayed, "which would you rather try?"), `PLAYED` ("which did you enjoy more?") or `WATCHED` (after watching a table play it, U9; trains the enjoyment model like `PLAYED` but doesn't make the game played).
- **Checkpoint**: morning / lunch / evening moments when people open the app.
- **Play log**: what was played, by whom, how long. Open from the game day's date, also after it ended (a forgotten play); not on a cancelled one. A play logged by mistake is removed (`PlayRemoved`, by whoever logged it or played in it) and logged again (U23) The form asks who played first and counts people without an account (U31, `PlayLogged.guests`, a number, never a name; `tableSize`); it warns, but still logs, below the game's minimum and for a table of one.
- **Explainer**: a player who said they can explain (teach) a game (U22, `CanExplainChanged`). A lasting fact about the player, not a game day; marking a game also makes it played for them.

## Stack

- Kotlin 2.4 (JDK 25), Ktor, kotlinx.html, htmx 2, hyperscript (served as webjars). Server-rendered; no SPA.
- Postgres, plain JDBC + HikariCP, Flyway migrations, kotlinx.serialization for event JSON.
- Tests: JUnit 6 (suspend test functions work), Kotest assertions, Testcontainers for Postgres.
- No SSE / WebSockets in the MVP (usage is checkpoint-based; refresh is enough).
- Deploy: fat jar + systemd on a single cheap VPS, Caddy in front for TLS, nightly `pg_dump` to object storage. CrowdSec (with the nftables bouncer) bans attackers from sshd's and Caddy's logs; GoAccess shows traffic from Caddy's access log, on demand over SSH (`gorefest-traffic`, or `deploy/traffic-report.sh` from your machine), plus a nightly history with masked IPs kept about a year (`gorefest-traffic-history.timer`). Caddy's logs go through a scrubbing filter (`deploy/Caddyfile`), like `loggable()`. GitHub Action: build → scp → restart. Hosted on Scaleway (`deploy/scaleway.md`, `deploy/provision.sh`); general setup, deploy and restore steps in `deploy/README.md`.
- Offline support: out of scope for now.

## Architecture

- **Event sourcing with Dynamic Consistency Boundary (DCB)**: no aggregates, one global event log.
  - Table: `events(seq bigserial, type text, tags text[], data jsonb, at timestamptz)`, GIN index on `tags`.
  - Append: in one transaction, take `pg_advisory_xact_lock`, verify no events matching the decision's query (types + tags) exist after the read position, then insert.
- **Hand-rolled deciders**: sealed interfaces for commands/events; pure `decide(cmd, state)` and `evolve(state, event)`. Each decider declares its DCB query. Test with given/when/then.
- **Projections**: in-memory, rebuilt on startup by replaying the log.
  - Each projection's state is a read-model class in `core` that owns its queries and their defaults (`GameDayShelves.of(gameDay)`, `PlayerTastes.of(player)`, `GameDayPlays.on(gameDay)`, `LinkedBggAccounts.isLinked(player)`). Callers never see a raw `Map` or repeat `?: default`. `App` exposes them as `shelves`, `tastes`, `plays`, `bggAccounts` (and `gameDaysById`); nothing outside `App` touches `Projector.state`. A new query goes on the read-model class.
- **Not events** (plain tables): BGG metadata cache (`fetched_at`), players (email, name), login attempts, sessions.
- **Erasure is anonymisation, not a rewrite.** The log is never edited. Events carry only player ids, and the email and name live in `players`, so `AccountEraser` (`shell.auth`) deletes that row (sessions, collection and sync rows cascade), the login attempts for the email, and appends `PlayerErased`. The ids left in the log point at nobody. `PlayerErased` ends the player's BGG link and, on game days still to be played, takes the player off the table, their games and wishes off the shelf, and their bring requests (asked or asked of them) away; closed game days keep their history. It also drops all their "can explain" marks (U22), closed game days included: they belong to the person, not a day. Anyone without a name shows as `SOMEONE` ("Someone"). Known residue: older `BggAccountLinked` events hold the username, free-text game day places stay, and so do the names of games not on BGG a player added (U28, `games`; the adder link is cleared) (`docs/gdpr.md`). New events keep identifying data (names, emails, usernames, addresses) out: that belongs in the plain tables. Inactive accounts (`INACTIVE_ACCOUNT_MONTHS`, default 24; `players.last_login_at`) are warned and then erased by `InactiveAccounts`. Every erasure posts its id to the admin channel, and `REAPPLY_ERASURES` re-runs them after a backup restore (`deploy/README.md`). `email_changes` holds a typed new address until it is purged (`Login.purge`).

### Events (initial)

`PlayerRegistered`, `PlayerErased`, `LoggedIn`, `BggAccountUnlinked`, `BggAccountLinkedHashed` (the log holds a keyed hash of the BGG username, never the name; the old `BggAccountLinked` is no longer written but still replays), `GameDayCreated`, `GameDayDetailsChanged`, `InviteLinkRotated`, `PlayerJoined`, `GameBrought`, `GameUnbrought`, `PlayWishChanged`, `ComparisonRecorded(player, a, b, result, basis, at)`, `GamePlayStatusDeclared`, `CanExplainChanged(player, game, canExplain)`, `PlayLogged(gameday, game, players, minutes, guests)`, `PlayRemoved` (names the play by game day, game, who logged it and when), `GameDayCancelled`, `GameDayEnded`, for bring requests `BringRequested`, `BringRequestWithdrawn`, `BringRequestDeclined` (answered is implied by the owner's `GameBrought`) and `BringRequestsAllowedChanged(player, allowed)` (the opt-out), for date polls `DatePollCreated`, `DatePollJoined`, `DatePollAnswered`, `DatePollClosed`, and for games on a poll and game nights `DatePollGameProposed`, `DatePollGameWithdrawn`, `DatePollGameAnswered`, `DatePollBringAnswered`, `DatePollPickedForGameNight`, `GameNightCreated`. `core/Event.kt` is the authoritative list.

Tag convention: `player:{id}`, `gameday:{id}`, `game:{bggId}`, `datepoll:{id}`, `gamenight:{id}`.

## Code layout and conventions

- **Functional core, imperative shell.**
  - `gorefest.core`: pure code only (events, deciders, projections, and later the taste model and matching). No IO, no clock, no random. Everything a decision needs (ids, today, acting player) is in the command.
  - `gorefest.shell`: DB, event store, command handler, projectors, web. Builds commands and calls the core. The root holds only the wiring (`App`, `AppConfig`, `IdGenerator`); `shell.eventstore` has `EventStore`, `CommandHandler` and `Projector`; `shell.gameday` has `InviteLinks`, `GameDayCloser` and the recap (`Recap`, `RecapMailer`); `shell.auth`, `shell.bgg` and `shell.db` hold the rest.
  - External systems stay in the shell: BGG's XML, HTTP and caching live in `shell.bgg` and translate into core types (`core.game.Game`). Core types don't carry display text; that belongs in `shell.web` views (e.g. `Game.facts`).
  - Core says *what happened*, `shell.web` says it in words. Deciders reject with a typed `Rejection` (`core/Rejection.kt`; share a case when the meaning is the same), the matcher answers with `SuggestionReason` and `Suggestions.NothingFits` cases, the wizard with `FavouriteReason`. The sentences live in `shell.web` (`Rejection.message()`, `SuggestionReason.text()`, …). Tests assert on the types; a web test pins the wording.
- **Shell services take what they use, not `App`.** List each dependency in the constructor (`GameDayCloser(commands, gameDays, recaps, clock, scope)`); `App` wires them once. Pass a lambda (`gameDays = { gameDaysById }`) where the service needs the latest read-model snapshot. Display text (mail bodies, fallback names) is built in pure shell values like `Recap`, away from the IO.
- **Context parameters for cross-cutting concerns.** `context(tx: Tx)` for anything that must run inside `Database.transaction`, `context(me: CurrentPlayer)` for handlers that need the logged-in player, `context(ids: IdGenerator, clock: Clock)` for routes that mint ids or need "now". Prefer them over passing these explicitly. Never call `Uuid.random()` or `now()` directly; tests use `IdGenerator.sequential()` and `TestClock`. Secrets (login tokens, codes, session tokens) are the exception: they come from `SecureRandom` in `Secrets`, and tests read them from the mailbox or cookie.
- **Events** live in `core/Event.kt` as one sealed interface. `@SerialName` is the stored type: never rename it; add a new event instead. Each event declares its `tags`.
- **Event evolution.** Events are stored as JSON and decoded into the current classes on every replay (`EventStore` uses `ignoreUnknownKeys = true`), so stored events are immutable and the class must keep decoding old rows.
  - Safe: add a field **with a default**; remove a field (the old key is ignored).
  - Never: add a field without a default, rename a field, change a field's type or meaning, or rename an event's `@SerialName`. These break startup replay, or silently decode wrong data.
  - Instead of a breaking change, add a new event type, stop emitting the old one, and keep the old class forever with `evolve` still handling it.
  - If a rename is unavoidable, add an upcaster in `shell.eventstore` that transforms the old JSON to the current shape before decoding (version in the JSON as `v`, default 1, so existing rows need no migration). Deciders and projections only ever see the latest shape. Don't rewrite the log with a migration, except for erasure.
  - Rolling back to an older jar after a newer one wrote a new event type fails replay. Deploy forward, or restore.
- **Deciders** are `object`s implementing `Decider`. Keep the query as narrow as the invariant allows, because anything outside it can't conflict (see `JoinGameDayDecider`).
- Deciders and projections end their `when` with `else -> state`, so adding an event doesn't touch unrelated code.
- **Web packages by feature**, named after the vocabulary: `web.auth`, `web.newcomer` (admin sees new accounts and rejects strangers), `web.bgg` (linking, collection), `web.gameday` (hub, create/edit, readiness), `web.invite`, `web.privacy` (the public notice at `/privacy`, linked from every footer; light version, the household exemption applies), `web.datepoll` (find a date, and games on a poll), `web.gamenight` (the game night a poll with games makes), `web.shelf` (bringing games), `web.request` (asking someone to bring a game; the owner's section on the bring page), `web.taste` (wizard, favourites), `web.suggestions`, `web.checkpoint`, `web.releasenotes` (What's new at `/release-notes`, public, linked from the footer's version; read from `src/main/resources/release-notes.md`, where every release adds its section, or `check` fails on WEB-19), `web.dev`. Shared plumbing (`Server`, `Responses`, `CurrentPlayer`, `memberGameDay`) sits in `web` itself, components in `web.components`. Tests mirror this.
- **Web layer, three levels.**
  - `XRoutes.kt`: HTTP only. Parse the request, run the decider, gather data into a small view model, and pick the view to respond with.
  - `XViews.kt`: the pages and fragments for that feature, as `HTML.xPage(view)` and `TagConsumer<*>.fragment(...)` functions, built from components.
  - `web/components/`: shared design-system components (`page`, `notice`, `field`, `primaryButton`, `playerChips`, `segmented`, `copyBox`, `nextStep`, `rankedGame`, `duel`…). Reach for these before writing `gf-*` markup by hand. Components that can be a fragment's root have a `TagConsumer<*>` overload too.
- **Accessible by construction** (milestone 3, Contract area `A11Y`): the components carry labels, names and structure, and `ArchitectureTest` keeps views from going around them. Form controls only come from `field` or `signinField` (with `fieldInput`/`codeInput`, which need the field's `FieldControl` in context, so the label, hint, error and `aria-invalid` are tied for you), `switchRow`/`switchTile`, `gameTiles` (whose `gameTileChoice` needs the group in context), the chip groups, `segmented` and `labelledGroup` + `listedInput`; views never call `input`, `label`, `fieldSet`, `select` or `textarea`. Buttons come from `actionButton` (`says` when the label alone doesn't say what it acts on), `textButton`, `iconButton` and `chipToggle` (`pressed`), images from `image(src, Alt.Text(…) / Alt.Decorative)`, hidden decoration from `decoration`, announced regions from `busyNotice`, `liveLine` and `liveSection`; views never call `button` or `img` or write `aria-*` or `role`. Names can't be blank (`AccessibleName`), and the web tests' `page()` and `fragment()` check that every control on what they parse has one, ids are unique, labels and descriptions point at ids that exist, and choices sharing a name sit in a named group. Headings come from `pageHeading`, `sectionHeading` and `heading(Level.Hn, …)`; a component that renders one (`emptyState`, `gameRow`, `rankedGame`) takes its `level` from the page, and `page()` checks one `h1` and no skipped levels (headings in `decoration` don't count). Every fragment says what changed: `announce("…")` (read out by the page's status line, `#gf-announce`, from the response's root in `htmx-config.js`), an alert, or `refreshesQuietly()` for a background reload; `fragment()` checks it. A control that a swap redraws keeps an `id`, so htmx puts focus back on it. `ColourAndMotionTest` reads `tokens.css` and `gorefest.css`: text 4.5:1 on whatever background its selector sits on (icons 3:1), control borders and the focus ring 3:1, both themes, every moving rule repeated in the `prefers-reduced-motion` block, no outline turned off, targets 24px or more. A new colour pair, animation or control size meets it; fix the token, not the test.
- **Script safety** (WEB-21, WEB-22): every response sends a Content-Security-Policy (`CONTENT_SECURITY_POLICY` in `Server.kt`): scripts only from our own files, no inline script, no eval, no framing. So no `<script>` without `src`, no `on…` attributes, no hyperscript `js` blocks, no `hx-on` (htmx's `allowEval` is off). Logic a hyperscript needs goes in a named function in `static/js` (`forms.js`, `theme.js`) and is `call`ed. Inline `style` attributes are allowed. kotlinx.html escapes everything; `unsafe { }` only in `web.components` for fixed markup.
- **SQL** takes values as `?` parameters, never pasted into the text. The few fixed fragments that are (a table name, the event store's clause shape) are listed in `ArchitectureTest.SQL_FRAGMENTS`.
- **htmx:** handlers answer htmx requests with a fragment (one top-level element) and plain requests with a full page or redirect.
- **Web tests** use `TestApp` (`WebTest.kt`): `webTest(session = test.loggedIn("Tim")) { client -> … }`. They parse responses with Jsoup (`page()`, `fragment()` in `HtmlAssertions.kt`) and assert with CSS selectors, not substrings. `page()` also checks every `hx-target="#id"` resolves; `shouldReplace` checks an `outerHTML` fragment's root id. HTTP behaviour (status, `HX-Redirect`) is asserted directly.
- **Theme:** every app bar ends with a sun/moon toggle (`themeToggle`). The choice lives in the `gf_theme` cookie, and `static/js/theme.js`, loaded first in `<head>`, applies it before paint. Before anyone picks, `tokens.css` follows the device. It all happens in the browser; the server doesn't read the cookie.
- **Layout:** every page uses `page(site = SiteBar(me, Nav.X))` (or `wide = true` with the wordmark bar for signed-out pages), built from `wrap`, `band(sunk)`, `split` and `crumb` (`web/components/Page.kt`). No 480px phone column; the dock is phone-only. Shared building blocks: `gf-card`, `gf-tilted`, `stepper`/`step` (`web/components/Steps.kt`), `gf-signin`. Screen CSS lives in per-screen blocks in `gorefest.css` and holds only what is truly that screen's own; a second use moves it into the shared block. The reference is `docs/design/Gorefest App Redesign.html`; the plan and status are in `docs/redesign-backlog.md`.
- **Design:** `docs/design/` holds the design system (tokens, `gorefest.css` components, brand book, microcopy) and HTML mockups of every screen. Fonts are self-hosted (`docs/design/fonts`, served from `/static/fonts` with a one-year immutable cache): no page may call a third party for fonts, and a font file is never replaced under the same name. Build pages from those class names and follow the brand book's voice.
- **Requests and export.** `/account` (the app bar avatar links to it) lets a person ask the admin to delete their account or send their data (`AccountRequests`, table `account_requests`, one open request per person and kind). The notice to the admin goes through `AdminNotifier` and holds a name and a link, never an email address. The admin works `/admin/requests`: erase (`AccountEraser`, then a mail to the person) or download the file (`PersonalData`, built from the events tagged with the player; other people must never appear in it: no names, no ids) and mark it sent. A new event that carries a player's own data needs a case in `PersonalData.describe`; one naming another player must not echo them.
- **Logs:** nothing that is a bearer token, a login code, an address or a BGG username goes to a log; name a player by id. Mail provider errors log the status only (bodies echo the recipient). Request lines come from `CallLogging` with `loggable()` (`web/LogSafety.kt`): no query, `/i/{token}`, `/p/{token}`. Anything new that logs a URL uses it; `LogSafetyTest` captures the log. journald keeps 14 days (`provision.sh`).
- **The Contract** (`docs/contract/`, Impatient Programming): what the app promises, as numbered obligations (`GD-14`) per area, each proven by a test tagged `@Obligation("GD-14")`. `ContractCoverageTest` fails on an unproven obligation or an unknown id and writes `build/reports/contract/coverage.md`. A story writes its criteria as obligations first; a production bug adds the missing obligation, then a failing test, then the fix. Ids are forever (strike a dropped one through). Promises nobody tests yet are listed under "Known gaps" in `docs/contract/README.md`.
- **Guardrails** (`./gradlew check`, also in CI): the test suite, `ArchitectureTest` (Konsist: the core's imports and purity, ids and time only via `IdGenerator` and the clock, deciders are objects, folds have an `else` branch, events have `@SerialName` and tags, shell services don't take `App`, views don't route or touch the database, only `App` reads projector state, SQL is parameterised, raw HTML stays in components, no script needs eval) and detekt (`config/detekt/`; old findings sit in `baseline.xml`, new code meets the rules; don't add to the baseline to get green). A convention a machine can check goes into `ArchitectureTest`, not only into this file. A test JUnit can't run (a `@Test` that returns a value, like `= runBlocking { … }` ending in an expression) fails the run (`src/test/resources/junit-platform.properties`); write `runBlocking<Unit> { … }`.
- **Mutation testing**, on demand: `./gradlew mutationTest` runs pitest on `gorefest.core` (about 1.5 min; report in `build/reports/pitest/`), then `./gradlew -q killMatrix` lists the core tests that kill no mutant on their own (`--survivors` lists what no test notices). Use it when touching a decider or the matcher: a surviving mutant is a missing obligation or a weak test.
- **Agent hooks** (`Guard` and `CheckReminder` in `src/tools`, run as Gradle tasks and registered in `.claude/settings.json`) warn and ask, never block. `Guard` asks before a push (pushing main deploys), changing an existing Flyway migration, removing or renaming a stored `@SerialName`, dropping or renumbering a Contract id, or growing the detekt baseline. `CheckReminder` nudges once at the end of a turn when Kotlin or Contract files changed after the last test run. A mistake an agent makes twice gets a check here or in `ArchitectureTest`.
- **Agents and skills for the IMP loop** (`.claude/`): `story` builds a story, `bug` fixes one (obligation first, then a failing test, then the fix, as `fix:` if it's live), `spike` tries options in throwaway worktrees, `regen-check` rebuilds a unit from the Contract alone to find gaps. Agents: `adversarial-review` (give it a commit range and nothing else), `exhale` (breathe out after a change, behaviour unchanged), `privacy-check`.
- **Commits** start with `fix:` only for a defect in live production, `refine:` for everything else (IMP Rule 9), then the plain, user-facing sentence as before. Releases keep `Version X.Y.Z`.
- **Backlog:** `docs/backlog.md` is the index; stories sit in `docs/milestone-N.md`. Update story status, its Arrived/Started/Done dates (flow metrics, `./gradlew -q flow`) and tick criteria as work lands.
- **After a story is done**, run the `privacy-check` agent (`.claude/agents/privacy-check.md`): it checks whether the GDPR and privacy notes (`docs/gdpr.md`, `docs/processing-register.md`, the `/privacy` notice) still say what the code does, and updates them.

### Dev commands

- `podman compose up -d`: local Postgres on 5432
- `./gradlew test`: all tests (needs a container runtime for Testcontainers)
- `./gradlew check`: tests, contract coverage, architecture rules and detekt (what CI runs)
- `./gradlew mutationTest && ./gradlew -q killMatrix`: mutation testing on the core and the kill matrix
- `./gradlew -q flow`, `./gradlew -q killMatrix` (`--args="…"` passes options): the developer tools in `src/tools`; `./gradlew tasks --group tools` lists them
- `./gradlew buildSite`: the onboarding site (`site/`) into `build/site`, as GitHub Pages gets it (`.github/workflows/pages.yml`)
- `./gradlew buildFatJar && java --sun-misc-unsafe-memory-access=allow -jar build/libs/gorefest.jar`: run on http://localhost:8080

## BGG integration

- Since 2025 the XML API2 needs a registered application: every request sends `Authorization: Bearer <BGG_TOKEN>`, and unauthenticated calls get 401. boardgamegeek.com blocks scripted access to its docs, so read them in a browser.
- Attribution: every page (`page()`) carries the "Powered by BGG" logo, linked to BGG, in its footer (`bggCredit`), and game names link to their BGG page (`bggNameLink`). BGG confirmed the logo is the only attribution they need; keep it.
- The site is private by design: `robots.txt` disallows all, every response sends `X-Robots-Tag: noindex`, and `page()` adds a robots meta tag. Keep it that way, so nobody finds the app by accident and loads BGG through us.
- Without `BGG_TOKEN` the app uses `FakeBggApi` with `DevCatalog` (dev mode and tests). All real calls go through `BggGateway`.
- BGG has no API for the top-ranked list; wizard anchors come from game ranks in the metadata cache.
- One in-process coroutine worker, token bucket (~1 req / 5 s), priority queue: live searches and fresh account links jump ahead of routine refreshes.
- Search the local metadata cache first; fall back to the BGG search endpoint.
- Fetch metadata once per game globally, not per user.
- Refresh BGG top-ranked list monthly (not the "hot" list) for wizard anchors.
- Linking is trust-based (U21): BGG has no OAuth, so a player types a username, we check BGG knows it (`user` endpoint) and link at once. Nobody proves the account is theirs, and several players may link the same one (a shared household collection); each gets their own copy. Collections are public on BGG and the group is invite-only. Until 2026-11-17 a `GORE-` code in the BGG profile proved it; a new player gave up there.
- The linked username is stored in `collection_syncs` (erased with the account); the log keeps only `BggUsernameKey.of(username)`, so the decider can tell a player links the same account again.

## Auth

- Email magic link **plus** a 6-digit code in the same email (in-app browsers of WhatsApp/Signal break cookie-based magic links).
- Tokens: random, stored hashed, single-use, 60 min expiry (`LoginAttempt.TTL`; slow mail delivery made 15 too short). Long-lived session cookie afterwards.
- The code is in the mail subject too. The link opens a confirm page and logs in on POST, because mail scanners pre-fetch GET links.
- Email and display name live in the plain `players` table; events only carry player ids, so a player can be erased.
- `GOREFEST_ENV=dev` (the default for now) sends mail to an in-memory dev mailbox at `/dev/mailbox`. Production needs `SECRET_KEY` and a mail provider (S1).
- **New accounts (rejection, not approval)**: a new account is in at once. The first time someone names themselves the admin (`ADMIN_EMAIL`, required outside dev) hears it (name and a link to `/admin/newcomers`, no email address; not for the admin's own sign-up): in a Discord channel if `NOTIFY_DISCORD_WEBHOOK` is set (`AdminNotifier`, `DiscordWebhook`; the post can't ping anyone), else, or if Discord fails, by mail. `/admin/newcomers` lists the latest sign-ups (`Newcomers`, `shell.account`); rejecting one erases it through `AccountEraser` and mails the person that the group is by invitation only. Until 2026-11-12 accounts waited for approval (`players.approved_at`, dropped by V9; `/admin/approvals` now redirects). The point is keeping the circle a closed, personal one (the GDPR household-exemption argument, `docs/gdpr.md`).
- Transactional mail: Scaleway TEM (production), Postmark or Resend, picked by `MAIL_PROVIDER`.

## Taste model

- Per player, two layers learned from comparisons:
  1. Per-game scores (Bradley–Terry / Elo).
  2. Feature weights over BGG features (mechanics, categories, weight, playtime, interaction, best-player-count poll) to generalize to unseen games.
- Separate **appeal** (VIBE) from **enjoyment** (PLAYED); separate feature weights.
- Calibrate per player: how well their vibes predict their post-play enjoyment.
- Time decay: half-life 6–12 months; occasionally re-ask old pairs.
- Model is a pure projection of `ComparisonRecorded` events, so algorithm versions can be compared by replay (`Evaluation`). `App.tasteModel` picks the version: `FeatureModel` (v1) since it beat `BradleyTerry` (v0).

## Wizard

- Pairwise choices with answers: A, B, haven't played, both meh, both great.
- Pick pairs with maximum model uncertainty; stop when predictions stabilize.
- Source games in order: shelf → host's collection → participant's collection → BGG top-ranked. Mix ~20% popular anchors even when the shelf is long.
- First-time: 10–15 pairs, then a payoff screen: "Your likely favourites today: X, Y, Z".
- Returning: short top-up round on uncertain shelf games.

## Matching (ad hoc suggestions)

`suggest(players, shelf, timeBudget?) → top 3 with reasons`

- Hard filter: player count within BGG best/recommended; fits time budget. People without an account at the table (U31, `guests`, picked on the table page) count for player count and length, not taste.
- Score: mean predicted enjoyment − λ·spread (or least misery), blending appeal and enjoyment for unplayed games.
- Bring requests (U20): a request is not a wish and doesn't heart anything; the matcher ignores it. The shell checks that the owner has the game in their collection before building `RequestBring` (the log doesn't know collections). Players can opt out on the collection page ("Let people see my collection to ask for games", on by default, `BringRequestsAllowedChanged`): they vanish from the ask screen and asking them is rejected (`OwnerNotAcceptingRequests`). Members' collections are visible to people on the same game day on the ask screen only; a date poll's host proposes from their own collection or BGG search, never from friends' collections. No mail or push (U19 is recorded only). Read model: `App.bringRequests` (`GameDayBringRequests.openFor/by/count/accepts`).
- Bonuses: novelty (nobody has played), and a wish bonus per player at the table who really wants to play it (`PlayWishChanged`, up to 3 people).
- Teaching (U22): a game someone at the table can explain, with someone at the table new to it, gets `explainerBonus` and the pick names them (`Suggestion.explainers`, a second line under the reason). No push-down for games nobody can explain (tried and dropped: marking makes a game played, so it hit every new game). Explainers are visible to the game day's members, on its shelf and in suggestions; the full list only on your own collection page (`App.explainers`, `GameExplainers`).
- Wishes: any joined player can heart up to `MAX_WISHES` (3) games on the shelf per game day, whoever brought them (`SetPlayWishDecider`, set on the bring page). The reason says who wants it (`SuggestionReason.WantedBy`; `EagerOwner` when the one wisher is an owner). A game leaving the shelf drops its wishes.
- Declared unplayed: a game a player marked "Haven't played" and never compared is neutral for them (no guess from its features); it can only win on novelty and the reason is `SuggestionReason.NewToSome`. The wizard's only "don't know" answers are "Haven't played either / this" (U2, U5).
- Duration: BGG playtime adjusted by player count, plus learned group speed from `PlayLogged`. A wild min-max range (max over 8x the min and over 240 min: campaign games; typical time = BGG playingtime if inside the range, else the geometric mean) counts as BGG's typical `playingtime` (`Game.hasWildPlaytimeRange`, `Game.typicalMinutes`), also in the facts line and the time-budget filter. Playing a game also marks it played for those players and ends its novelty bonus (removing the play gives back what was true before: `TasteHistory.words`); it doesn't otherwise exclude it (see `docs/requests/u8-...`).
- A round's progress counts only answers that record a comparison; "haven't played" answers retire the pair without advancing it, so a finished round always leaves enough comparisons to count as a known taste (`KNOWN_AFTER`).

## User journeys

**Host**: sign up → link BGG → wizard on own collection → create game day → share invite link (Open Graph preview: title, date, going, shelf size; the place stays hidden until they join) → tick games bringing → readiness view (who joined, thin profiles with one-tap nudge, shelf size, gaps like "nothing plays well at 6") → on the day same as participants. Only the host edits the game day.

**Participant**: tap invite → landing page (host, date, shelf; no place until they join) → email → magic link or code → optional BGG link → wizard seeded from shelf → payoff screen → optionally tick games bringing.

**On the day**: tick who's at the table → suggestions. At each checkpoint: "what did you play, who, how long?" + one comparison → new suggestions. Game day auto-closes at midnight; summary to everyone.

Invite link: signed token (`InviteLinks`: game day id + version, HMAC), valid until the game day ends, host can rotate it (bumps the version). Joining only happens through a valid invite; game day pages are members-only. No email invites. No guests; everyone needs a profile.

## MVP scope

1. Magic-link auth + BGG username linking + collection sync
2. Game day creation + invite link
3. Bringing games (from collection or on-the-day search)
4. Wizard (vibe + played, shelf-seeded, with anchors)
5. Ad hoc suggestions
6. Checkpoint play log

## Later

Round planning (split players into tables, synchronized finish times, party-game filler for early finishers; late joiners wait for the next round), "who'd play my game?" (inverse matching), collaborative filtering, game-day series, offline support.

## Open questions

- Should the payoff screen show taste overlap with other participants ("you and Anna both love heavy euros")?
- Product name.
