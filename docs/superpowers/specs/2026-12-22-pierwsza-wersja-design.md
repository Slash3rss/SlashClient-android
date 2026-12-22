# SlashClient na Androida: pierwsza wersja

Stan: 22.12.2026, do akceptacji właściciela. „(propozycja)” oznacza decyzję agenta, którą właściciel może zmienić.

## Po co

Gracz gra w Minecrafta Java z modem SlashClient na telefonie, bez komputera i bez cudzego launchera.

**Cel pierwszej wersji:** właściciel instaluje plik APK na S24, loguje się kontem Microsoft, dotyka „Graj”
i gra na serwerze samymi palcami.

**Co byłoby porażką, nawet jeśli gra działa:** utrata świata gracza, wyciek tokenu konta, kod lub grafika
z cudzego launchera, sterowanie, przy którym nie da się grać.

## Co już wiadomo z próby

- Minecraft 26.3 z niezmienionym modem działa w naszej aplikacji na emulatorze: Java 25, SDL3, Vulkan.
- Działa dotyk, chodzenie, rozglądanie, kopanie, ekwipunek oraz powrót do gry po wyjściu z aplikacji.
- Na S24 nasza aplikacja nie była uruchamiana. Zalith na tym telefonie dawał 266–290 FPS przy zasięgu 4.
- Pliki gry zajmują ok. 600 MB, Java ok. 40 MB spakowana.

## Podejścia

| Podejście | Co daje | Czemu tak albo nie |
|---|---|---|
| **Kotlin i Jetpack Compose, mały moduł C++ (wybrane)** | szybki start, mało pamięci zabranej grze, pełny dostęp do dotyku | pasuje do próby, która już działa |
| Ekrany ze strony w oknie przeglądarki, C++ pod spodem | wspólny wygląd z PC | przeglądarka zabiera pamięć grze i wolniej startuje |
| Przeróbka gotowego launchera | najszybciej | właściciel wybrał własny, a licencje GPL/LGPL narzucałyby warunki |

Właściciel wybrał: od podstaw, bez łamania licencji, technologia najwydajniejsza na telefonie.

## Co widzi gracz

```
┌──────────────────────────────────────────────┐
│ SlashClient                        Slash3rss ▾│
│                                              │
│   Minecraft 26.3                             │
│   ┌──────────────────────────┐   Znajomi     │
│   │          GRAJ            │   Sterowanie  │
│   └──────────────────────────┘   Ustawienia  │
│   Gotowe do gry                              │
└──────────────────────────────────────────────┘
```

Launcher działa pionowo i poziomo, gra tylko poziomo. Teksty po polsku i angielsku według języka telefonu.

### 1. Konto

- „Zaloguj przez Microsoft”: aplikacja pokazuje kod, kopiuje go i otwiera stronę Microsoftu w przeglądarce.
  To ta sama droga i ten sam identyfikator aplikacji co w launcherze na PC (`src/main/auth.ts`).
- Po powrocie do aplikacji logowanie kończy się samo. Hasła aplikacja nigdy nie widzi.
- Jedno konto naraz (propozycja). Wylogowanie usuwa token z telefonu, a światy zostają.
- Konto offline: nie ma go w pierwszej wersji (propozycja). Bez Minecrafta na koncie gracz dostaje jasny komunikat.
- Zalogowany gracz bez internetu może grać w swoich światach. Gdy token wygasł i nie ma sieci, gra startuje
  z ostatnim nickiem i UUID, ale serwery odmówią wejścia.

### 2. Graj

- Pierwsze dotknięcie pobiera grę z serwerów Mojanga i Fabric. Przed pobraniem widać rozmiar i ostrzeżenie,
  gdy telefon nie jest na Wi-Fi. Pasek pokazuje MB i procent.
- Każdy plik jest sprawdzany sumą SHA-1. Przerwane pobieranie rusza od miejsca przerwania, plik po pliku.
- Pobieranie trwa także po zgaszeniu ekranu (usługa z powiadomieniem).
- Mniej niż 1,5 GB wolnego miejsca: komunikat przed pobraniem, a nie błąd w połowie.
- Mod SlashClient i Java są w samej aplikacji. Nowsza aplikacja przynosi nowszy mod i podmienia tylko swój plik,
  innych modów gracza nie dotyka.

### 3. Gra

- Gra działa w osobnym procesie, więc jej awaria nie zamyka launchera, a kolejne „Graj” zaczyna na czysto.
- Wyjście z aplikacji w swoim świecie: gra otwiera pauzę i zapisuje świat, dopiero potem się zatrzymuje.
- Wyjście z aplikacji na serwerze: gra działa dalej w tle z powiadomieniem „Gra działa”, najwyżej 5 minut (propozycja).
  Potem się rozłącza. Dziś w próbie gra w tle staje od razu, więc serwer by gracza wyrzucił.
