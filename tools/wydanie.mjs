// Makes the two files of an update for phones, to be added to a release on GitHub: node tools/wydanie.mjs [folder with the built APK]
// Before it: raise versionCode and versionName in app/build.gradle, then ./gradlew assembleRelease -Pabi=arm64-v8a.
// The launcher asks https://slashclient.pl/aktualizacje/latest-android.yml (Updates.kt); the server takes it from the newest release that has it.
import fs from 'node:fs'; import crypto from 'node:crypto';
const from = process.argv[2] ?? 'app/build/outputs/apk/release', out = 'build/wydanie';
const { elements: [{ versionCode, versionName, outputFile }] } = JSON.parse(fs.readFileSync(`${from}/output-metadata.json`, 'utf8'));
if (outputFile.includes('unsigned')) throw new Error('the APK is not signed: phones would refuse it');
const apk = fs.readFileSync(`${from}/${outputFile}`), name = `SlashClient-${versionName}-arm64.apk`;
fs.rmSync(out, { recursive: true, force: true }); fs.mkdirSync(out, { recursive: true });
fs.writeFileSync(`${out}/${name}`, apk);
fs.writeFileSync(`${out}/latest-android.yml`, `version: ${versionName}\nversionCode: ${versionCode}\npath: ${name}\nsize: ${apk.length}\nsha256: ${crypto.createHash('sha256').update(apk).digest('hex')}\n`);
console.log(fs.readFileSync(`${out}/latest-android.yml`, 'utf8'));
