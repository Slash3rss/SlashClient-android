// Prepares what the app carries inside: node tools/assets.mjs <arm64-v8a|x86_64> <folder with slashclient-hud-*.jar>
// build/assets/common/versions/<game version>: the list of its files (all pinned by hash) and our mod; next to it licences. build/assets/<abi>: Java.
import fs from 'node:fs'; import path from 'node:path'; import crypto from 'node:crypto'; import { execFileSync } from 'node:child_process';
const [abi, mods] = process.argv.slice(2), LOADER = '0.20.1';
// only versions that draw with Vulkan through SDL can run here; the version -> its Fabric API
const VERSIONS = { '26.4.1': '0.170.0+26.4.1', '26.4': '0.169.4+26.4', '26.3': '0.170.0+26.3' };
const JDK = 'C:/Program Files/Eclipse Adoptium/jdk-25.0.1.8-hotspot/bin', run = (c, ...a) => execFileSync(c, a, { stdio: ['ignore', 'pipe', 'inherit'], maxBuffer: 1e9 });
const out = 'build/assets/common'; fs.mkdirSync(out, { recursive: true });
const json = async (u) => { const r = await fetch(u); if (!r.ok) throw new Error(`${r.status} ${u}`); return r.json(); };
// a file whose size or hash its publisher does not list: fetched once here, so the phone can check it
const sized = async (url, sha) => { const r = await fetch(url); if (!r.ok) throw new Error(`${r.status} ${url}`); const b = Buffer.from(await r.arrayBuffer());
  const h = crypto.createHash('sha1').update(b).digest('hex'); if (sha && h !== sha) throw new Error(`bad hash ${url}`); return [h, b.length]; };
fs.rmSync(`${out}/versions`, { recursive: true, force: true });
for (const [MC, API] of Object.entries(VERSIONS)) {
const v = await json((await json('https://piston-meta.mojang.com/mc/game/version_manifest_v2.json')).versions.find((x) => x.id === MC).url);
const fab = await json(`https://meta.fabricmc.net/v2/versions/loader/${MC}/${LOADER}/profile/json`);
const files = new Map(), cp = ['client.jar'], add = (p, url, sha, size) => files.set(p, `${sha} ${size} ${p} ${url}`);
add('client.jar', v.downloads.client.url, v.downloads.client.sha1, v.downloads.client.size);
for (const l of v.libraries) {
  if (l.rules && !l.rules.some((r) => r.action === 'allow' && (!r.os || r.os.name === 'linux'))) continue;
  if (/natives-/.test(l.name)) continue; // our own Android natives replace these
  const a = l.downloads.artifact; cp.push(`libraries/${a.path}`); add(`libraries/${a.path}`, a.url, a.sha1, a.size);
}
for (const l of fab.libraries) {
  const [g, a, ver] = l.name.split(':'), p = `${g.replaceAll('.', '/')}/${a}/${ver}/${a}-${ver}.jar`;
  cp.push(`libraries/${p}`); add(`libraries/${p}`, l.url + p, ...(await sized(l.url + p, l.sha1)));
}
const apiUrl = `https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/${API}/fabric-api-${API}.jar`;
add(`mods/fabric-api-${API}.jar`, apiUrl, ...(await sized(apiUrl)));
add(`assets/indexes/${v.assetIndex.id}.json`, v.assetIndex.url, v.assetIndex.sha1, v.assetIndex.size);
for (const { hash, size } of Object.values((await json(v.assetIndex.url)).objects)) add(`assets/objects/${hash.slice(0, 2)}/${hash}`, `https://resources.download.minecraft.net/${hash.slice(0, 2)}/${hash}`, hash, size);
const vo = `${out}/versions/${MC}`; fs.mkdirSync(vo, { recursive: true });
fs.writeFileSync(`${vo}/files.txt`, [...files.values()].join('\n'));
fs.writeFileSync(`${vo}/launch.json`, JSON.stringify({ mainClass: fab.mainClass, classpath: [...new Set(cp)], assetIndex: v.assetIndex.id, version: MC }));
fs.copyFileSync(`${mods}/slashclient-hud-${MC}.jar`, `${vo}/slashclient-hud.jar`);
console.log(MC, files.size, 'files', [...files.values()].reduce((n, l) => n + Number(l.split(' ')[1]), 0) >> 20, 'MB');
}
fs.mkdirSync('build/boot', { recursive: true });
run(`${JDK}/javac`, '--release', '25', '-d', 'build/boot', 'boot/pl/slashclient/boot/Main.java');
run(`${JDK}/jar`, 'cf', `${out}/boot.jar`, '-C', 'build/boot', 'pl', '-C', 'boot', 'META-INF');
const T = 'third_party', lic = { 'SDL (zlib)': 'SDL/LICENSE.txt', 'LWJGL (BSD-3-Clause)': 'lwjgl3/LICENSE.md', 'OpenAL Soft (LGPL-2.0) · https://github.com/kcat/openal-soft': 'openal-soft/COPYING',
  'FreeType (FTL)': 'freetype/docs/FTL.TXT', 'libffi (MIT)': 'libffi/LICENSE', 'SPIRV-Cross (Apache-2.0)': 'SPIRV-Cross/LICENSE', 'shaderc (Apache-2.0)': 'shaderc/LICENSE', 'Mesa (MIT) · https://mesa3d.org': 'mesa/licenses/MIT' };
let text = 'JNA (Apache-2.0) · https://github.com/java-native-access/jna\nFabric Loader, Fabric API (Apache-2.0) · https://fabricmc.net\nOutfit (OFL-1.1) · https://github.com/Outfitio/Outfit-Fonts\nFont Awesome Free (OFL-1.1, CC BY 4.0) · https://fontawesome.com\n\n';
for (const [n, f] of Object.entries(lic)) text += `=== ${n} ===\n\n${fs.readFileSync(`${T}/${f}`, 'utf8')}\n\n`;
const arch = abi === 'arm64-v8a' ? 'arm64' : 'x86_64', jre = `build/jre-${arch}`, dir = `build/assets/${abi}`;
if (!fs.existsSync(`${dir}/jre.zip`)) {
  fs.mkdirSync(jre, { recursive: true }); fs.mkdirSync(dir, { recursive: true });
  run('bash', '-c', `xz -dc downloads/jre25-android-${arch}.tar.xz | tar xf - -C ${jre} && cd ${jre} && rm -rf bin include jmods lib/ct.sym lib/src.zip`);
  run(`${JDK}/jar`, 'cfM', `${dir}/jre.zip`, '-C', jre, '.');
}
text += `=== OpenJDK 25 (GPL-2.0 with the Classpath exception) · https://github.com/AngelAuraMC/angelauramc-openjdk-build ===\n\n${fs.readFileSync(`${jre}/legal/java.base/LICENSE`, 'utf8')}`;
fs.writeFileSync(`${out}/licenses.txt`, text);
console.log(dir, fs.statSync(`${dir}/jre.zip`).size >> 20, 'MB');
