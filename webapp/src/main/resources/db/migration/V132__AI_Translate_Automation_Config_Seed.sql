insert into ai_translate_automation_config
    (enabled, source_text_max_count_per_locale)
select false, 100 from (select 1 as seed) initial_settings
where not exists (select 1 from ai_translate_automation_config);
