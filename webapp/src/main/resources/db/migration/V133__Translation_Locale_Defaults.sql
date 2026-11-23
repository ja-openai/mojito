create table translation_locale_settings (
    id bigint not null primary key,
    target_locale_tags_json longtext not null,
    row_version bigint not null default 0
);

insert into translation_locale_settings (id, target_locale_tags_json) values (1, '[]');

-- Existing repositories keep their current membership as an explicit override.
alter table repository add column target_locales_override bit not null default true;
alter table repository alter column target_locales_override set default false;
alter table repository_aud add column target_locales_override bit not null default true;
