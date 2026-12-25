# SlashClient na Androida

Launcher Minecraft Java (26.4.1, 26.4 i 26.3) na telefon z Fabric i modem SlashClient: logowanie Microsoft, pobieranie gry, sterowanie
dotykiem, światy i ustawienia. Java 25, SDL3 i Vulkan, bez kodu z innych launcherów. Opis:
`docs/superpowers/specs/2026-12-22-pierwsza-wersja-design.md`.

## Budowanie

Robi to też GitHub po każdej zmianie (`.github/workflows/build.yml`). U siebie:

1. NDK 30.0.16248370 w `D:\Android\Sdk`, JDK 21 w `JAVA_HOME`, JDK 25 do `tools/assets.mjs` (na Linuksie ścieżki w `ANDROID_NDK` i `JAVA_HOME_25_X64`)
2. `bash tools/fetch-sources.sh`
3. `bash native/build.sh arm64-v8a` (emulator: `x86_64`), potem `bash native/gl/build.sh arm64-v8a` – OpenGL dla starszych wersji gry
   i `tools/turnip.sh` (na Linuksie): `libvulkan_freedreno.so` do `app/src/main/jniLibs/arm64-v8a`
4. `node tools/assets.mjs arm64-v8a <folder z slashclient-hud-<wersja>.jar>` (z `hud/build-all.sh` launchera na PC: `hud/build/bundle`) – wersje gry są w `VERSIONS` na górze skryptu
5. `./gradlew testDebugUnitTest assembleDebug -Pabi=arm64-v8a`

Emulator: `bash tools/emulator-layer/build.sh <numer>` (brakujące rozszerzenie Vulkana), potem `bash tools/play.sh`
buduje, instaluje i dochodzi do menu gry. W wersji debug plik `files/test-offline` zastępuje logowanie kontem „Proba”.

Stały podpis: właściciel raz uruchamia `tools/klucz.ps1`. Klucz i hasło są tylko u niego (`D:\Klucze`,
`%USERPROFILE%\.gradle\gradle.properties`), a paczki arm64 podpisują się nim same.

## Wydanie

1. podnieś `versionCode` i `versionName` w `app/build.gradle`, dopisz notki `release-notes/v<versionName>.md`
2. commit, tag `v<versionName>`, push `master`, a gdy się zbuduje – tagu: GitHub buduje, podpisuje i robi wydanie z APK i `latest-android.yml`

Klucz do podpisu jest w sekretach środowiska `wydanie` w ustawieniach repozytorium. Właściciel wpisuje go raz, u siebie w PowerShellu
(drugie polecenie pyta o hasło):

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes('D:\Klucze\slashclient-upload.jks')) | gh secret set KEY_BASE64 --env wydanie -R Slash3rss/SlashClient-android
```

```powershell
gh secret set KEY_PASSWORD --env wydanie -R Slash3rss/SlashClient-android
```

## Jak to działa

- `MainActivity.kt` – ekrany launchera; `Account.kt` – logowanie (token szyfruje Android Keystore); `Install.kt` – pobieranie
- mod na NeoForge i Forge: `cd hud && ./gradlew bundle -Pmc=26.2 -Ploader=neoforge` w repozytorium launchera na PC. Każdy `slashclient-hud-neoforge-<wersja>.jar`
  i `slashclient-hud-forge-<wersja>.jar` trafia do launchera sam, a wersje gry i najstarszy pasujący loader czyta z jego `mods.toml`; ma leżeć w tym samym folderze co pozostałe jary (własna kopia, np. `build/mody`; nie w `dist/hud`, bo launcher na PC wziąłby „neoforge-26.2” za wersję gry)
- wersje z naszym modem są w `tools/assets.mjs` (`VERSIONS`, `FIXES`); wszystkie inne od 1.0 i snapshoty telefon przygotowuje sam
  z listy Mojanga (`Mojang.kt`, `lwjgl2/`). Java 25 uruchamia je wszystkie oprócz Forge przed 1.17, które dostaje Javę 8; szczegóły: `docs/starsze-wersje.md`
- mod leży w `hud.zip` raz dla wszystkich wersji, a telefon składa z niego jar (`Install.putHud`); wersja bez zbudowanego jara startuje bez moda
- `ProfilePack.kt` – profil w pliku `.mrpack`, wspólnym z launcherem na PC; `Crash.kt` – powód awarii z logu; `PlayTime.kt` – czas gry;
  `Storage.kt` – zajęte miejsce i nieużywane wersje gry
- `GameActivity.kt` – gra w osobnym procesie `:game`, bo Javę da się w procesie uruchomić tylko raz
- `TouchControls.kt` – przyciski, rozglądanie, klawiatura; `EditorActivity.kt` – ich układ
- `Social.kt` – konto SlashClient, znajomi i czat (z tego obiektu ma korzystać też gra); `ChatCrypto.kt` i `ChatKeys.kt` – szyfrowanie zgodne z launcherem na PC; `Friends.kt` – ich ekrany; `SocialNotes.kt` – powiadomienia
- próby czatu na lokalnym serwerze: `node tools/znajomi.mjs`; wersja debug łączy się z adresem z pliku `files/test-server` (np. `http://10.0.2.2:8811`)
- próby sklepu, kosmetyków, osiągnięć, zaproszeń i profili na koncie tak samo: `node tools/konto.mjs`
- próby logowania przez przeglądarkę (zmyślone Google, GitHub, Discord i Microsoft), linków i punktów w czacie: `node tools/logowanie.mjs`; `node tools/logowanie.mjs serve` zostawia ten serwer włączony dla emulatora
- `boot/` – startuje w Javie przed grą i zamienia adresy serwerów (SRV), których Android nie umie znaleźć
- `native/game.cpp` – uruchamia Javę w wątku SDL; `native/vulkan.cpp` – prostuje obraz i podstawia nowe okno po powrocie
- `Driver.kt` – telefony z Adreno, których sterownik nie zna Vulkana 1.2, rysują grę sterownikiem Turnip z naszej paczki; reszta używa swojego
- `native/gl/` – OpenGL dla wersji gry sprzed 26.3: Mesa (sterownik Zink) zamienia go na Vulkana telefonu, `slashgl.h` to jej interfejs;
  próba bez gry: `bash native/gl/test/run.sh x86_64 emulator-5590`
- `native/aligned.h` – Android odmawia pamięci z wyrównaniem poniżej 8 bajtów

## Licencja

[LICENSE.md](LICENSE.md): kod na GPL-3.0, nazwa, logo i grafiki SlashClient zastrzeżone. Cudze części: [THIRD-PARTY.md](THIRD-PARTY.md).
