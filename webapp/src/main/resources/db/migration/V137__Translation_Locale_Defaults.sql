alter table global_settings add column translation_target_locale_tags_json longtext default ('[]') not null;
alter table global_settings_aud add column translation_target_locale_tags_json longtext;
alter table global_settings_aud add column translation_target_locale_tags_mod bit;
-- The new setting starts empty. Prior generation edits did not change it.
update global_settings_aud set translation_target_locale_tags_json = '[]', translation_target_locale_tags_mod = (revtype = 0);

-- Existing repositories and inserts from older servers keep their explicit target locales.
-- Servers that support inheritance write false when a repository uses the global list.
alter table repository add column target_locales_override bit not null default true;
alter table repository_aud add column target_locales_override bit not null default true;
