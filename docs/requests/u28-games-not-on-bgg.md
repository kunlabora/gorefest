# U28 Add a game that's not on BGG

Source: Tim, a friend made a board game and wants to bring it to game days, 2026-12-09. Status: ✅ built

**Idea:** a game BGG doesn't know (someone's own design, a prototype) can still go on the shelf, be hearted, compared
and suggested.

**Today:** every game is a BGG game: its identity is `BggId`, its data comes from BGG into the `games` cache, and the
bring page only finds games by searching our cache and BGG. A game BGG doesn't have can't be brought.

**Vocabulary:** **Game not on BGG** (*unlisted game* in code): a game a player added because BGG doesn't have it.

## Behaviour

- On the bring page of a game day still to be played, every search (two letters or more) ends with "Not on BGG, like a
  friend's own game? **Add it yourself**". It opens a small form in place of the results, with the search words as the
  name: **Name**, **Fewest players**, **Most players**, **Minutes for a game**.
- **Add and bring it** adds the game for everyone and puts it on the shelf as yours. From then on anyone finds it in
  search, on any game day, and can bring their own copy.
- A name that's already there (ignoring case and spacing) is that game: it's brought, and nothing new is made.
- Wrong values are refused next to the field, keeping what was typed.
- Its name has no BGG link, and its facts end in "not on BGG".

## Design

- **Decided (2026-12-09):** visible app-wide (whoever adds it creates it once; everyone can find and bring it); only
  name, players and minutes (no weight or mechanics: the taste model learns it from comparisons alone).
- **Events:** none. The game is metadata like BGG's, kept in the `games` table with an id below zero (`-nextval` of
  `unlisted_game_ids`, V10). Every event, decider, projection and the matcher keep working on `BggId`.
- **Core:** `core.game.UnlistedGame`: `problems(...)` (typed `Problem`s, sentences in `ShelfViews`), `name`/`sameName`,
  `game(...)` (every count in the range is a good count; min = max = typical minutes). `Game.onBgg`.
- **Shell:** `Catalog.addUnlisted` takes an advisory lock, gives back an existing game of the same name or inserts a new
  one. `Catalog.put` (BGG data) skips ids below zero.
- **Web** (`web.shelf`): `GET /gamedays/{id}/bring/unlisted?name=` (the form, `#search-results`), `POST` the same
  (adds, brings with `BringGameDecider`, answers with the results showing the game, `HX-Trigger: bring-list-changed`).
  Members only, not on a closed game day. `bggNameLink` shows a plain name for a game not on BGG. The wizard's asked
  pairs are now joined with `~`, since ids can be negative.
- **Privacy:** nobody is recorded as having added the game; its name is free text everyone in the app sees.
  `PlayerErased` changes nothing for it.
- **Matcher:** no change.

## Criteria

- [x] SH-38: after a search, a member can add a game not on BGG; it's brought at once, and everyone finds it after.
- [x] SH-39: the same name (case and spacing aside) is the same game, also when added at the same moment.
- [x] SH-40: wrong values are refused next to the field, keeping what was typed.
- [x] ~~SH-41~~ SH-44: no BGG link, "not on BGG" in the facts, BGG data never replaces it (the adder is kept since U29).
- [x] SH-43: a name BGG has (in our cache) brings the BGG game; no offer while BGG isn't answering (from review).
- [x] SH-42: members only, not on an ended or cancelled game day.
- [x] No new events; `CLAUDE.md` updated.
- [x] Erasure: nothing to do (no player data stored with the game).
- [x] The screen uses existing components (`field`, `fieldInput`, `actionButton`, `textButton`); microcopy in
  `docs/design/microcopy.md`.

Built as designed, with these notes:

- No separate mockup: the form is a card in the bring page's results area, built from the form components.
- Editing or removing an added game isn't possible yet (a typo stays), and there's no limit per member. Later, if it's needed (Known gaps).
- From review: no offer while BGG is down or on a closed game day, and a BGG game of the same name is brought instead (SH-43), so BGG games don't get duplicates.
