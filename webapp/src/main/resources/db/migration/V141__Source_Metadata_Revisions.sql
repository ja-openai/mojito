alter table tm_text_unit add column row_version bigint default 0 not null;
alter table asset add column row_version bigint default 0 not null;
alter table repository add column row_version bigint default 0 not null;
alter table repository_locale add column row_version bigint default 0 not null;
