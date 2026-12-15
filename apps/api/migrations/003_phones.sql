-- Phones that run the admin app. Each has its own key, cut off from the portal (Phones).
create table phones (
  id            text primary key,
  name          text not null,
  device        jsonb,
  key_hash      bytea not null,                   -- sha256 of the secret; the secret is never stored
  created_at    timestamptz not null default now(),
  last_used_at  timestamptz,
  revoked_at    timestamptz
);

create table phone_codes (
  code_hash   bytea primary key,
  name        text not null,                      -- what the owner calls the phone
  expires_at  timestamptz not null,
  used_at     timestamptz
);
