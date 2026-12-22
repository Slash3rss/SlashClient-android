// The shop, cosmetics, achievements, invites and profiles on the account, against the real server on this machine: node tools/konto.mjs
// Needs Node 24 and the SlashClient repository: SLASHCLIENT=<folder>, by default next to this one.
import { spawn } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync } from 'node:fs';
import { createServer } from 'node:net';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = resolve(dirname(fileURLToPath(import.meta.url)), '..');
let up = here;
while (!process.env.SLASHCLIENT && !existsSync(join(up, 'SlashClient/server/src/index.ts')) && dirname(up) !== up) up = dirname(up);
const pc = process.env.SLASHCLIENT ?? join(up, 'SlashClient');
mkdirSync(join(here, 'build'), { recursive: true });
// a free one: a fixed port may be another session's server, with its own accounts
const port = await new Promise((ok) => { const s = createServer().listen(0, () => { const { port } = s.address(); s.close(() => ok(port)); }); });
const url = `http://127.0.0.1:${port}`;
const db = join(mkdtempSync(join(here, 'build/social-')), 'social.db');
const server = spawn(process.execPath, ['src/index.ts'], { cwd: join(pc, 'server'), env: { ...process.env, PORT: port, DB_FILE: db, ALLOW_DEV_LOGIN: '1', ADMIN_HANDLES: 'Szef' }, stdio: ['ignore', 'ignore', 'inherit'] });
process.on('exit', () => server.kill());
for (let i = 0; !(await fetch(`${url}/v1/health`).then((r) => r.ok, () => false)); i++) {
  if (i > 100 || server.exitCode !== null) throw new Error('the server did not start');
  await new Promise((r) => setTimeout(r, 100));
}
const runner = process.env.GRADLE ?? (existsSync(join(here, '../g.sh')) ? '../g.sh' : './gradlew');
const code = await new Promise((ok) => spawn(process.env.SHELL ?? 'bash', [runner, 'testDebugUnitTest', '--rerun', '--tests', 'AccountLiveTest'], { cwd: here, env: { ...process.env, SLASH_SERVER: url }, stdio: 'inherit' }).on('exit', ok));
console.log(code === 0 ? 'OK' : `failed (${code})`);
process.exit(code ?? 1);
