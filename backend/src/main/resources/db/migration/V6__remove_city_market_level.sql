-- city.png has its answers outlined in red, so the level spoils itself. It was only there until the
-- pipeline could make real ones. Its placements go with it (on delete cascade); the objects stay in the
-- dictionary, because other levels use them. It can still be imported from the contract fixtures.
delete from levels
where slug = 'city-market';
