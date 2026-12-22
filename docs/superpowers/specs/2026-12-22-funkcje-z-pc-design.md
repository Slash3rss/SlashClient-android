# Funkcje launchera z PC na telefonie

Cel właściciela: launcher na telefon ma mieć wszystkie funkcje z wersji PC, które da się zrobić. Wzorem zachowania jest
kod launchera na PC (`SlashClient/src`), a serwer społecznościowy i jego API zostają te same.

## Etapy

| Etap | Co wchodzi |
|---|---|
| 1. Podstawa | profile (osobne światy, mody i ustawienia), mody z pliku i z Modrinth, zmiana skina z podglądem 3D, Minecraft 26.4 |
| 2. Zawartość | paczki zasobów, shadery (jeśli ruszą na Vulkanie), aktualizacje modów, modpacki, kopie światów, zrzuty ekranu, klipy, peleryny |
| 3. Konto SlashClient | logowanie, znajomi, czat (także szyfrowany), grupy, powiadomienia, most do gry (znajomi, kosmetyki i zaproszenia w grze) |
| 4. Serwery i odkrywanie | lista serwerów ze statusem i głosowaniem, wiki, nowości, historia zmian |
| 5. Wokół konta | sklep i kosmetyki, osiągnięcia, statystyki czasu gry, profil w chmurze, udostępnianie profili kodem, kilka kont Microsoft |
| 6. Obsługa | aktualizacje aplikacji z naszego serwera, zgłaszanie błędów, konsola, sprzątanie miejsca |

Osobne przedsięwzięcie: Minecraft 26.2 i starsze (GLFW, OpenGL, Java 17 i 21).

## Czego nie da się przenieść

Wybór Javy i karty graficznej, tapeta i okna systemu, skróty na pulpicie, status w Discordzie na PC, import z innych
launcherów na PC, przeciąganie plików. Forge, NeoForge i Quilt wymagają osobnego sprawdzenia na telefonie.

## Etap 1: decyzje

- Profil to folder z `profile.json` (nazwa, wersja, czy usunięty). Nie ma wspólnej listy, która mogłaby się zepsuć:
  launcher czyta foldery. Światy sprzed profili zostają w `game` (26.3) i `versions/<wersja>`; nic nie jest przenoszone.
- Nowy profil dostaje `profiles/<numer>`. Dźwięki, biblioteki i sama gra są wspólne, więc kolejny profil tej samej wersji
  prawie nic nie waży.
- Usunięty profil znika z listy, ale jego pliki zostają i można go przywrócić. Na zawsze usuwa go dopiero osobne
  potwierdzenie.
- Mody: tylko Fabric. Fabric API i mod SlashClient są częścią launchera i nie ma ich na liście. Wymagane mody pobierają się
  same, pliki są sprawdzane sumą SHA-1, a na miejsce trafiają dopiero, gdy pobrały się wszystkie.
- Skin: przed zmianą poprzedni skin zostaje w telefonie, żeby dało się do niego wrócić.
