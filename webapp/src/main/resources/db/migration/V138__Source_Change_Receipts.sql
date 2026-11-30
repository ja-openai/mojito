create table source_change_receipt (
    id bigint not null auto_increment primary key,
    import_id varchar(36) not null,
    item_id varchar(128) not null,
    payload_hash varchar(64) not null,
    result_json longtext not null,
    created_date datetime(6) not null,
    operator_user_id bigint not null
);

create unique index UK__SOURCE_CHANGE_RECEIPT__IMPORT_ITEM on source_change_receipt (import_id, item_id);
