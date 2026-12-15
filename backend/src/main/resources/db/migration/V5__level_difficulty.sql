-- 1 is the easiest. No upper limit here: the game decides how many difficulties there are.
-- The levels made before difficulties existed are all normal ones, and so is a bundle without one.
alter table levels
    add column difficulty integer not null default 2 check (difficulty >= 1);
