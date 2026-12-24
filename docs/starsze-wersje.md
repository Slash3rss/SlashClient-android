# Starsze wersje gry (1.20.1–26.2): okno, sterowanie i LWJGL

Od 26.3 gra otwiera okno przez SDL i rysuje Vulkanem. Starsze wersje używają GLFW i (oprócz 26.2) OpenGL.
Dane pochodzą z oficjalnych plików wersji Mojanga i z klas w `client.jar` (`javap`).

## Czego chce która wersja

| Wersja | Java | LWJGL | Moduły LWJGL | Okno | Obraz |
|---|---|---|---|---|---|
| 26.3 (dla porównania) | 25 | 3.4.3 | sdl, vulkan, vma, shaderc, spvc, stb, freetype, openal, opengl, jemalloc | SDL3 | Vulkan |
| 26.2 | 25 | 3.4.1 | glfw, vulkan, vma, shaderc, spvc, stb, freetype, openal, opengl, tinyfd, jemalloc | GLFW | Vulkan albo OpenGL 3.3 core |
| 26.1.2 | 25 | 3.4.1 | glfw, opengl, stb, freetype, openal, tinyfd, jemalloc | GLFW | OpenGL 3.3 core |
| 1.21.11 | 21 | 3.3.3 | jak 26.1.2 | GLFW | OpenGL 3.3 core |
| 1.21.4 | 21 | 3.3.3 | jak 26.1.2 | GLFW | OpenGL 3.2 core |
| 1.21.1 | 21 | 3.3.3 | jak 26.1.2 | GLFW | OpenGL 3.2 core |
| 1.20.1 | 17 | 3.3.1 | jak 26.1.2, bez freetype | GLFW | OpenGL 3.2 core |

Wersje pomiędzy: 1.20.4 ma LWJGL 3.3.2, a 1.20.6, 1.21.5, 1.21.8 i 1.21.10 mają 3.3.3.
Kontekst OpenGL jest zawsze „core, forward compatible”. Java 25 uruchamia wszystkie te LWJGL.

## Funkcje GLFW

LWJGL przy starcie szuka **wszystkich** funkcji GLFW, więc `libglfw.so` (`native/glfw/glfw.cpp`) ma cały zestaw GLFW 3.4
razem z dodatkami Mojanga z 26.x (`Preedit…`, `IME…`). Gra naprawdę woła:

- wszystkie: okno i jego rozmiar, `glfwPollEvents`, klawisze, znaki, mysz, kółko, schowek, monitor i jego tryby, ikona, czas, błędy;
- do 1.21.11: `glfwSetCharModsCallback`, `glfwWaitEventsTimeout`; od 1.21.11: `glfwCreateStandardCursor`, `glfwSetCursor`;
- 26.x: `glfwInitHint`, `glfwPlatformSupported`, `glfwSetCharCallback`, `glfwSetPreeditCallback`, `glfwSetIMEStatusCallback`,
  `glfwGetInputMode`;
- 26.2: `glfwVulkanSupported`, `glfwGetRequiredInstanceExtensions`, `glfwGetPhysicalDevicePresentationSupport`, `glfwCreateWindowSurface`.

Bez obsługi: pady (odpowiedź „nie ma”), wybór plików (tak, jakby gracz anulował), klasy `GLFWNative*`.

## Które LWJGL

Jary zostają te, które podaje Mojang. Nasze biblioteki 3.4.3 pasują tylko do 26.x:

- jary 3.4.3 zamiast 3.3.x: brakuje metod, które gra woła (`tinyfd_messageBox(…, boolean)`, `STBImageResize.nstbir_resize_uint8`,
  w 1.20.1 też `STBVorbisInfo.mallocStack`), a Sodium odmawia pracy z inną wersją;
- biblioteki 3.4.3 z jarami 3.3.x: brakuje `ThreadLocalUtil.nsetupEnvData`, `GL32C.nglDeleteSync(J)V` i starego `STBImageResize`;
- biblioteki 3.3.3 mają wszystko dla jarów 3.3.1, 3.3.2 i 3.3.3 – buduje je `native/build.sh` jako `liblwjgl333*.so`;
- 26.2 potrzebuje VMA z 3.4.1 (`liblwjgl341_vma.so`), bo w 3.4.3 urosły struktury, które czyta.

LWJGL szuka bibliotek pod stałymi nazwami. `-Dslash.lwjgl=333` mówi `boot.jar`, żeby zrobił folder dowiązań
(`liblwjgl.so` → `liblwjgl333.so`) i dał go przed folderem aplikacji.

W logu zostają dwa niegroźne ostrzeżenia LWJGL: „Incompatible Java and native library versions” (porównuje sumę kontrolną,
a biblioteki są nasze) i „Unsupported JNI version” (3.3.x nie zna Javy 25; brakujące dwa wpisy dodaje poprawka w `CMakeLists.txt`).

## Co podaje launcher

Tabela `FIXES` w `tools/assets.mjs`, obok opcji wspólnych z 26.3:

