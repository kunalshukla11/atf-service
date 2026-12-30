--liquibase formatted sql

--changeset atf:001
CREATE TABLE atf_service.account (
    email varchar(254) PRIMARY KEY,
    password_hash varchar(60) NOT NULL
);
