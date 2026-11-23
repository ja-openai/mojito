create table global_settings (
    id bigint not null primary key,
    generation_excluded_locale_tags_json longtext not null
);

create table global_settings_aud (
    id bigint not null,
    rev integer not null,
    revtype tinyint,
    revend integer,
    generation_excluded_locale_tags_json longtext,
    generation_excluded_locale_tags_mod bit,
    primary key (id, rev),
    foreign key (rev) references revinfo (rev),
    foreign key (revend) references revinfo (rev)
);

-- Keep generation_settings for older API and worker versions. See GENERATION-02 for removal.
insert into global_settings (id, generation_excluded_locale_tags_json)
values (1, coalesce(
    (select excluded_locale_tags_json from generation_settings where id = 1),
    '[]'
));

-- The row is created by SQL, so seed its first Envers revision too.
insert into revinfo (revtstmp) values (unix_timestamp() * 1000);
insert into global_settings_aud (id, rev, revtype, generation_excluded_locale_tags_json, generation_excluded_locale_tags_mod)
select id, last_insert_id(), 0, generation_excluded_locale_tags_json, true from global_settings;
insert into revchanges (rev, entityname)
select rev, 'com.box.l10n.mojito.entity.GlobalSettings' from global_settings_aud;
