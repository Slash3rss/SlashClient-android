# Third-party parts of SlashClient for Android

These parts are not SlashClient's own. They keep their own licences, whatever [LICENSE.md](LICENSE.md) says about the rest.
The licence texts are in the app (Settings → Licences); `tools/assets.mjs` takes them from the sources themselves.

| Part | Where | Licence |
|---|---|---|
| SDL 3 | `libSDL3.so`, and `app/src/main/java/org/libsdl` with changes marked "SlashClient" | Zlib |
| LWJGL 3.4.3, 3.4.1 and 3.3.3 | `liblwjgl*.so`; `lwjgl2.jar` holds classes of 3.3.3 with ours from `lwjgl2/` added | BSD-3-Clause |
| libffi | inside `liblwjgl.so`; `native/ffi/fficonfig.h` | MIT |
| SPIRV-Cross | `libspirv-cross.so` | Apache-2.0 |
| shaderc, with glslang and SPIRV-Tools | `libshaderc.so` | Apache-2.0, BSD-3-Clause and others |
| Mesa 25.1.9 | `libvulkan_freedreno.so` (Turnip) and `libslashgl.so` (Zink), changed by `native/gl/mesa.patch` | MIT |
| libadrenotools | `libadrenotools.so`, `libhook_impl.so`, `libmain_hook.so` | BSD-2-Clause |
| FreeType | `libfreetype.so` | FTL |
| zlib 1.3.1 | `libslashz.so` | Zlib |
| OpenAL Soft | `libopenal.so`, a separate library that can be replaced | LGPL-2.0-or-later |
| JNA 5.17.0 | `libjnidispatch.so` | Apache-2.0 or LGPL-2.1-or-later |
| OpenJDK 25 and 8 for Android | `jre.zip`, `jre8.zip`; `native/jdk/jni.h` | GPL-2.0 with the Classpath exception |
| AndroidX, Jetpack Compose, Kotlin | the app | Apache-2.0 |
| Fabric Loader, Fabric API | downloaded by the phone | Apache-2.0 |
| Outfit | `app/src/main/res/font/outfit_*.ttf` | OFL-1.1 |
| Font Awesome Free | `app/src/main/res/font/icons.ttf`, `brands.ttf` | OFL-1.1 |
| Gradle Wrapper | `gradle/`, `gradlew` | Apache-2.0 |

The mod inside `hud.zip` comes from [Slash3rss/SlashClient](https://github.com/Slash3rss/SlashClient), with its own
[list](https://github.com/Slash3rss/SlashClient/blob/main/THIRD-PARTY.md).

## Sources

`tools/fetch-sources.sh` downloads the exact source of every library built here. Parts whose licence asks for the source:

- **OpenAL Soft**: https://github.com/kcat/openal-soft/tree/dc7d7054a5b4f3bec1dc23a42fd616a0847af948, built unchanged by `native/build.sh`
- **OpenJDK**: built by AngelAuraMC, shipped without some files (`tools/assets.mjs`); its build scripts and patches:
  https://github.com/AngelAuraMC/angelauramc-openjdk-build

## Game pictures

`app/src/main/res/drawable-nodpi/block_*.png` and `grass.png` show blocks of Minecraft, © Mojang AB. They are not under
SlashClient's licence. Minecraft is a trademark of Microsoft; other names and logos belong to their owners.
The game's own files are not here: the phone downloads them from Mojang.
