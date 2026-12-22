// Downloads Minecraft + Fabric + our mod into one folder laid out for the phone. node tools/fetch-game.mjs <out> <mod jar>
import fs from 'node:fs'; import path from 'node:path'; import crypto from 'node:crypto';
const [out, mod] = process.argv.slice(2), MC = '26.3', LOADER = '0.20.1', API = '0.170.0+26.3';
const json = async (u) => { const r = await fetch(u); if (!r.ok) throw new Error(`${r.status} ${u}`); return r.json(); };
const sha1 = (b) => crypto.createHash('sha1').update(b).digest('hex');
async function get(url, file, sha) {
  if (fs.existsSync(file) && (!sha || sha1(fs.readFileSync(file)) === sha)) return;
  const r = await fetch(url); if (!r.ok) throw new Error(`${r.status} ${url}`);
  const b = Buffer.from(await r.arrayBuffer());
  if (sha && sha1(b) !== sha) throw new Error(`bad hash ${url}`);
  fs.mkdirSync(path.dirname(file), { recursive: true }); fs.writeFileSync(file, b);
}
async function all(jobs) { await Promise.all(Array.from({ length: 32 }, async () => { while (jobs.length) await get(...jobs.pop()); })); }
const v = await json((await json('https://piston-meta.mojang.com/mc/game/version_manifest_v2.json')).versions.find((x) => x.id === MC).url);
const fab = await json(`https://meta.fabricmc.net/v2/versions/loader/${MC}/${LOADER}/profile/json`);
const cp = ['client.jar'], jobs = [[v.downloads.client.url, `${out}/client.jar`, v.downloads.client.sha1]];
for (const l of v.libraries) {
  if (l.rules && !l.rules.some((r) => r.action === 'allow' && (!r.os || r.os.name === 'linux'))) continue;
  if (/natives-/.test(l.name)) continue; // our own Android natives replace these
  const a = l.downloads.artifact; cp.push(`libraries/${a.path}`); jobs.push([a.url, `${out}/libraries/${a.path}`, a.sha1]);
}
for (const l of fab.libraries) {
  const [g, a, ver] = l.name.split(':'), p = `${g.replaceAll('.', '/')}/${a}/${ver}/${a}-${ver}.jar`;
  cp.push(`libraries/${p}`); jobs.push([l.url + p, `${out}/libraries/${p}`, l.sha1]);
}
const idx = await json(v.assetIndex.url); fs.mkdirSync(`${out}/assets/indexes`, { recursive: true });
fs.writeFileSync(`${out}/assets/indexes/${v.assetIndex.id}.json`, JSON.stringify(idx));
for (const { hash } of Object.values(idx.objects)) jobs.push([`https://resources.download.minecraft.net/${hash.slice(0, 2)}/${hash}`, `${out}/assets/objects/${hash.slice(0, 2)}/${hash}`, hash]);
jobs.push([`https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/${API}/fabric-api-${API}.jar`, `${out}/mods/fabric-api-${API}.jar`]);
console.log(jobs.length, 'files'); await all(jobs);
fs.copyFileSync(mod, `${out}/mods/${path.basename(mod)}`);
fs.writeFileSync(`${out}/launch.json`, JSON.stringify({ mainClass: fab.mainClass, classpath: [...new Set(cp)], jvm: fab.arguments?.jvm ?? [], assetIndex: v.assetIndex.id, version: MC, mcJvm: v.arguments.jvm, mcGame: v.arguments.game }, null, 1));
