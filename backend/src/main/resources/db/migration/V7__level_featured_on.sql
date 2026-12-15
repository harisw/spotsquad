-- The day a level is the daily puzzle, or null for a level that never was one. This is a publishing decision,
-- not part of the level, so it lives here and not in the bundle. At most one level per day.
alter table levels
    add column featured_on date;

create unique index levels_featured_on_idx on levels (featured_on);
