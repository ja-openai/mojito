create table tm_text_unit_revision (
    source_id bigint not null,
    locale_id bigint not null,
    revision bigint default 0 not null,
    primary key (source_id, locale_id)
);
