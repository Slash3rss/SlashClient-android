// Friends and chat of the phone against the real server and the real chat code of the launcher on a PC, all on this machine.
//   node tools/znajomi.mjs           starts the server, plays the PC's side and runs SocialLiveTest, BridgeLiveTest and CommunityLiveTest
//   node --experimental-transform-types tools/znajomi.mjs vectors   writes app/src/test/resources/chat-vectors.json anew
// Needs Node 24 and the SlashClient repository: SLASHCLIENT=<folder>, by default next to this one.
import { spawn } from 'node:child_process';
import { existsSync, mkdtempSync, mkdirSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:net';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const here = resolve(dirname(fileURLToPath(import.meta.url)), '..');
let up = here;
while (!process.env.SLASHCLIENT && !existsSync(join(up, 'SlashClient/src/main/chatCrypto.ts')) && dirname(up) !== up) up = dirname(up);
const pc = process.env.SLASHCLIENT ?? join(up, 'SlashClient');
const load = (name) => import(pathToFileURL(join(pc, 'src/main', name)).href);
const C = await load('chatCrypto.ts');
const B = await load('chatBackup.ts');
const { parseGifText } = await import(pathToFileURL(join(pc, 'src/shared/gifMessage.ts')).href);

if (process.argv[2] === 'vectors') {
  const I = await load('chatImages.ts');
  const [ala, ola, other] = [C.newDeviceKey(), C.newDeviceKey(), C.newDeviceKey()];
  const pub = (k) => ({ device: k.device, pub: k.publicKey });
  const text = 'Zażółć gęślą jaźń 🎮 "a/b"\n</x>';
  const aad = 'u1|u2';
  const sealed = C.encrypt(text, ala, [pub(ola), pub(ala)], aad);
  const key = C.messageKey(sealed, ola, aad);
  const picture = Buffer.from('not really a jpeg');
  const image = I.sealImage(picture, 'image/jpeg', 640, 480);
  const passwords = ['krótkie1', 'zażółćgęśl', 'zażółćgęśl1', 'aaaaaaaaaaaaaaaa', 'Minecraft-123', 'pełne zdanie bez cyfr', 'abcdefghij', 'x'.repeat(257)];
  const file = join(here, 'app/src/test/resources/chat-vectors.json');
  writeFileSync(file, `${JSON.stringify({
    ala, ola, other, text, aad, sealed, key: key.toString('base64'), extra: C.rewrap(key, ala, pub(other), aad), fingerprint: C.fingerprint(ala.publicKey),
    imageText: I.keyText(image.key), blob: image.blob.toString('base64'), picture: picture.toString('base64'),
    password: 'Zażółć ﬁ 2026', account: 'u1', backup: await B.sealBackup(ala, 'Zażółć ﬁ 2026', 'u1'),
    passwords: Object.fromEntries(passwords.map((p) => [p, B.passwordProblem(p) ?? ''])),
  }, null, 1)}\n`);
  console.log(file);
  process.exit();
}

const { ChatKeys } = await load('chatKeys.ts');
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

/** A launcher on a PC, as far as the chat goes. */
async function launcher(name, withKey = true) {
  let token;
  const call = async (method, path, body) => {
    const r = await fetch(url + path, { method, headers: { 'X-SlashClient': 'app/1.0.0', 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) }, body: body && JSON.stringify(body) });
    const j = await r.json().catch(() => ({}));
    if (!r.ok) throw Object.assign(new Error(`${method} ${path}: ${j.error}`), { httpStatus: r.status });
    return j;
  };
  const res = await call('POST', '/v1/auth/dev', { name });
  token = res.token;
  const own = C.newDeviceKey();
  if (withKey) await call('POST', '/v1/keys', { device: own.device, pub: own.publicKey, name: `PC ${name}` });
  let shares = [];
  const senders = async (user) => { const k = await call('GET', `/v1/keys/${user}`); return new Set([...k.keys.map((d) => d.pub), ...(k.past ?? [])]); };
  const keys = new ChatKeys({ call, own: () => own, me: () => res.user.id, senders, shares: () => shares, saveShares: (l) => { shares = l; }, emit: () => {} });
  const say = async (to, text) => {
    const devices = [...(await call('GET', `/v1/keys/${to}`)).keys, ...(await call('GET', `/v1/keys/${res.user.id}`)).keys];
    return call('POST', `/v1/messages/${to}`, { text: C.encrypt(text, own, devices, `${res.user.id}|${to}`) });
  };
  return { id: res.user.id, call, own, keys, say, senders };
}

const ala = await launcher('Ala');
const ola = await launcher('Ola');
const old = await launcher('Stary', false);
for (const friend of [ola, old]) {
  await ala.call('POST', '/v1/friends/requests', { handle: friend === ola ? 'Ola' : 'Stary' });
  await friend.call('POST', `/v1/friends/requests/${ala.id}/accept`);
}
await ola.say(ala.id, 'przed telefonem 1');
await ala.say(ola.id, 'przed telefonem 2');
await ala.keys.refresh();
await ala.keys.setBackup('Haslo do proby 1');

// Ola answers what she can read and trusts; Ala's PC says yes to the phone that is named so
const done = new Set();
const turn = async () => {
  const people = await ola.call('GET', '/v1/friends');
  for (const p of people.incoming) await ola.call('POST', `/v1/friends/requests/${p.id}/accept`);
  for (const { id } of people.friends) {
    for (const m of (await ola.call('GET', `/v1/messages/${id}?limit=40`)).messages) {
      // a changed one is read again
      const version = `${m.id}/${m.editedAt ?? ''}`;
      if (m.from !== id || done.has(version)) continue;
      done.add(version);
      const got = C.isEncrypted(m.text) && ola.keys.openVerified(m.text, `${id}|${ola.id}`, id, await ola.senders(id));
      const gif = got && parseGifText(got.text);
      if (gif) await ola.say(id, `gif ${gif.id} ${gif.t}`);
      else if (got && got.text.startsWith('ping')) await ola.say(id, `${got.verified ? 'pong' : 'unverified'}${got.text.slice(4)}`);
    }
  }
  const { devices } = await ala.call('GET', '/v1/chat-keys');
  const d = devices.find((x) => x.name === 'share' && x.handover === 'pending');
  if (d) { await ala.keys.refresh(); await ala.keys.decide(d.device, true, C.fingerprint(d.pub)); }
};
let stop = false;
const loop = (async () => { while (!stop) { await turn().catch((e) => console.error('PC:', e.message)); await new Promise((r) => setTimeout(r, 400)); } })();

const runner = process.env.GRADLE ?? (existsSync(join(here, '../g.sh')) ? '../g.sh' : './gradlew');
const code = await new Promise((ok) => spawn(process.env.SHELL ?? 'bash', [runner, 'testDebugUnitTest', '--rerun', '--tests', 'SocialLiveTest', '--tests', 'BridgeLiveTest', '--tests', 'CommunityLiveTest'], { cwd: here, env: { ...process.env, SLASH_SERVER: url }, stdio: 'inherit' }).on('exit', ok));
stop = true;
await loop;
console.log(code === 0 ? 'OK' : `failed (${code})`);
process.exit(code ?? 1);
