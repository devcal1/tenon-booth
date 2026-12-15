import { describe, expect, it } from 'vitest';
import { backupDue, lastSlot } from '../src/backup.ts';

const at = (d: number, h: number, m = 0) => new Date(2026, 11, d, h, m);
describe('when a backup is due', () => {
  it('finds the latest 02:45', () => {
    expect(lastSlot(at(15, 2, 44))).toEqual(at(14, 2, 45));
    expect(lastSlot(at(15, 2, 45))).toEqual(at(15, 2, 45));
  });
  it('runs once a night, catches up after downtime, and retries hourly', () => {
    const iso = (d: Date) => d.toISOString();
    expect(backupDue({}, at(15, 12))).toBe(true); // just set up
    expect(backupDue({ lastSuccess: iso(at(15, 2, 46)), lastAttempt: iso(at(15, 2, 46)) }, at(15, 23))).toBe(false);
    expect(backupDue({ lastSuccess: iso(at(15, 2, 46)), lastAttempt: iso(at(15, 2, 46)) }, at(16, 2, 50))).toBe(true);
    expect(backupDue({ lastSuccess: iso(at(13, 3)), lastAttempt: iso(at(13, 3)) }, at(15, 20))).toBe(true); // server was off
    expect(backupDue({ lastSuccess: iso(at(14, 3)), lastAttempt: iso(at(15, 2, 46)) }, at(15, 3, 30))).toBe(false);
    expect(backupDue({ lastSuccess: iso(at(14, 3)), lastAttempt: iso(at(15, 2, 46)) }, at(15, 3, 46))).toBe(true);
    // Refused by the NAS: once a night, for the copy on this server only.
    expect(backupDue({ refused: 'x', lastAttempt: iso(at(15, 2, 46)) }, at(15, 20))).toBe(false);
    expect(backupDue({ refused: 'x', lastAttempt: iso(at(15, 2, 46)) }, at(16, 2, 50))).toBe(true);
  });
});
