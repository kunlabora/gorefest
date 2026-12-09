-- Games that aren't on BGG (U28) live in `games` too, with ids below zero: -nextval of this sequence.
-- Owned by the column, so a truncate that restarts identities restarts it as well.
create sequence unlisted_game_ids owned by games.bgg_id;
