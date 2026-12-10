# U30 Add a game that's not on BGG to your collection

Source: Tim, 2026-12-10: "The 'add' is seriously hidden. Can we also add this button to the collections page please?" Status: ✅ built

**Idea:** a game that isn't on BGG (U28), like a friend's own design, can be added from the collection page, where people
look for "my games", and it stays in your collection like any game you own.

**Today:** adding a game that isn't on BGG is only offered on a game day's bring page, after a search comes up short. It
goes on that shelf, but never into anyone's collection: the collection is what BGG says you own, replaced on every sync
(`Collections.replace`) and dropped on unlinking (`Collections.forget`). The collection page needs a BGG link.

## Behaviour

- The collection page has a section **Not on BGG** with a button **Add a game that's not on BGG**. It opens the same
  form as on the bring page (name, fewest and most players, minutes). **Add it** puts the game in your collection and
  adds it for everyone (an added game by that name is used instead of a second).
- A name BGG already has is refused: "That's on BGG as …. Mark it as owned there, then sync."
- The section lists your added games, each with **I can explain this**, **Edit game** for the one who added it (U29)
  and **Remove**, which takes it out of your collection only: it stays in search and on any shelf it's on.
- From then on it works like any game you own: it's on your bring pages to tick, people on the same game day can ask you
  to bring it, you can propose it on a date poll, and the wizard and suggestions see it as yours.
- A BGG sync replaces only the games from BGG; unlinking BGG forgets those, and the games not on BGG stay.
- The collection page opens without a BGG link: it offers linking where the BGG games would be, and shows the section.

## Design

- **Storage:** no migration. The game goes in `collections` with its id below zero. `Collections.replace` and
  `Collections.forget` delete only rows with `bgg_id > 0`; new `Collections.add`/`remove` for one game.
  `CollectionSync.add(player, game)`/`remove(player, game)`.
- **Events:** none (collections are plain tables).
- **Web** (`web.bgg`, `CollectionRoutes`): `GET /collection/unlisted` (the form, `#collection-added`'s body),
  `POST /collection/unlisted` (add), `POST /collection/{game}/remove` (only a game not on BGG in my collection). The
  section is `#collection-added`, outside `#collection` so the sync's polling doesn't redraw it. The form reuses
  `unlistedGameFields`; rows reuse `collectionItem` with the explain toggle.
  The bring page lists the collection whether or not BGG is linked.
- **Privacy:** nothing new is shown to new people: collections were already visible to the same game day's members on
  the ask screen; an added game in one is too. `PlayerErased`: the collection rows go with the player (cascade).
- **Matcher:** no change.
- **Contract:** BGG-7 and BGG-10 struck, restated as BGG-37 and BGG-38; SH-47, SH-48 new.

## Open questions

- Should adding from the bring page also put the game in your collection? Recommendation: not now; whoever adds it may
  be bringing a friend's copy. Add it from the collection page if it's yours.
  **Decided (2026-12-10):** yes, it goes in your collection (SH-50). Remove it there if it was a friend's copy.

## Criteria

- [x] SH-47: add from the collection page, linked or not; it's in the collection and used like any owned game; a BGG name refused (BGG is asked), nothing added while BGG isn't answering.
- [x] SH-48: it stays through syncs and unlinking until removed; removing takes it out of the collection only; the explain list keeps up without a reload.
- [x] BGG-37: unlinking forgets the account and its BGG games, not the games not on BGG.
- [x] BGG-38: the collection page opens unlinked, offering to link under the games not on BGG; the home and bring pages still suggest linking.
- [x] SH-50: adding from the bring page puts the game in your collection too; a BGG game found by name doesn't go in.
- [x] SH-49 Erasure: the collection rows go with the account (`collections.player_id` is `on delete cascade`, V3; the data file lists them under `collection`).
- [x] Microcopy in `docs/design/microcopy.md`; built from existing components.

Built as designed, with these notes:

- The "Not on BGG" section comes first on the collection page, above a new **From BGG** heading: with a long BGG
  collection, a button under it would be as hidden as the one on the bring page.
- Adding asks BGG for the typed name first (`GameSearch.search(askBgg = true)`): the bring page only offers adding after
  a search, but the collection page doesn't, so without it a real game could be made a second time as one not on BGG.
  While BGG isn't answering nothing is added.
- Adding or removing sends `collection-changed`, and the BGG part reloads quietly, so a game marked as explainable moves
  in or out of the "You can also explain" list.
- No mockup: the screen is built from existing components (`collectionItem`, `unlistedGameFields`, `gf-wish`).
