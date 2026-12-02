# HexGrid na iPhone — prototyp PWA

Heksagonalna siatka „aplikacji” jako strona dodana do ekranu głównego iOS. Bez Xcode, bez App Store, bez kosztów.
Cel prototypu: sprawdzić, czy uruchamianie aplikacji przez URL scheme i Skróty jest wystarczająco wygodne na co dzień,
zanim zapadnie decyzja o natywnej wersji SwiftUI + WidgetKit.

## Czym to jest, a czym nie

iOS nie pozwala żadnej aplikacji zastąpić ekranu głównego ani pobrać listy zainstalowanych aplikacji. Dlatego:

- każdy kafelek to adres: **URL scheme** aplikacji (`whatsapp://`), **Skrót iOS** (`shortcuts://run-shortcut?name=…`) albo **strona WWW**;
- listę kafelków układasz ręcznie: ＋ albo przytrzymanie kafelka otwiera edycję, a gotowce wypełniają formularz;
- ikony to emoji albo litery (iOS nie udostępnia ikon cudzych aplikacji);
- brak widżetów, badge'y i reakcji na instalację aplikacji (to były Cycle 1 i 2 na Androidzie).

## Instalacja na iPhonie (ta sama sieć Wi-Fi co Mac)

```sh
cd "hexylauncher2.0/ios-pwa"
python3 -m http.server 8080 --bind 0.0.0.0
ipconfig getifaddr en0          # adres Maca w Wi-Fi
# poza domem: adres NetBird Maca (netbird status → NetBird IP), jeśli iPhone też jest w NetBird
```

1. Na iPhonie w **Safari** otwórz `http://<adres-maca>:8080`.
2. Udostępnij → **Do ekranu początkowego** → Dodaj.
3. Uruchom HexGrid z ekranu głównego (pełny ekran, bez paska Safari).
4. Opcjonalnie: przenieś ikonę HexGrid do Docka, a pozostałe ekrany schowaj (przytrzymaj ekran → kropki stron).

Uwagi:
- Przez HTTP nie działa service worker, więc aplikacja nie otworzy się bez sieci (z Maca). Działanie offline wymaga HTTPS,
  np. GitHub Pages albo Cloudflare Pages. To publikacja w internecie, więc wymaga decyzji Marcina.
- Aplikacja z ekranu głównego ma **osobny localStorage** niż karta Safari. Konfiguruj w aplikacji z ekranu, a do przenoszenia
  służy ⋯ → Eksport/Import (JSON).

## Skróty dla aplikacji bez URL scheme

Aparat, Telefon, Zegar, Ustawienia, Safari i większość aplikacji bankowych nie mają publicznego scheme. Na każdą:

1. Aplikacja **Skróty** → ＋ → akcja **Otwórz aplikację** → wybierz aplikację.
2. Nazwij skrót **dokładnie** tak jak pole „Cel” kafelka, np. `HG Aparat`.

Koszt: przy każdym uruchomieniu na ułamek sekundy mignie aplikacja Skróty.

## Obsługa

| Gest | Działanie |
|---|---|
| tap | uruchom |
| przytrzymanie (0,5 s) | edytuj / usuń kafelek |
| przeciągnięcie | przesuń siatkę |
| podwójny tap w puste miejsce | wyśrodkuj |
| pole „Szukaj” + Enter | uruchom pierwsze trafienie; brak trafień → wyszukiwanie w sieci |
| ⋯ | rozmiar heksów, podpisy, kolory, tryb edycji, eksport/import, reset |

Pierwsze 7 kafelków oznaczonych „W środku” to białe centrum (jak ulubione na Androidzie). Reszta układa się
w wiatrak kolorów: ta sama spirala co `HexGridCalculator.generateWindmillSpiral()` (plik `hex.js` to jej port).

## Pliki

| Plik | Rola |
|---|---|
| `index.html` | szkielet, dialogi edycji i ustawień |
| `hex.js` | port matematyki siatki z `HexGridCalculator.kt` (pointy-top) |
| `presets.js` | gotowce (URL schemes, skróty), kolory kubełków, domyślne 19 kafelków |
| `app.js` | układ, gesty, uruchamianie, edycja, zapis |
| `style.css` | tokeny kolorów z `res/values/colors.xml` (Redesign v2) |
| `sw.js`, `manifest.webmanifest` | tryb offline i instalacja |

## Stan weryfikacji (2026-11-17)

Test: `tests/e2e.mjs` (Playwright **WebKit 26.6**, emulacja **iPhone 13**; sposób uruchomienia w nagłówku pliku).
Przechodzi: render 19 kafelków bez kolizji (59 przy dużej siatce), białe centrum = 7, wyszukiwanie z polskimi znakami i bez nich,
przeciąganie i wyśrodkowanie, przytrzymanie → edycja, gotowiec → formularz, dodanie i zapis po przeładowaniu, eksport,
odrzucenie złego JSON-a, komunikat po nieudanym uruchomieniu, tryb edycji (prawdziwy tap dotykowy), zero błędów JS.
Serwowanie po LAN: `0.0.0.0:8080` zwraca 200 z adresu en0 Maca.

**NIE sprawdzone na prawdziwym iPhonie:**
- czy URL schemes z gotowców otwierają aplikacje i czy iOS w trybie standalone pyta „Otworzyć w …?”;
- szybkość skrótu `run-shortcut`;
- gesty **dotykiem**: przytrzymanie, przeciąganie, podwójny tap (test używał myszy). Gdyby iOS przerywał przytrzymanie,
  edycja jest dostępna przez ⋯ → **Tryb edycji** (tap = edytuj);
- ikona aplikacji (brak — `apple-touch-icon` 180×180 do zrobienia ręcznie).
