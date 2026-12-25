// Prepares what the app carries inside: node tools/assets.mjs <arm64-v8a|x86_64> <folder with slashclient-hud-*.jar>
// build/assets/common/versions/<game version>: the list of its files (all pinned by hash; sounds and the like through the hash of Mojang's own index,
// which the phone downloads) and of the parts of our mod, which lie in hud.zip once for all versions; next to it licences. mod/: the same lists for every slashclient-hud-<neoforge|forge>-<version>.jar in the folder. build/assets/<abi>: Java.
import fs from 'node:fs'; import path from 'node:path'; import crypto from 'node:crypto'; import { execFileSync } from 'node:child_process';
const [abi, mods] = process.argv.slice(2), LOADER = '0.20.1';
// the version -> its Fabric API. Those before 26.3 want GLFW instead of SDL.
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
const JDK = `${process.env.JAVA_HOME_25_X64 ?? 'C:/Program Files/Eclipse Adoptium/jdk-25.0.1.8-hotspot'}/bin`, run = (c, ...a) => execFileSync(c, a, { stdio: ['ignore', 'pipe', 'inherit'], maxBuffer: 1e9 });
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
const dir = unpack(MC, `${vo}/hud.txt`);
if (dir) {
  // other versions of the game that this build of the mod says it runs in: the phone puts it there too
  const l = JSON.parse(fs.readFileSync(`${vo}/launch.json`, 'utf8')); l.mod = JSON.parse(fs.readFileSync(`${dir}/fabric.mod.json`, 'utf8')).depends.minecraft
    .replace('>=1.21.9 ', '>=1.21.10 '); // it says so, but Fabric API for 1.21.9 has no WorldRenderEvents and the game stops at the start
  fs.writeFileSync(`${vo}/launch.json`, JSON.stringify(l));
} else console.log(`${MC}: no slashclient-hud-${MC}.jar, the game will start without our mod`);
console.log(MC, files.size, 'files');
}
// a build of our mod into parts: where it was unpacked, null when there is none
function unpack(name, list) {
  const jar = path.resolve(mods, `slashclient-hud-${name}.jar`), dir = `${parts}/${name}`;
  if (!fs.existsSync(jar)) return null;
  fs.mkdirSync(dir);
  execFileSync(`${JDK}/jar`, ['xf', jar], { cwd: dir });
  fs.writeFileSync(list, fs.readdirSync(dir, { recursive: true, withFileTypes: true }).filter((f) => f.isFile()).map((f) => {
    const file = path.join(f.parentPath, f.name), sha = crypto.createHash('sha1').update(fs.readFileSync(file)).digest('hex');
    fs.copyFileSync(file, `${parts}/all/${sha}`);
    return `${sha} ${path.relative(dir, file).replaceAll('\\', '/')}`;
  }).join('\n'));
  return dir;
}
// "[26.2,26.3)" of a mods.toml as the phone reads versions (Mojang.within): ">=26.2 <26.3"
function range(text) {
  const one = /^\[([\d.]+)\]$/.exec(text), two = /^\[([\d.]+),([\d.]*)([)\]])$/.exec(text);
  if (one) return `~${one[1]}`;
  if (!two) throw new Error(`versions of the game "${text}"`);
  return `>=${two[1]}` + (two[2] ? ` ${two[3] === ']' ? '<=' : '<'}${two[2]}` : '');
}
// NeoForge's numbers follow the game: "[21.7.25-beta,21.9)" is 1.21.7 up to 1.21.9, "[26.1.0.19-beta,26.2)" is 26.1 up to 26.2
function neoGame(text) {
  const [, from, to] = /^\[([\d.]+)(?:-\w+)?,([\d.]+)\)$/.exec(text) ?? [];
  if (!from) throw new Error(`versions of NeoForge "${text}"`);
  const game = (v) => { const [a, b, c = '0'] = v.split('.'); return (+a < 26 ? `1.${a}.${b}` : `${a}.${b}.${c}`).replace(/\.0$/, ''); };
  return `[${game(from)},${game(to)})`;
}
fs.rmSync(`${out}/mod`, { recursive: true, force: true }); fs.mkdirSync(`${out}/mod`);
const builds = {};
for (const f of fs.readdirSync(mods)) {
  const [, loader, version] = /^slashclient-hud-(neoforge|forge)-([\d.]+)\.jar$/.exec(f) ?? [];
  if (!loader) continue;
  const dir = unpack(`${loader}-${version}`, `${out}/mod/${loader}-${version}.txt`);
  const toml = ['neoforge.mods.toml', 'mods.toml'].map((n) => `${dir}/META-INF/${n}`).find((n) => fs.existsSync(n));
  const asks = (id) => fs.readFileSync(toml, 'utf8').split('[[').filter((b) => b.startsWith('dependencies.')).find((b) => new RegExp(`modId\\s*=\\s*"${id}"`).test(b))?.match(/versionRange\s*=\s*"([^"]+)"/)[1];
  // the oldest loader it starts with; with an older one the game would stop at an error
  (builds[loader] ??= {})[version] = { game: range(asks('minecraft') ?? neoGame(asks('neoforge'))), loader: /^\[([^,)]+)/.exec(asks(loader))[1] };
}
fs.writeFileSync(`${out}/mod/builds.json`, JSON.stringify(builds));
console.log('our mod for other loaders:', builds);
run(`${JDK}/jar`, 'cfM', `${out}/hud.zip`, '-C', `${parts}/all`, '.');
console.log('hud.zip', fs.statSync(`${out}/hud.zip`).size >> 20, 'MB');
fs.mkdirSync('build/boot', { recursive: true });
run(`${JDK}/javac`, '--release', '25', '-d', 'build/boot', 'boot/pl/slashclient/boot/Main.java');
run(`${JDK}/jar`, 'cf', `${out}/boot.jar`, '-C', 'build/boot', 'pl', '-C', 'boot', 'META-INF');
fs.mkdirSync('build/boot8', { recursive: true });
run(`${JDK}/javac`, '--release', '8', '-Xlint:-options', '-d', 'build/boot8', 'boot8/pl/slashclient/boot/Main.java');
run(`${JDK}/jar`, 'cf', `${out}/boot8.jar`, '-C', 'build/boot8', 'pl');
// LWJGL 2 for games before 1.13: classes of ours, and those of LWJGL 3 with what only LWJGL 2 had added at their end
const L2 = 'build/lwjgl2', maven3 = (m, end = '') => `https://repo1.maven.org/maven2/org/lwjgl/${m}/3.3.3/${m}-3.3.3${end}.jar`;
fs.rmSync(L2, { recursive: true, force: true }); fs.mkdirSync(`${L2}/classes`, { recursive: true });
const jars = ['lwjgl', 'lwjgl-glfw', 'lwjgl-opengl', 'lwjgl-openal'];
for (const m of jars) fs.writeFileSync(`${L2}/${m}.jar`, await bytes(maven3(m)));
fs.writeFileSync(`${L2}/jsr305.jar`, await bytes('https://repo1.maven.org/maven2/com/google/code/findbugs/jsr305/3.0.2/jsr305-3.0.2.jar'));
const sources = [];
for (const [m, names] of [['opengl', ['GL11', 'GL15', 'GL20', 'GL21', 'ARBShaderObjects', 'ARBOcclusionQuery']], ['openal', ['AL', 'AL10']]]) {
  fs.writeFileSync(`${L2}/${m}-sources.jar`, await bytes(maven3(`lwjgl-${m}`, '-sources')));
  for (const n of names) {
    const p = `org/lwjgl/${m}/${n}.java`;
    run(`${JDK}/jar`, '--extract', '--file', `${L2}/${m}-sources.jar`, '--dir', L2, p);
    let s = fs.readFileSync(`${L2}/${p}`, 'utf8').replace(/ {4}static void destroy\(\) \{[^}]*\}/, '');
    s = `${s.slice(0, s.lastIndexOf('}'))}\n    // ---- of SlashClient, not of LWJGL\n\n${fs.readFileSync(`lwjgl2/more/${n}.java`, 'utf8')}}\n`;
    fs.writeFileSync(`${L2}/${p}`, s); sources.push(`${L2}/${p}`);
  }
}
for (const f of fs.readdirSync('lwjgl2/new', { recursive: true })) if (f.endsWith('.java')) sources.push(path.join('lwjgl2/new', f));
run(`${JDK}/javac`, '--release', '8', '-Xlint:-options', '-nowarn', '-encoding', 'UTF-8', '-cp', [...jars, 'jsr305'].map((j) => `${L2}/${j}.jar`).join(path.delimiter), '-d', `${L2}/classes`, ...sources);
run(`${JDK}/jar`, 'cf', `${out}/lwjgl2.jar`, '-C', `${L2}/classes`, '.');
fs.mkdirSync(`${L2}/desktop`);
run(`${JDK}/javac`, '-nowarn', '-Xlint:-removal', '--patch-module', 'java.desktop=lwjgl2/desktop', '-d', `${L2}/desktop`, 'lwjgl2/desktop/java/applet/Applet.java');
run(`${JDK}/jar`, 'cf', `${out}/applet.jar`, '-C', `${L2}/desktop`, '.');
const T = 'third_party', lic = { 'SDL (zlib)': 'SDL/LICENSE.txt', 'LWJGL (BSD-3-Clause)': 'lwjgl3/LICENSE.md', 'OpenAL Soft (LGPL-2.0) · https://github.com/kcat/openal-soft': 'openal-soft/COPYING',
  'FreeType (FTL)': 'freetype/docs/FTL.TXT', 'libffi (MIT)': 'libffi/LICENSE', 'SPIRV-Cross (Apache-2.0)': 'SPIRV-Cross/LICENSE', 'shaderc (Apache-2.0)': 'shaderc/LICENSE', 'Mesa (MIT) · https://mesa3d.org': 'mesa/docs/license.rst',
  'libadrenotools (BSD-2-Clause)': 'libadrenotools/LICENSE', 'zlib (zlib)': 'zlib/LICENSE' };
