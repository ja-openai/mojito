alter table ai_translate_automation_config
    add column related_strings_type varchar(64) not null default 'USAGES';