| Wersje | Opcje Javy | Opcje gry | Zamienione jary |
|---|---|---|---|
| 26.2 | `-Dorg.lwjgl.opengl.libname=libglfw.so -Dslash.lwjgl=341` | `--graphicsBackend vulkan` | – |
| 26.1–26.1.2 | `-Dorg.lwjgl.opengl.libname=libglfw.so` | – | – |
| 1.20.1–1.21.11 | `-Dorg.lwjgl.opengl.libname=libglfw.so -Dslash.lwjgl=333` | – | `jna`, `jna-platform` → 5.17.0 |

`org.lwjgl.glfw.libname` nie jest potrzebne. Nowe pliki w `jniLibs`: `libglfw.so`, `liblwjgl_tinyfd.so`, `liblwjgl333.so`,
`liblwjgl333_opengl.so`, `liblwjgl333_stb.so`, `liblwjgl341_vma.so` (razem 1,4 MB przed kompresją) i `libslashgl.so` (OpenGL).

## Klawiatura ekranowa

- 26.x mówi, czy pole tekstowe czeka na litery; starsze nie mówią, więc litery przechodzą w każdym menu.
- Czat (`T` albo `/`) otwiera klawiaturę od razu, we wszystkich wersjach.
- Od 1.21.11 stuknięcie w pole tekstowe otwiera klawiaturę, bo gra zmienia wtedy kursor na tekstowy. W starszych gracz używa przycisku klawiatury.

## Sprawdzanie

`native/glfw/test/`: `check.cpp` wysyła zdarzenia SDL i sprawdza, co słyszy gra; `Check.java` robi to, co gra przy starcie, z jarami
wybranej wersji LWJGL; `stubgl.cpp` zastępuje w tych testach `libslashgl.so`. Działają z `/data/local/tmp`, bez okna aplikacji.

## Wszystkie pozostałe wersje (od 1.0) i snapshoty

W aplikacji są gotowe pliki 14 wersji, na które jest nasz mod (`Install.own`). Resztę zna lista Mojanga, a `Mojang.kt` robi na telefonie
te same dwa pliki co `tools/assets.mjs` (`files/mojang/<wersja>/files.txt` i `launch.json`). Czego wersja potrzebuje, widać po jej
bibliotekach, więc nowa wersja działa bez aktualizacji launchera, dopóki nie zmieni Javy albo LWJGL. Test
`phoneMakesTheSameFiles` (ze zmienną `SLASH_ASSETS=build/assets/common`) porównuje obie drogi dla wszystkich 14 wersji.

| Wersje | Co inaczej |
|---|---|
| 1.14–1.19.4 | jary LWJGL 3.1/3.2 zamienione na 3.3.3 z naszymi bibliotekami |
| 1.7–1.18.1 | ustawienia logu od Mojanga: bez nich wiadomość z czatu mogłaby uruchomić obcy kod (Log4Shell) |
| 1.0–1.13.2 | bez Fabrica; mody ma tu tylko Forge (od 1.7.10) |
| 1.0–1.12.2 | LWJGL 2: `lwjgl2/new` to nasze klasy okna, myszy i klawiatury nad GLFW, a `lwjgl2/more` dopisuje brakujące funkcje do źródeł LWJGL 3 |
| 1.6–1.7.2 | gra szuka dźwięków po nazwach: `named-assets` ma dowiązania do plików z sumami |
| 1.0–1.5.2 | aplet: startuje go `AppletGame`, a `applet.jar` zastępuje klasę Javy, która bez pulpitu odmawia pracy; dźwięki są w `resources` profilu |

## Forge przed 1.17: Java 8

Forge przed 1.17 nie rusza z nowszą Javą, więc aplikacja ma też Javę 8 (`jre8.zip`, z tego samego projektu co 25; rozpakowuje się dopiero
przy pierwszym takim profilu). Startuje ją `boot8.jar` (`boot8/`), odpowiednik `boot.jar`; `lwjgl2/` też jest kompilowane dla Javy 8.

Na telefonie (ARM) Java 8 potrzebuje jeszcze dwóch rzeczy, których emulator x86 nie pokazuje: adresów pamięci bez znacznika Androida
(`allowNativeHeapPointerTagging` w manifeście) i wyłączonej kontroli zamykania plików (`fdsan` w `native/game.cpp`).

| Forge | Co inaczej |
|---|---|
| 1.7.10–1.12.1 | stary instalator, który działa tylko w oknie: `Loaders.unpack` sam wypakowuje Forge i pobiera biblioteki z listy |
| 1.7.10–1.12.2 | Forge przegląda wszystkie jary gry, a na klasach dla nowszej Javy w LWJGL 3 się zatrzymuje: nasz LWJGL dostaje jako część Javy (`java.ext.dirs`) |
| 1.7.10–1.12.2 | okno ładowania Forge jest wyłączone (`config/splash.properties`), bo rysuje z drugiego wątku |
| do 1.7.2 | nie ma: starsze Forge podmienia pliki w samym `client.jar` |

Mod trafia też do sąsiednich wersji z jego `fabric.mod.json` (np. 1.21.6 i 1.21.7 dostają ten z 1.21.8). Wyjątek: 1.21.9, bo Fabric API
nie ma tam `WorldRenderEvents` i gra zamykała się przy starcie.