let text = 'JNA (Apache-2.0) · https://github.com/java-native-access/jna\nFabric Loader, Fabric API (Apache-2.0) · https://fabricmc.net\nOutfit (OFL-1.1) · https://github.com/Outfitio/Outfit-Fonts\nFont Awesome Free (OFL-1.1, CC BY 4.0) · https://fontawesome.com\n\n';
for (const [n, f] of Object.entries(lic)) text += `=== ${n} ===\n\n${fs.readFileSync(`${T}/${f}`, 'utf8')}\n\n`;
const arch = abi === 'arm64-v8a' ? 'arm64' : 'x86_64', jre = `build/jre-${arch}`, dir = `build/assets/${abi}`;
if (!fs.existsSync(`${dir}/jre.zip`)) {
  fs.mkdirSync(jre, { recursive: true }); fs.mkdirSync(dir, { recursive: true });
  run('bash', '-c', `xz -dc downloads/jre25-android-${arch}.tar.xz | tar xf - -C ${jre} && cd ${jre} && rm -rf bin include jmods lib/ct.sym lib/src.zip`);
  run(`${JDK}/jar`, 'cfM', `${dir}/jre.zip`, '-C', jre, '.');
}
const jre8 = `build/jre8-${arch}`;
if (!fs.existsSync(`${dir}/jre8.zip`)) {
  fs.mkdirSync(jre8, { recursive: true });
  run('bash', '-c', `xz -dc downloads/jre8-android-${arch}.tar.xz | tar xf - -C ${jre8} --exclude=./man && cd ${jre8} && rm -rf bin lib/images lib/fonts lib/jfr lib/jfr.jar lib/fontconfig*`);
  run(`${JDK}/jar`, 'cfM', `${dir}/jre8.zip`, '-C', jre8, '.');
}
text += `=== OpenJDK 25 and 8 (GPL-2.0 with the Classpath exception) · https://github.com/AngelAuraMC/angelauramc-openjdk-build ===\n\n${fs.readFileSync(`${jre}/legal/java.base/LICENSE`, 'utf8')}`;
fs.writeFileSync(`${out}/licenses.txt`, text);
console.log(dir, fs.statSync(`${dir}/jre.zip`).size >> 20, 'MB');
