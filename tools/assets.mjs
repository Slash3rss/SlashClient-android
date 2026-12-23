// Prepares what the app carries inside: node tools/assets.mjs <arm64-v8a|x86_64> <folder with slashclient-hud-*.jar>
// build/assets/common/versions/<game version>: the list of its files (all pinned by hash; sounds and the like through the hash of Mojang's own index,
// which the phone downloads) and of the parts of our mod, which lie in hud.zip once for all versions; next to it licences. build/assets/<abi>: Java.
import fs from 'node:fs'; import path from 'node:path'; import crypto from 'node:crypto'; import { execFileSync } from 'node:child_process';
const [abi, mods] = process.argv.slice(2), LOADER = '0.20.1';
// the version -> its Fabric API. Those before 26.3 want GLFW instead of SDL; the launcher shows them only with Install.OLDER on.
const VERSIONS = { '26.4.1': '0.170.0+26.4.1', '26.4': '0.169.4+26.4', '26.3': '0.170.0+26.3',
  '26.2': '0.161.0+26.2', '26.1.2': '0.155.3+26.1.2', '1.21.11': '0.141.6+1.21.11', '1.21.10': '0.138.4+1.21.10', '1.21.8': '0.136.1+1.21.8', '1.21.5': '0.128.2+1.21.5',
  '1.21.4': '0.119.4+1.21.4', '1.21.1': '0.116.17+1.21.1', '1.20.6': '0.100.8+1.20.6', '1.20.4': '0.97.3+1.20.4', '1.20.1': '0.92.12+1.20.1' };
// What older versions get instead of the libraries Mojang lists, so that they fit our Android natives: "group:artifact" -> version on Maven Central
// (one that Mojang does not list is added), Java's options and the game's own. The first row with `from` <= version <= `to` counts; newer versions need none.
// Their window and OpenGL are in libglfw.so; slash.lwjgl names the older LWJGL natives, which the boot jar puts in place (docs/starsze-wersje.md).
const GLFW = '-Dorg.lwjgl.opengl.libname=libglfw.so';
const FIXES = [
  // this one can draw with Vulkan too, only in a GLFW window; the setting in options.txt is reset when the file has no version, as ours at the first start
  { from: '26.2', to: '26.2', libraries: {}, jvm: [GLFW, '-Dslash.lwjgl=341'], game: ['--graphicsBackend', 'vulkan'] },
  { from: '26.1', to: '26.1.2', libraries: {}, jvm: [GLFW], game: [] },
  // libjnidispatch.so is from JNA 5.17 and refuses the Java part of 5.13 and older
  { from: '1.20.1', to: '1.21.11', libraries: { 'net.java.dev.jna:jna': '5.17.0', 'net.java.dev.jna:jna-platform': '5.17.0' }, jvm: [GLFW, '-Dslash.lwjgl=333'], game: [] },
];
const older = (a, b) => { const [x, y] = [a, b].map((v) => v.split('.').map(Number)); for (let i = 0; i < 3; i++) if ((x[i] ?? 0) !== (y[i] ?? 0)) return (x[i] ?? 0) < (y[i] ?? 0); return false; };
const JDK = 'C:/Program Files/Eclipse Adoptium/jdk-25.0.1.8-hotspot/bin', run = (c, ...a) => execFileSync(c, a, { stdio: ['ignore', 'pipe', 'inherit'], maxBuffer: 1e9 });
const out = 'build/assets/common'; fs.mkdirSync(out, { recursive: true });
const json = async (u) => { const r = await fetch(u); if (!r.ok) throw new Error(`${r.status} ${u}`); return r.json(); };
const bytes = async (u) => { const r = await fetch(u); if (!r.ok) throw new Error(`${r.status} ${u}`); return Buffer.from(await r.arrayBuffer()); };
// a file whose size its publisher does not list: fetched once here and checked with the hash beside it, so the phone can check it
const sized = async (url, sha) => { sha ??= (await bytes(`${url}.sha1`)).toString().trim().slice(0, 40); const b = await bytes(url);
  const h = crypto.createHash('sha1').update(b).digest('hex'); if (h !== sha) throw new Error(`bad hash ${url}`); return [h, b.length]; };
