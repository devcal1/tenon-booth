import { defineConfig } from 'vitest/config';
// Tests share one Postgres database, so files run one after another.
export default defineConfig({ test: { fileParallelism: false, testTimeout: 20_000, hookTimeout: 60_000 } });
