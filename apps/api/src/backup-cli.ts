// Restore tools, run inside the app's container (see infra/README.md, "Restore"):
//   node src/backup-cli.ts list | nas | fetch <folder> | restore [snapshot] --yes | run
import { Backup } from './backup.ts';

const [cmd, ...args] = process.argv.slice(2);
const b = new Backup({
  dir: process.env.BACKUP_DIR ?? '/data/backup', secretsDir: process.env.SECRETS_DIR ?? '/data/secrets',
  photoDir: process.env.PHOTO_DIR ?? '/data/photos', databaseUrl: process.env.DATABASE_URL ?? '',
});
try {
  if (!b.configured) throw new Error('Backups are not set up here: run infra/umbrel/backup-setup.sh first.');
  if (cmd === 'list') console.log(await b.list());
  else if (cmd === 'nas') console.log((await b.listNas()).join('\n') || 'No Scooch backups on the NAS.');
  else if (cmd === 'fetch') { await b.fetch(args[0] ?? ''); console.log('Fetched and checked.'); }
  else if (cmd === 'restore') {
    if (!args.includes('--yes')) throw new Error('This replaces the whole database. Add --yes to go ahead.');
    const before = await b.restore(args.find((a) => a !== '--yes'));
    console.log(`Restored. The database it replaced is in ${before}. Now restart the Scooch app.`);
  } else if (cmd === 'run') { await b.run(true); console.log(await b.status()); }
  else throw new Error('Use: list | nas | fetch <folder> | restore [snapshot] --yes | run');
} catch (e) { console.error((e as Error).message); process.exit(1); }
