# U31 Log a play: who first, and people without an account

Source: Tim, after the kerstfeestje (a Christmas party where not everyone had an account), 2026-12-19. Status: ✅ built

**Idea:** logging a play after the party was awkward: the table is what you know first, and half the table had no
account, so they couldn't be ticked.

**Today:** the log form asks the game, then who played (only joined players can be ticked), then how long
(`PlayLogged(gameDay, game, players, minutes, loggedBy, at)`). PL-20 warns when fewer are ticked than the game needs,
"because someone without an account can't be ticked".

## Behaviour

- The form starts with **Who played?**: the players' chips, then "Anyone without an account?" with 0 to 6.
- They count at the table: the summary and the dock say "3 players", "Just you?" doesn't show and the minimum is met.
- What was played says "Kim + 2 without an account · 40 min" on the hub and in the recap mail.
- The next log starts with the same table, those without an account included; removing a play puts them back in the form.

## Design

- **Events:** no new type. `PlayLogged` gets `guests: Int = 0` (a field with a default: old rows decode as 0). A count,
  never a name: nothing identifying enters the log. `PlayLogged.tableSize = players.size + guests`.
- **Decider:** `LogPlayDecider` refuses a count outside 0..`MAX_GUESTS` with `Rejection.TooManyGuests`. A play still
  needs at least one ticked player (`NobodyPlayed`): a play nobody with an account was at teaches nothing.
- **Read model / matcher:** group speed compares with the box time for `tableSize`, not only those with an account.
  Played status, wishes and taste only ever concern players with an account: no change.
- **Web:** `web.checkpoint` log form (steps reordered, `segmented("guests", …)`), `forms.js` summary, hub and recap via
  `whoPlayed(names, guests)` (`shell.gameday`).
- **Privacy:** nobody sees anything new; the count carries no person. `PlayerErased`: no change.

**Decided (2026-12-19):** a count, not names. Names of people without an account would be personal data of people who
never agreed to anything, and would have to stay out of the log (plain table, erasure) for little gain.

## Criteria

- [x] PL-7 (changed): the steps are who played, the game, how long.
- [x] PL-20 (changed): the minimum counts those without an account.
- [x] PL-25: the form counts people without an account, the log keeps it, the next log starts with it; an implausible count is refused.
- [x] PL-26: hub and recap show "+ N without an account"; group speed counts them; a removed play brings them back to the form.
- [x] Event evolution: a field with a default only; `EventCompatibilityTest` has a sample with and without it.

Built as designed, with these notes:

- The count rides from the log through the suggestions page to "We played this", so the next log keeps it.
- **Decided (2026-12-19):** suggestions count them too (SU-27): the table page has the same 0 to 6 picker, and
  `Matcher.suggest(…, guests)` seats them for player count and length, not for taste.
