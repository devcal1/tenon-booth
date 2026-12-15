# Shared

The booth ↔ server API (v1) as zod schemas (`src/device.ts`), used by the API server and, through the generated JSON Schemas in `schema/`, by the booth app.

After changing a schema: `pnpm --filter @tenon/shared gen` and commit `schema/`. `pnpm test` fails if `schema/` is out of date.
