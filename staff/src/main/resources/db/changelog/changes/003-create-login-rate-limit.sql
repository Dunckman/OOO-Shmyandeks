--liquibase formatted sql

--changeset staff:003-create-login-rate-limit
CREATE TABLE login_rate_limit (
    login VARCHAR(100) PRIMARY KEY,
    attempted_at TIMESTAMP WITH TIME ZONE[] NOT NULL DEFAULT '{}',
    CONSTRAINT ck_login_rate_limit_attempts CHECK (
        cardinality(attempted_at) <= 5 AND array_position(attempted_at, NULL) IS NULL
    )
);
