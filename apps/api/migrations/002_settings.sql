-- Server-wide settings edited in the admin portal.
create table settings (
  key    text primary key,
  value  text not null
);
-- 'booth_server_url': the address tablets type to connect, e.g. http://192.168.1.20:8640
