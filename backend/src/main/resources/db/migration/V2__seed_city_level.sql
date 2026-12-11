insert into levels (slug, image_url, width, height)
values ('city-street', '/levels/city.png', 800, 600);

insert into objects (slug, prompt_label)
values ('white-car', 'white car'),
       ('clock-tower', 'clock tower'),
       ('spire-skyscraper', 'skyscraper with a spire'),
       ('orange-car', 'orange car');

insert into object_names (object_id, locale, name)
select o.id, 'en', v.name
from objects o
         join (values ('white-car', 'White car'),
                      ('clock-tower', 'Clock tower'),
                      ('spire-skyscraper', 'Skyscraper with a spire'),
                      ('orange-car', 'Orange car')) as v (slug, name) on v.slug = o.slug;

insert into level_objects (level_id, object_id, shape, x, y, w, h)
select l.id, o.id, v.shape, v.x, v.y, v.w, v.h
from levels l
         cross join (values ('white-car',        'ELLIPSE', 0.47, 0.77, 0.08, 0.11),
                            ('clock-tower',      'RECT',    0.68, 0.08, 0.11, 0.30),
                            ('spire-skyscraper', 'RECT',    0.30, 0.02, 0.10, 0.50),
                            ('orange-car',       'RECT',    0.00, 0.79, 0.21, 0.17)) as v (slug, shape, x, y, w, h)
         join objects o on o.slug = v.slug
where l.slug = 'city-street';