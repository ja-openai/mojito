create table integrity_checker_configuration (
    id bigint not null auto_increment primary key,
    name varchar(120) not null unique,
    rules_json json not null
);

create table repository_integrity_configuration (
    repository_id bigint not null primary key,
    configuration_id bigint,
    foreign key (repository_id) references repository (id),
    foreign key (configuration_id) references integrity_checker_configuration (id)
);

create table integrity_checker_configuration_aud (
    id bigint not null,
    rev integer not null,
    revtype tinyint,
    revend integer,
    name varchar(120),
    rules_json json,
    primary key (id, rev),
    foreign key (rev) references revinfo (rev),
    foreign key (revend) references revinfo (rev)
);

create table repository_integrity_configuration_aud (
    repository_id bigint not null,
    rev integer not null,
    revtype tinyint,
    revend integer,
    configuration_id bigint,
    primary key (repository_id, rev),
    foreign key (rev) references revinfo (rev),
    foreign key (revend) references revinfo (rev)
);
