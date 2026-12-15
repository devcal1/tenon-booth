import postgres from 'postgres';
import { readdirSync, readFileSync } from 'node:fs';

export type Sql = postgres.Sql;

export function connect(url: string, max = 10): Sql {
  return postgres(url, { max, onnotice: () => {}, transform: { undefined: null } });
}

/** Runs migrations/NNN_*.sql in order, once each, inside a transaction per file. */
export async function migrate(sql: Sql, dir = new URL('../migrations/', import.meta.url)): Promise<string[]> {
  await sql`create table if not exists schema_migrations (name text primary key, at timestamptz not null default now())`;
  const done = new Set((await sql<{ name: string }[]>`select name from schema_migrations`).map((r) => r.name));
  const files = readdirSync(dir).filter((f) => /^\d+_.*\.sql$/.test(f)).sort();
  const ran: string[] = [];
  for (const f of files) {
    if (done.has(f)) continue;
    const text = readFileSync(new URL(f, dir), 'utf8');
    await sql.begin(async (tx) => {
      await tx.unsafe(text);
      await tx`insert into schema_migrations (name) values (${f})`;
    });
    ran.push(f);
  }
  return ran;
}
