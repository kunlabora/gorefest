-- Who added a game that isn't on BGG (U29), so only they can edit it. Null for BGG's games, for games added before this,
-- and once the adder's account is deleted: the game stays, and nobody can edit it.
alter table games add column added_by uuid references players on delete set null;
