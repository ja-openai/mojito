create table configuration_history (
    id bigint not null auto_increment primary key,
    scope varchar(32) not null,
    subject_id bigint,
    action varchar(64) not null,
    before_json longtext not null,
    after_json longtext not null,
    created_date datetime(6) not null,
    created_by_user_id bigint,
    created_by_username varchar(255)
);

create index I__CONFIG_HISTORY__SCOPE_SUBJECT_ID on configuration_history (scope, subject_id, id);
