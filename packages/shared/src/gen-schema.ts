// Writes JSON Schemas for the booth app (Kotlin) to schema/. Run: pnpm --filter @tenon/shared gen
import { writeFileSync, mkdirSync } from 'node:fs';
import { z } from 'zod';
import * as api from './device.ts';

const names = ['EnrolRequest', 'EnrolResponse', 'BoothConfig', 'Heartbeat', 'HeartbeatReply', 'CrashReport',
  'SessionRecord', 'EventBatch', 'EventBatchReply', 'UploadStart', 'UploadState'] as const;
const dir = new URL('../schema/', import.meta.url);
mkdirSync(dir, { recursive: true });
for (const n of names) {
  const schema = z.toJSONSchema(api[n] as z.ZodType, { io: 'input' });
  writeFileSync(new URL(`${n}.json`, dir), JSON.stringify(schema, null, 2) + '\n');
}
console.log(`wrote ${names.length} schemas`);
