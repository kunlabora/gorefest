# U29 Edit a game you added

Source: Tim, 2026-12-10: fix a game added because it isn't on BGG; only whoever added it. Status: ✅ built

**Idea:** a typo or a wrong player count in a game not on BGG (U28) can be put right, by the person who added it.

**Today:** U28 stores no adder, so nobody can edit an added game; only the admin, in the database.

## Behaviour

- On the bring page's shelf list ("Really want to play something?"), a game you added has **Edit game**. It opens a page
  with the name, players and minutes filled in. **Save** changes it for everyone and goes back; **Never mind** goes back.
- The game keeps its id, so it stays on every shelf, with its hearts, comparisons and plays.
- Nobody else sees **Edit game**; the edit page isn't there for them. BGG games can't be edited.
- Wrong values are refused as when adding, and so is a name another game already has.
- When the adder's account is deleted, the game stays and nobody can edit it. Games added before this story have no
  adder and can't be edited either.

## Design

- **Storage:** V11 adds `games.added_by uuid references players on delete set null`. `UnlistedGames.add` (split out of `Catalog`) takes the
  adder; `addedBy(id)`; `edit(id, by, …)` answers `Edited`, `NotYours` or `NameTaken` under
  the same advisory lock as adding.
- **Events:** none.
- **Web** (`web.shelf`, `UnlistedGameRoutes`): `GET`/`POST /games/{id}/edit?returnTo=` (`safeReturnTo`), 404 for
  anyone but the adder; form `#unlisted-edit-form`, the fields shared with adding (`unlistedGameFields`).
- **Privacy:** the adder's id is now stored beside the game, cleared on erasure (foreign key). Notice updated.
- **Contract:** SH-41 struck (it promised no adder is recorded), SH-44 restates the rest; SH-45, SH-46 new.

## Criteria

- [x] SH-44: no BGG link, "not on BGG" in the facts, BGG data never replaces it.
- [x] SH-45: only the adder edits, from the bring page; the game keeps its id; erased adder or older game: nobody.
- [x] SH-46: the same refusals as adding, plus a name another game has.
- [x] Erasure: the adder link is cleared; the game stays.
- [x] Microcopy in `docs/design/microcopy.md`; built from the form components.
