-- V2 described a street scene (cars, a clock tower) that city.png doesn't show: city.png is a
-- 1600x1070 market square. Repair that level in place instead of adding a second one, because
-- the game picks a random level and a broken one would make every other round unwinnable.
-- V2 is already applied, so it stays as it is: a correction is a new version.

update levels
set slug = 'city-market', width = 1600, height = 1070
where slug = 'city-street';

-- The old placements and objects belong to no other level. Their names go with them (on delete cascade).
delete from level_objects
where level_id = (select id from levels where slug = 'city-market');

delete from objects
where slug in ('white-car', 'clock-tower', 'spire-skyscraper', 'orange-car');

insert into objects (slug, prompt_label)
values ('golden-key', 'golden key'),
       ('broom', 'broom'),
       ('glasses', 'pair of glasses'),
       ('gramophone', 'gramophone'),
       ('ladder', 'wooden ladder'),
       ('guitar', 'acoustic guitar'),
       ('watering-can', 'watering can'),
       ('paper-plane', 'paper plane');

insert into object_names (object_id, locale, name)
select o.id, 'en', v.name
from objects o
         join (values ('golden-key', 'Golden key'),
                      ('broom', 'Broom'),
                      ('glasses', 'Glasses'),
                      ('gramophone', 'Gramophone'),
                      ('ladder', 'Ladder'),
                      ('guitar', 'Guitar'),
                      ('watering-can', 'Watering can'),
                      ('paper-plane', 'Paper plane')) as v (slug, name) on v.slug = o.slug;

-- Measured from the red outlines in city.png: pixel bounding box / 1600 and / 1070, 4 decimals.
-- Glasses is the only object outlined with an ellipse; the rest are rectangles.
insert into level_objects (level_id, object_id, shape, x, y, w, h)
select l.id, o.id, v.shape, v.x, v.y, v.w, v.h
from levels l
         cross join (values ('golden-key',   'RECT',    0.2988, 0.5907, 0.0344, 0.0374),
                            ('broom',        'RECT',    0.1250, 0.6533, 0.0563, 0.1037),
                            ('glasses',      'ELLIPSE', 0.8906, 0.7458, 0.0338, 0.0308),
                            ('gramophone',   'RECT',    0.1306, 0.7617, 0.0419, 0.0729),
                            ('ladder',       'RECT',    0.6875, 0.7897, 0.0631, 0.1551),
                            ('guitar',       'RECT',    0.0838, 0.8458, 0.0488, 0.1075),
                            ('watering-can', 'RECT',    0.7869, 0.8963, 0.0444, 0.0570),
                            ('paper-plane',  'RECT',    0.5687, 0.9579, 0.0288, 0.0355)) as v (slug, shape, x, y, w, h)
         join objects o on o.slug = v.slug
where l.slug = 'city-market';
