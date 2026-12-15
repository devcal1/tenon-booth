-- Stage 4 data model. Ids: text with a short prefix (org_, ven_, bth_, evt_, tpl_ ...) so logs and
-- support chats say what a thing is. Money in integer cents (AUD). Times in timestamptz (UTC).

create table orgs (
  id          text primary key,
  name        text not null,
  -- 'operator' = us; 'venue' = a venue owner (revenue share / buyer / hire customer)
  kind        text not null check (kind in ('operator', 'venue')),
  created_at  timestamptz not null default now()
);

create table venues (
  id            text primary key,
  org_id        text not null references orgs(id),
  name          text not null,
  tagline       text,
  timezone      text not null default 'Australia/Sydney',
  colours       jsonb not null default '{}',
  art           jsonb not null default '{}',
  white_label   boolean not null default false,
  -- How long guest photos are kept before deletion (Stage 7 privacy pass may change the default).
  retention_days integer not null default 30 check (retention_days between 1 and 3650),
  created_at    timestamptz not null default now()
);

create table templates (
  id          text primary key,
  org_id      text references orgs(id),          -- null = built in, any venue may use it
  family      text not null,                     -- 'door', 'gallery'
  name        text not null,
  version     integer not null default 1,
  spec        jsonb not null,
  created_at  timestamptz not null default now()
);

create table events (
  id          text primary key,
  venue_id    text not null references venues(id),
  name        text not null,
  starts_at   timestamptz not null,
  ends_at     timestamptz not null check (ends_at > starts_at),
  free_event  boolean not null default false,     -- host-paid: guests don't pay
  template_id text references templates(id),
  created_at  timestamptz not null default now()
);

-- Prices: one row per venue (null venue = the default for venues without their own row).
create table prices (
  venue_id        text unique references venues(id),
  twin_cards      integer not null,
  postcard        integer not null,
  digital_only    integer not null,
  extra_copy      integer not null,
  max_extra_copies integer not null default 3
);
create unique index prices_default on prices ((venue_id is null)) where venue_id is null;
insert into prices (venue_id, twin_cards, postcard, digital_only, extra_copy) values (null, 500, 700, 300, 300);

create table promo_codes (
  id          text primary key,
  venue_id    text references venues(id),        -- null = any venue
  code        text not null unique,
  kind        text not null check (kind in ('free', 'percent', 'cents')),
  value       integer not null default 0,
  max_uses    integer,
  uses        integer not null default 0,
  expires_at  timestamptz,
  created_at  timestamptz not null default now()
);

-- A booth keeps its fixed id for life; name and venue change. History stays with the id.
create table booths (
  id              text primary key,
  name            text not null,
  venue_id        text references venues(id),
  template_id     text references templates(id),
  operator_pin    text,                           -- pbkdf2 string, see shared BoothConfig
  created_at      timestamptz not null default now(),
  -- Latest health, copied from the newest heartbeat for fast fleet queries.
  last_seen_at    timestamptz,
  app_version     text,
  config_version  text,
  printer_state   text,
  printer_problem text,
  media_left      integer,
  media_total     integer,
  mode            text,
  kiosk           boolean,
  free_disk_mb    integer,
  battery_pct     integer,
  pending_uploads integer,
  device          jsonb
);

create table booth_venue_history (
  booth_id    text not null references booths(id),
  venue_id    text references venues(id),
  name        text not null,                      -- booth's name while there
  from_at     timestamptz not null default now(),
  to_at       timestamptz
);
create index on booth_venue_history (booth_id, from_at);

create table booth_keys (
  id          text primary key,
  booth_id    text not null references booths(id),
  key_hash    bytea not null,                     -- sha256 of the secret; the secret is never stored
  created_at  timestamptz not null default now(),
  last_used_at timestamptz,
  revoked_at  timestamptz
);
create index on booth_keys (booth_id) where revoked_at is null;

create table enrolment_codes (
  code_hash   bytea primary key,
  booth_id    text not null references booths(id),
  expires_at  timestamptz not null,
  used_at     timestamptz
);

create table heartbeats (
  booth_id    text not null references booths(id),
  at          timestamptz not null,
  received_at timestamptz not null default now(),
  body        jsonb not null
);
create index on heartbeats (booth_id, received_at);

create table crash_reports (
  id          text not null,
  booth_id    text not null references booths(id),
  at          timestamptz not null,
  app_version text not null,
  thread      text not null,
  stack       text not null,
  received_at timestamptz not null default now(),
  primary key (booth_id, id)
);

create table sessions (
  id              text primary key,
  booth_id        text not null references booths(id),
  venue_id        text references venues(id),
  event_id        text references events(id),
  booth_name      text not null,                  -- name at the time, for reports
  product         text not null,
  template_id     text,
  look            integer not null,
  poses           integer not null,
  retakes         integer not null,
  paid_cents      integer not null,
  extra_copies    integer not null,
  extras_paid_cents integer not null,
  refunded_cents  integer not null,
  sheets_printed  integer not null,
  free_event      boolean not null,
  started_at      timestamptz not null,
  closed_at       timestamptz,
  outcome         text,
  updated_at      timestamptz not null default now()
);
create index on sessions (booth_id, started_at);
create index on sessions (venue_id, started_at);

create table booth_events (
  booth_id    text not null references booths(id),
  id          text not null,
  session_id  text,
  type        text not null,
  at          timestamptz not null,
  data        jsonb not null,
  received_at timestamptz not null default now(),
  primary key (booth_id, id)
);
create index on booth_events (session_id);
create index on booth_events (booth_id, at);

create table photos (
  id          text primary key,
  booth_id    text not null references booths(id),
  session_id  text not null,
  kind        text not null check (kind in ('pose', 'sheet', 'gif')),
  pose        integer,
  content_type text not null,
  bytes       bigint not null,
  sha256      text not null,
  received    bigint not null default 0,          -- bytes stored so far (resumable)
  completed_at timestamptz,
  delete_after timestamptz,                       -- set at completion from the venue's retention
  deleted_at  timestamptz,
  created_at  timestamptz not null default now()
);
create unique index photos_one_per_slot on photos (session_id, kind, coalesce(pose, 0));
create index on photos (delete_after) where deleted_at is null;
