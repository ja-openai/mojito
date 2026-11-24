alter table tm_text_unit_current_variant add column update_policy varchar(32) not null default 'NORMAL';
alter table tm_text_unit_current_variant_aud add column update_policy varchar(32);
