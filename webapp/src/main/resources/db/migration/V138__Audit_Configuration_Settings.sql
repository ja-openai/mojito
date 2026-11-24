-- Clearing an override keeps its audited identity. NULL inherits, while [] excludes no locales.
alter table repository_generation_settings modify excluded_locale_tags_json longtext null;

create table repository_generation_settings_aud (
    repository_id bigint not null,
    rev integer not null,
    revtype tinyint,
    revend integer,
    excluded_locale_tags_json longtext,
    primary key (repository_id, rev),
    foreign key (rev) references revinfo (rev),
    foreign key (revend) references revinfo (rev)
);

create table ai_translate_automation_config_aud (
    id bigint not null,
    rev integer not null,
    revtype tinyint,
    revend integer,
    related_strings_type_by_repository_id_json longtext,
    primary key (id, rev),
    foreign key (rev) references revinfo (rev),
    foreign key (revend) references revinfo (rev)
);

-- Envers closes the previous revision on update. Capture the settings in effect at upgrade.
insert into revinfo (revtstmp) values (unix_timestamp() * 1000);

insert into repository_generation_settings_aud (repository_id, rev, revtype, excluded_locale_tags_json)
select repository_id, last_insert_id(), 0, excluded_locale_tags_json
from repository_generation_settings;

insert into ai_translate_automation_config_aud (id, rev, revtype, related_strings_type_by_repository_id_json)
select id, last_insert_id(), 0, related_strings_type_by_repository_id_json
from ai_translate_automation_config;

insert into revchanges (rev, entityname)
select rev, 'com.box.l10n.mojito.entity.RepositoryGenerationSettings' from repository_generation_settings_aud
union
select rev, 'com.box.l10n.mojito.entity.AiTranslateAutomationConfigEntity' from ai_translate_automation_config_aud;
