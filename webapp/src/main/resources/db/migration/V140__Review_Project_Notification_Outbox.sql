create table review_project_notification_outbox (
    id bigint not null auto_increment primary key,
    request_id bigint not null,
    available_at datetime(6) not null,
    lease_token varchar(36),
    attempts integer default 0 not null,
    sent_date datetime(6),
    last_error varchar(128),
    constraint UK__REVIEW_NOTIFICATION__REQUEST unique (request_id),
    constraint FK__REVIEW_NOTIFICATION__REQUEST foreign key (request_id)
        references review_project_request (id) on delete cascade
);

create index I__REVIEW_NOTIFICATION__READY on review_project_notification_outbox (sent_date, available_at, id);