- Gdy Android sam zamknie grę w tle, launcher mówi właśnie to, a nie „awaria”.
- Po awarii launcher pokazuje „Gra się zamknęła” i przycisk, który udostępnia log. Tokeny są z niego wycięte.
- Po nieczystym zamknięciu gra sama przełącza się na OpenGL, który u nas nie działa. Launcher przed startem
  przywraca Vulkan w `options.txt` i nie rusza innych ustawień.
- Telefon bez wymaganych funkcji Vulkana: komunikat „Ten telefon nie uruchomi Minecrafta 26.3” jeszcze przed pobraniem.

### 4. Sterowanie

- Lewa strona ekranu: chodzenie. Prawa: rozglądanie, krótkie dotknięcie stawia lub używa, przytrzymanie kopie.
- Przycisk „Użyj” do przytrzymania: jedzenie, łuk, tarcza. Samo krótkie dotknięcie na to nie pozwala.
- Pozostałe przyciski na start: skok, kucanie, bieg, atak, ekwipunek, czat, pauza, wyrzuć, widok z trzeciej osoby, menu SlashClient.
  Dotknięcie slotu paska wybiera przedmiot.
- Edytor: gracz przesuwa przyciski, zmienia ich rozmiar i przezroczystość, ukrywa je, dodaje nowe z dowolnym
  klawiszem lub przyciskiem myszy i wraca do układu domyślnego.
- Układ i wygląd robimy sami. Nie wzorujemy rozmieszczenia na żadnym konkretnym launcherze.
- W menu gry dotyk działa jak mysz, a przesunięcie palcem działa jak kółko myszy (propozycja; to naprawia też listę
  modułów, której w Zalith nie dało się przewinąć). Suwaki i przenoszenie przedmiotów wymagają przytrzymania 0,3 s.
- W ekwipunku dotknięcie drugim palcem to prawy przycisk myszy (dzielenie stosu), a przycisk „Shift” na ekranie
  przenosi przedmioty od razu.
- Klawiatura telefonu wysuwa się, gdy gra czeka na tekst. Klawiatura i mysz Bluetooth działają,
  a przyciski na ekranie znikają wtedy, gdy gracz ich używa.

### 5. Ustawienia

| Ustawienie | Domyślnie |
|---|---|
| Pamięć dla gry | 2 GB, na telefonach z 6 GB i mniej 1,5 GB |
| Rozdzielczość gry | 100% (do wyboru 50–100%) |
| Limit FPS | 60, dla chłodniejszego telefonu |
| Czułość rozglądania | 100% |
| Wibracja przycisków | włączona |

Limit FPS to ta sama opcja co w grze: launcher ustawia ją raz, przy pierwszym starcie, a potem pokazuje i zmienia
aktualną wartość. Zmiana zrobiona w grze zostaje.

Jest tu też „Światy”: zapis świata do pliku ZIP i wczytanie z pliku, także z komputera.

### 6. Znajomi

- „Znajomi” otwiera `slashclient.pl/app/` w karcie przeglądarki. Czat, znajomi i powiadomienia już tam działają.
- W samej grze znajomi, czat i zakładanie kosmetyków jeszcze nie działają, bo mod potrzebuje do nich launchera
  z komputera. To pierwszy krok po tej wersji (niżej).

## Czego nie ma w tej wersji

- Znajomi, czat i kosmetyki w grze, świat LAN, synchronizacja profili z PC, Spotify.
- Inne wersje gry niż 26.3, własne mody i paczki z wyszukiwarki, kilka profili.
- Pad: Minecraft Java go nie obsługuje, więc trzeba by napisać własną obsługę razem z kursorem w menu.
- Sklep Google Play i iPhone.
- Telefony 32-bitowe i Android starszy niż 10.

## Jak to jest zbudowane

Kod w `D:\Projekty\SlashClient-android`, jeden moduł Androida, bez zmian w repozytorium SlashClient i na serwerze.

| Część | Za co odpowiada |
|---|---|
| `ui/` (Compose) | ekrany: start, logowanie, ustawienia, światy, edytor przycisków |
| `account/` | Microsoft → Xbox → Minecraft, odświeżanie, przechowanie tokenu |
| `install/` | lista plików, pobieranie, sumy, wolne miejsce, rozpakowanie Javy |
| `game/` | proces gry, argumenty startu, `options.txt`, dotyk, klawiatura, log |
| `native/` | jak w próbie: start Javy, obraz, pamięć |

- **Token:** zaszyfrowany kluczem z Android Keystore, poza folderem gry i poza kopiami zapasowymi Androida. Gra dostaje
  tylko krótki token sesji, jak na PC. Token nie trafia do `launch.txt` na dysku, tylko przez pamięć.
- **Światy:** w folderze aplikacji. Przy odinstalowaniu Android pyta, czy zostawić dane (`hasFragileUserData`).
  Wczytanie świata z ZIP nigdy nie nadpisuje istniejącego: dostaje nową nazwę. ZIP jest sprawdzany pod kątem
  ścieżek wychodzących poza folder świata.
