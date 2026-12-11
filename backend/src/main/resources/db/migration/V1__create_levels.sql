create table levels (
                        id        bigint generated always as identity primary key,
                        slug      varchar(100) not null unique,
                        image_url varchar(500) not null,
                        width     integer      not null check (width > 0),
                        height    integer      not null check (height > 0)
);

-- The object dictionary: one row per kind of object, shared by every level.
create table objects (
                         id           bigint generated always as identity primary key,
                         slug         varchar(100) not null unique,
                         prompt_label varchar(200) not null -- the unambiguous name sent to image models, e.g. 'baseball bat'
);

-- Display names per language. Adding German later = inserting rows, no schema change.
create table object_names (
                              id        bigint generated always as identity primary key,
                              object_id bigint       not null references objects (id) on delete cascade,
                              locale    varchar(10)  not null,
                              name      varchar(200) not null,
                              unique (object_id, locale)
);

-- Where an object sits in one level.
create table level_objects (
                               id        bigint generated always as identity primary key,
                               level_id  bigint      not null references levels (id) on delete cascade,
                               object_id bigint      not null references objects (id),
                               shape     varchar(10) not null check (shape in ('RECT', 'ELLIPSE')),
                               x         double precision not null,
                               y         double precision not null,
                               w         double precision not null,
                               h         double precision not null,
                               unique (level_id, object_id), -- each object at most once per level; also serves lookups by level_id
                               check (x >= 0 and y >= 0 and w > 0 and h > 0 and x + w <= 1 and y + h <= 1)
);

-- Postgres indexes primary keys and unique constraints automatically, but not foreign keys.
create index level_objects_object_id_idx on level_objects (object_id);