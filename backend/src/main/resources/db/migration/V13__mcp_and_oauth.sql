-- Outside agents (Claude, ChatGPT, a coding agent) reach beFree over MCP, and
-- sign in through OAuth to do it.
--
-- A movement an outside agent wrote says so, the way a WhatsApp one does.

alter table transactions drop constraint transactions_source_check;
alter table transactions add constraint transactions_source_check
    check (source in ('MANUAL', 'WHATSAPP', 'OPEN_BANKING', 'MCP'));

-- A client is an app that registered itself (RFC 7591). A grant is the owner
-- saying yes to one client: it is the row behind "connected apps", and
-- deleting it is what disconnecting means. A token is a code, an access token
-- or a refresh token of a grant, and only its SHA-256 is kept, so a copy of
-- this table signs nobody in.

create sequence oauth_clients_SEQ start with 1 increment by 50;
create sequence oauth_grants_SEQ start with 1 increment by 50;
create sequence oauth_tokens_SEQ start with 1 increment by 50;

create table oauth_clients (
    id            bigint       not null primary key,
    client_id     varchar(64)  not null unique,
    name          varchar(255) not null,
    redirect_uris text         not null,
    created_at    timestamp(6) with time zone not null
);

create table oauth_grants (
    id           bigint      not null primary key,
    client_id    bigint      not null references oauth_clients on delete cascade,
    owner        varchar(64) not null,
    write_access boolean     not null,
    created_at   timestamp(6) with time zone not null,
    last_used_at timestamp(6) with time zone
);

-- superseded marks a refresh token that was already traded for a new one.
-- Seeing it again after its short grace means someone else holds a copy.
create table oauth_tokens (
    id             bigint       not null primary key,
    grant_id       bigint       not null references oauth_grants on delete cascade,
    kind           varchar(8)   not null check (kind in ('CODE', 'ACCESS', 'REFRESH')),
    token_hash     varchar(64)  not null unique,
    expires_at     timestamp(6) with time zone not null,
    superseded     boolean      not null,
    code_challenge varchar(128),
    redirect_uri   text
);

create index idx_oauth_grants_client on oauth_grants (client_id);
create index idx_oauth_tokens_grant on oauth_tokens (grant_id);