- **Pliki gry:** wersje i adresy z manifestów Mojanga i Fabric, wersja gry, Fabric i Fabric API przypięta w aplikacji.
- **Cudze biblioteki:** SDL3, LWJGL, OpenAL Soft, OpenJDK i reszta z README. Ekran „Licencje” pokazuje ich teksty
  i odnośniki do źródeł. Przed oddaniem komukolwiek źródła Javy i OpenAL Soft muszą być do pobrania z naszej strony.
- **Java na Androida:** gotowa kompilacja OpenJDK 25 od AngelAuraMC, czyli zespołu, który robi też launcher Amethyst.
  To Java, a nie kod launchera, i licencja na to pozwala, ale trzeba udostępnić jej źródła wraz z ich poprawkami.
  Zachowujemy własną kopię plików, bo wydanie, z którego pochodzą, może się zmienić. Dokładne źródła znajdujemy przed
  oddaniem aplikacji komukolwiek. Bez nich trzeba zbudować Javę samemu, a tego nie ma w szacunku czasu.
- **Adresy serwerów:** gra szuka ich przez plik, którego Android nie ma, więc rekordy SRV mogą nie działać w ogóle.
  Własny mały plik JAR obok gry pyta DNS za nią. Mod i repozytorium SlashClient zostają bez zmian.
- **Podpis:** stały identyfikator to `pl.slashclient.launcher`. Android nie przyjmie aktualizacji podpisanej innym
  kluczem, a odinstalowanie grozi utratą światów. Dlatego właściciel tworzy stały klucz przed krokiem 4,
  zanim zacznie grać w swoich światach. Agent nie zna hasła. Wcześniejsze próby idą na kluczu testowym.
- **Rozmiar APK:** ok. 65 MB (szacunek).
- **Co zostaje z próby:** `native/`, `tools/`, pliki SDL i sposób startu. `GameActivity` i `TouchControls` piszemy od nowa.

### Panel admina

Zasada projektu mówi, że limity i przełączniki są w panelu. Pierwsza wersja nie ma żadnych po stronie serwera.
Przełącznik i strona pobierania dojdą razem z wydaniem dla graczy, bo wymagają zmiany i wdrożenia serwera.

## Testy

- Testy jednostkowe: odpowiedzi logowania i błędy, lista plików, sumy i wznawianie, `options.txt`, ZIP ze złymi ścieżkami,
  zapis układu przycisków, wycinanie tokenów z logu.
- Emulator: cała droga od czystej instalacji do świata, wyjście i powrót, obrót, brak sieci, brak miejsca, awaria gry.
  Logowania agent tam nie robi: na emulatorze testuje podstawione odpowiedzi.
- S24, z właścicielem: prawdziwe logowanie, serwer, dźwięk, FPS i temperatura po 15 minutach gry.

**Gotowe, gdy** na S24 właściciel przechodzi od instalacji do gry na skyup.pl samymi palcami, a 30 minut gry nie kończy
się awarią.

## Ryzyka

- **S24 może zachować się inaczej niż emulator** (inna karta graficzna). Dlatego próba na S24 idzie przed resztą prac.
- **Grzanie:** Zalith bez limitu FPS doszedł do 41°C w 40 sekund. Stąd limit 60 FPS.
- **Słabsze telefony:** część nie ma potrzebnego Vulkana. Ile z nich, jeszcze nie wiadomo.
- **skyup.pl:** jego podwójne SRV nie działało w Zalith. To serwer, na którym sprawdzamy, czy wersja jest gotowa (propozycja).
- **Gra w tle:** Android może ją zamknąć mimo powiadomienia, zwłaszcza na telefonach z małą pamięcią.
- **Logowanie Microsoft:** używa istniejącej, zatwierdzonej aplikacji, ale nie było sprawdzone z telefonu.

## Kolejność i czas

| Krok | Praca agenta | Właściciel |
|---|---|---|
| 1. Próba na S24, także adres skyup.pl | 15 min | podłącza telefon, 15 min |
| 2. Pobieranie, start, osobny proces, gra w tle, adresy serwerów | 2–4 h | – |
| 3. Logowanie | 1 h | loguje się raz |
| 4. Sterowanie, klawiatura, edytor | 2–3 h | klucz podpisu, 15 min grania |
| 5. Ekrany, ustawienia, światy, licencje | 1–2 h | wygląd do oceny |
| 6. Pełne testy i poprawki | 1–2 h | 30 min grania |

Razem ok. 7–12 h pracy agenta. Kroki 2, 3 i 5 mogą iść przed próbą na S24, jeśli telefonu nie ma pod ręką.

**Potem, za osobną zgodą:** znajomi, czat i kosmetyki w grze (launcher na telefonie robi to, co launcher na PC),
następne wersje gry, strona pobierania, pad.
