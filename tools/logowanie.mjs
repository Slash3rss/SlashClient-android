// Signing in through the browser and links in chats, against the real server on this machine: node tools/logowanie.mjs
// GitHub, Google, Discord and Microsoft are made up here, so nothing goes to them. `code` in the browser's way back is who signs in.
// Needs Node 24 and the SlashClient repository: SLASHCLIENT=<folder>, by default next to this one.
import { spawn } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync } from 'node:fs';
import { createServer } from 'node:net';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const here = resolve(dirname(fileURLToPath(import.meta.url)), '..');
let up = here;
while (!process.env.SLASHCLIENT && !existsSync(join(up, 'SlashClient/server/src/app.ts')) && dirname(up) !== up) up = dirname(up);
const pc = process.env.SLASHCLIENT ?? join(up, 'SlashClient');
const { createApp } = await import(pathToFileURL(join(pc, 'server/src/app.ts')).href);
mkdirSync(join(here, 'build'), { recursive: true });
const port = await new Promise((ok) => { const s = createServer().listen(0, () => { const { port } = s.address(); s.close(() => ok(port)); }); });
const url = `http://127.0.0.1:${port}`;

const claims = (c) => ({ id_token: `x.${Buffer.from(JSON.stringify(c)).toString('base64url')}.y` });
const asked = new Map();
const fetchImpl = async (input, init) => {
  const to = String(input);
  const form = new URLSearchParams(String(init?.body ?? ''));
  if (to.endsWith('/devicecode')) return Response.json({ device_code: `d${asked.size}`, user_code: `CODE${asked.size}`, verification_uri: 'https://www.microsoft.com/link', interval: 0, expires_in: 900 });
  if (to.includes('microsoftonline.com')) {
    // the code is typed after a few questions
    const n = (asked.get(form.get('device_code')) ?? 0) + 1;
    asked.set(form.get('device_code'), n);
    return n < 4 ? Response.json({ error: 'authorization_pending' }, { status: 400 }) : Response.json(claims({ sub: 'ms-1', name: 'Jan Kowalski' }));
  }
  if (to === 'https://oauth2.googleapis.com/token') return Response.json(claims({ sub: form.get('code'), name: form.get('code') }));
  if (to === 'https://github.com/login/oauth/access_token') return Response.json({ access_token: form.get('code') });
  if (to === 'https://api.github.com/user') {
    const who = init.headers.Authorization.slice(7);
    return Response.json({ id: who, login: who });
  }
  throw new Error(`not made up: ${to}`);
};
const both = { clientId: 'id', clientSecret: 'secret' };
const app = createApp({
  dbFile: join(mkdtempSync(join(here, 'build/social-')), 'social.db'), publicUrl: url, allowDevLogin: true, loginsPerMinute: 1000, adminHandles: ['Szef'],
  oauth: { discord: both, microsoft: both, google: both, github: both }, fetchImpl,
});
await new Promise((ok) => app.server.listen(port, '127.0.0.1', ok));

// `serve` keeps the server on, for a look on the emulator
if (process.argv[2] === 'serve') console.log(`${url} (http://10.0.2.2:${port})`);
else {
  const runner = process.env.GRADLE ?? (existsSync(join(here, '../g.sh')) ? '../g.sh' : './gradlew');
  const code = await new Promise((ok) => spawn(process.env.SHELL ?? 'bash', [runner, 'testDebugUnitTest', '--rerun', '--tests', 'LoginsLiveTest'], { cwd: here, env: { ...process.env, SLASH_LOGINS: url }, stdio: 'inherit' }).on('exit', ok));
  console.log(code === 0 ? 'OK' : `failed (${code})`);
  process.exit(code ?? 1);
}
