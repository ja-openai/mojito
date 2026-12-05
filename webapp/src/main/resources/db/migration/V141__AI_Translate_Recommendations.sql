alter table ai_translate_automation_config add column recommendations_enabled boolean default false not null;
alter table ai_translate_automation_config add column default_recommendation_mode varchar(32) default 'AUTO' not null;

create table repository_ai_translate_recommendation (
    repository_id bigint not null primary key,
    version bigint not null,
    recommendation_mode varchar(32) not null,
    configured_translate_type varchar(64),
    configured_related_strings_type varchar(64),
    recommendation_status varchar(32),
    translate_type varchar(64),
    related_strings_type varchar(64),
    foreign key (repository_id) references repository (id)
);

create table repository_ai_translate_recommendation_aud (
    repository_id bigint not null,
    rev integer not null,
    revtype tinyint,
    revend integer,
    recommendation_mode varchar(32),
    configured_translate_type varchar(64),
    configured_related_strings_type varchar(64),
    recommendation_status varchar(32),
    translate_type varchar(64),
    related_strings_type varchar(64),
    primary key (repository_id, rev),
    foreign key (rev) references revinfo (rev),
    foreign key (revend) references revinfo (rev)
);
