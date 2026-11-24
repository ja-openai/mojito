create table integrity_checker_configuration (
    id bigint not null auto_increment primary key,
    name varchar(120) not null,
    rules_json longtext not null,
    constraint UK__INTEGRITY_CHECKER_CONFIGURATION__NAME unique (name)
);

create table repository_integrity_configuration (
    repository_id bigint not null primary key,
    configuration_id bigint not null,
    constraint FK__REPO_INTEGRITY_CONFIG__REPOSITORY foreign key (repository_id) references repository(id),
    constraint FK__REPO_INTEGRITY_CONFIG__CONFIG foreign key (configuration_id) references integrity_checker_configuration(id)
);
