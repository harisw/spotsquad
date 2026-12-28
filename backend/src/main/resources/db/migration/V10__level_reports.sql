-- What players say is wrong with a level. One report per player and level: a second one replaces the first.
create table level_reports
(
    id          bigint generated always as identity primary key,
    level_id    bigint       not null references levels (id) on delete cascade,
    player_id   varchar(36)  not null,
    reason      varchar(500) not null,
    reported_at timestamptz  not null default now(),
    unique (level_id, player_id)
);
