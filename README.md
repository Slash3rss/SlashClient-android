# SlashClient na Androida (próba)

Własna aplikacja, która uruchamia Minecraft Java 26.3 z Fabric i modem SlashClient: Java 25, SDL3 i Vulkan, bez kodu
z innych launcherów. To próba: nie ma logowania, pobierania gry ani ekranów launchera, a sterowanie jest prowizoryczne.

## Uruchomienie

1. NDK 30.0.16248370 w `D:\Android\Sdk`, JDK 21 w `JAVA_HOME`
2. `bash tools/fetch-sources.sh`
3. `bash native/build.sh arm64-v8a` (emulator: `x86_64`)
4. `node tools/fetch-game.mjs downloads/game <slashclient-hud-26.3.jar>`
5. `./gradlew assembleDebug`
6. `bash tools/run.sh <numer z adb devices> --files` (bez `--files`: sama aplikacja)

Emulator nie ma rozszerzenia Vulkana, którego wymaga gra: `bash tools/emulator-layer/build.sh <numer>` przed krokiem 5.

## Jak to działa

- `native/game.cpp` – uruchamia Javę gry w procesie aplikacji, w wątku SDL
- `native/vulkan.cpp` – prostuje obrócony obraz i podstawia nowe okno po powrocie do gry
- `native/aligned.h` – Android odmawia pamięci z wyrównaniem poniżej 8 bajtów
- `TouchControls.java` – sterowanie próbne

## Cudze części i ich licencje

| Część | Licencja |
|---|---|
| SDL3 (także `app/src/main/java/org/libsdl`, ze zmianami oznaczonymi „SlashClient”) | zlib |
| LWJGL 3.4.3 | BSD-3-Clause |
| libffi, SPIRV-Cross, shaderc | MIT, Apache-2.0, Apache-2.0 |
| FreeType | FTL |
| OpenAL Soft | LGPL-2.0 (osobna biblioteka, da się podmienić) |
| JNA | Apache-2.0 / LGPL-2.1 |
| OpenJDK 25 na Androida (AngelAuraMC/angelauramc-openjdk-build) | GPL-2.0 z wyjątkiem Classpath |

Przed udostępnieniem komukolwiek: teksty tych licencji w aplikacji i źródła Javy oraz OpenAL Soft do pobrania.
Plików Minecrafta nie dołączamy, launcher ma je pobierać od Mojanga.