fs.rmSync(`${out}/versions`, { recursive: true, force: true });
const manifest = await json('https://piston-meta.mojang.com/mc/game/version_manifest_v2.json'), parts = 'build/hud-parts';
fs.rmSync(parts, { recursive: true, force: true }); fs.mkdirSync(`${parts}/all`, { recursive: true });
for (const [MC, API] of Object.entries(VERSIONS)) {
const v = await json(manifest.versions.find((x) => x.id === MC).url);
const fab = await json(`https://meta.fabricmc.net/v2/versions/loader/${MC}/${LOADER}/profile/json`);
const files = new Map(), cp = ['client.jar'], add = (p, url, sha, size) => files.set(p, `${sha} ${size} ${p} ${url}`);
add('client.jar', v.downloads.client.url, v.downloads.client.sha1, v.downloads.client.size);
const fix = FIXES.find((f) => !older(MC, f.from) && !older(f.to, MC)) ?? { libraries: {}, jvm: [], game: [] };
const maven = (g, a, ver) => `${g.replaceAll('.', '/')}/${a}/${ver}/${a}-${ver}.jar`;
// Fabric does not start with two copies of a library, so of those that both list only its own stays
const swapped = new Set([...fab.libraries.map((l) => l.name.split(':').slice(0, 2).join(':')), ...Object.keys(fix.libraries)]);
for (const l of v.libraries) {
  if (l.rules && !l.rules.some((r) => r.action === 'allow' && (!r.os || r.os.name === 'linux'))) continue;
  // our own Android natives replace these; Netty's hold nothing but libraries for a desktop Linux and it does without
  if (/natives-|:linux-/.test(l.name) || swapped.has(l.name.split(':').slice(0, 2).join(':'))) continue;
  const a = l.downloads.artifact; cp.push(`libraries/${a.path}`); add(`libraries/${a.path}`, a.url, a.sha1, a.size);
}
for (const [name, ver] of Object.entries(fix.libraries)) {
  const p = maven(...name.split(':'), ver), url = `https://repo1.maven.org/maven2/${p}`;
  cp.push(`libraries/${p}`); add(`libraries/${p}`, url, ...(await sized(url)));
}
for (const l of fab.libraries) {
  const p = maven(...l.name.split(':'));
  cp.push(`libraries/${p}`); add(`libraries/${p}`, l.url + p, ...(await sized(l.url + p, l.sha1)));
}
const apiUrl = `https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/${API}/fabric-api-${API}.jar`;
add(`mods/fabric-api-${API}.jar`, apiUrl, ...(await sized(apiUrl)));
add(`assets/indexes/${v.assetIndex.id}.json`, v.assetIndex.url, v.assetIndex.sha1, v.assetIndex.size);
const vo = `${out}/versions/${MC}`; fs.mkdirSync(vo, { recursive: true });
fs.writeFileSync(`${vo}/files.txt`, [...files.values()].join('\n'));
fs.writeFileSync(`${vo}/launch.json`, JSON.stringify({ mainClass: fab.mainClass, classpath: [...new Set(cp)], assetIndex: v.assetIndex.id, version: MC, jvm: fix.jvm, game: fix.game }));
const jar = path.resolve(mods, `slashclient-hud-${MC}.jar`), dir = `${parts}/${MC}`;
if (fs.existsSync(jar)) {
  fs.mkdirSync(dir);
  execFileSync(`${JDK}/jar`, ['xf', jar], { cwd: dir });
  fs.writeFileSync(`${vo}/hud.txt`, fs.readdirSync(dir, { recursive: true, withFileTypes: true }).filter((f) => f.isFile()).map((f) => {
    const file = path.join(f.parentPath, f.name), sha = crypto.createHash('sha1').update(fs.readFileSync(file)).digest('hex');
    fs.copyFileSync(file, `${parts}/all/${sha}`);
    return `${sha} ${path.relative(dir, file).replaceAll('\\', '/')}`;
  }).join('\n'));
} else console.log(`${MC}: no ${jar}, the game will start without our mod`);
console.log(MC, files.size, 'files');
}
run(`${JDK}/jar`, 'cfM', `${out}/hud.zip`, '-C', `${parts}/all`, '.');
console.log('hud.zip', fs.statSync(`${out}/hud.zip`).size >> 20, 'MB');
fs.mkdirSync('build/boot', { recursive: true });
run(`${JDK}/javac`, '--release', '25', '-d', 'build/boot', 'boot/pl/slashclient/boot/Main.java');
run(`${JDK}/jar`, 'cf', `${out}/boot.jar`, '-C', 'build/boot', 'pl', '-C', 'boot', 'META-INF');
const T = 'third_party', lic = { 'SDL (zlib)': 'SDL/LICENSE.txt', 'LWJGL (BSD-3-Clause)': 'lwjgl3/LICENSE.md', 'OpenAL Soft (LGPL-2.0) · https://github.com/kcat/openal-soft': 'openal-soft/COPYING',
  'FreeType (FTL)': 'freetype/docs/FTL.TXT', 'libffi (MIT)': 'libffi/LICENSE', 'SPIRV-Cross (Apache-2.0)': 'SPIRV-Cross/LICENSE', 'shaderc (Apache-2.0)': 'shaderc/LICENSE', 'Mesa (MIT) · https://mesa3d.org': 'mesa/docs/license.rst',
  'libadrenotools (BSD-2-Clause)': 'libadrenotools/LICENSE' };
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
