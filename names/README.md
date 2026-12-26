# Wallet Names

Wysyłanie krypto na nick zamiast na adres, także między różnymi portfelami. Wersja 1, szkic z 2026-12-26.

Przykład: w Spectrze wpisujesz `@adix`, a w innym portfelu `adix@spectra`. Oba portfele dostają te same, podpisane adresy.

**Stan:** format, przykładowy kod i serwer Spectry działają od 2026-12-26.

## Jak to działa

1. Każdy portfel prowadzi własną listę nicków na własnym serwerze. Wspólnej bazy nie ma.
2. Właściciel nicka podpisuje swoje adresy kluczem z portfela. Serwer tylko przechowuje ten podpisany wpis.
3. Drugi portfel pobiera wpis jednym zapytaniem i sam sprawdza podpis.
4. Dopiero potem pokazuje, do kogo idą pieniądze.

Te same nicki w dwóch portfelach się nie gryzą: `adix@spectra` i `adix@partner` to dwie różne osoby. Bez końcówki nick zawsze oznacza portfel, w którym jest wpisywany.

## Co musi zrobić drugi portfel

Żeby jego użytkownicy wysyłali na nicki Spectry:

- [ ] czytać `nick@portfel` w polu adresata
- [ ] pobrać wpis z serwera Spectry
- [ ] sprawdzić go według listy z rozdziału „Sprawdzanie wpisu”

Żeby użytkownicy Spectry wysyłali na jego nicki, dodatkowo:

- [ ] wystawić jeden publiczny adres `GET /v1/names/{nick}`
- [ ] dać użytkownikom zakładanie nicka i podpisywanie wpisu

Zakładanie nicków każdy portfel robi po swojemu. Protokół opisuje tylko odczyt.

## Nazwy

| Część | Zasady | Wzór |
|---|---|---|
| nick | 3–20 znaków: małe litery `a–z`, cyfry, `_`. Zaczyna się literą. | `^[a-z][a-z0-9_]{2,19}$` |
| portfel | 2–20 znaków: małe litery `a–z`, cyfry, `-`. Zaczyna się literą. | `^[a-z][a-z0-9-]{1,19}$` |

Przed sprawdzeniem usuń spacje z brzegów i jeden znak `@` z początku, a wielkie litery zamień na małe. Polskie znaki, cyrylica i emoji są niedozwolone, bo pozwalają zrobić nick, który wygląda tak samo jak cudzy.

## Lista portfeli

Każda aplikacja ma wbudowaną listę portfeli, którym odpowiada:

```json
{
  "spectra": "https://spectra-names.adixlink.pl",
  "partner": "https://ADRES-DO-USTALENIA"
}
```

Lista jest w kodzie, a nie pobierana z sieci. Dzięki temu nikt nie dopisze fałszywego portfela o podobnej nazwie. Nowy portfel dochodzi w aktualizacji aplikacji.

## Zapytanie

```
GET {serwer}/v1/names/{nick}?network=mainnet
```

`network` to `mainnet` albo `testnet`. To dwie osobne listy.

| Odpowiedź | Znaczenie | Co pokazać |
|---|---|---|
| `200` | wpis poniżej | osobę i skrócony adres |
| `400` | zły nick albo sieć | „nieprawidłowy nick” |
| `404` | nikt nie ma tego nicka | „nie ma takiej osoby” |
| `410` | nick był używany, ale właściciel go zmienił | „ten nick już nie działa” |
| `429` | za dużo zapytań, czas czekania w `Retry-After` | „spróbuj za chwilę” |

Serwer odpowiada tylko na cały nick. Nie ma wyszukiwania ani listy użytkowników, żeby nikt nie zebrał wszystkich adresów. Nick, który raz dostał `410`, nigdy nie trafia do kogoś innego.

## Wpis

```json
{
  "version": 1,
  "nick": "adix",
  "wallet": "spectra",
  "network": "mainnet",
  "owner": "AKnL4NNf3DGWZJS6cPknBuEGnVsV4A4m5tgebLHaRSZ9",
  "addresses": {
    "solana": "AKnL4NNf3DGWZJS6cPknBuEGnVsV4A4m5tgebLHaRSZ9",
    "bitcoin": "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4",
    "ethereum": "0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed"
  },
  "serial": 3,
  "updated": "2026-12-26T10:00:00Z",
  "signature": "4ggiChCAC6KqbEVVy9Nn695F82hfQP1WBQvZMYnzsob6ehzeTEofPk5kwyVin81BL7mTgE2QCXL39YW1NZR9QGUz"
}
```

> To dane testowe z publicznie znanym kluczem. **Nigdy nie wysyłaj na te adresy pieniędzy.**

- **`owner`**: klucz publiczny Ed25519 w Base58. W Spectrze to po prostu adres Solana. Portfel bez Solany może wyprowadzić osobny klucz Ed25519 ze swojej frazy.
- **`addresses`**: od 1 do 20 sieci. Spectra używa nazw `solana`, `bitcoin`, `ethereum`, `litecoin`. Sieci, której portfel nie ma, po prostu nie wpisuje.
- **`serial`**: numer zmiany. Zaczyna się od 1 i rośnie przy każdej zmianie.
- **`updated`**: czas zmiany w UTC, dokładnie w tym formacie.
- **`signature`**: podpis Ed25519 w Base58.

## Podpisywany tekst

Podpisuje się zwykły tekst UTF-8, a nie JSON. Linie dzieli `\n`, na końcu nie ma pustej linii. Sieci są ułożone alfabetycznie, także te, których Twój portfel nie zna.

```
Wallet Names v1
name: adix@spectra
network: mainnet
owner: AKnL4NNf3DGWZJS6cPknBuEGnVsV4A4m5tgebLHaRSZ9
address bitcoin: bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4
address ethereum: 0x5aAeb6053F3E94C9b9A09f33669435E7Ef1BeAed
address solana: AKnL4NNf3DGWZJS6cPknBuEGnVsV4A4m5tgebLHaRSZ9
serial: 3
updated: 2026-12-26T10:00:00Z
```

Pierwsza linia pilnuje, żeby tego podpisu nie dało się użyć jako podpisu transakcji ani logowania.

## Sprawdzanie wpisu

Portfel, który wysyła, robi wszystkie kroki. Jeśli którykolwiek się nie uda, nie pozwala wysłać.

1. Łącz się tylko przez HTTPS, bez przekierowań, z limitem 10 sekund i 8 KB odpowiedzi.
2. Sprawdź, że `version` to `1`, a `nick`, `wallet` i `network` są dokładnie tymi, o które pytasz.
3. Sprawdź, że nazwy sieci pasują do `^[a-z][a-z0-9-]{1,19}$`, a adresy do `^[A-Za-z0-9]{20,100}$`. Bez tego ktoś mógłby wcisnąć w adres dodatkową linię podpisywanego tekstu.
4. Złóż podpisywany tekst i sprawdź podpis kluczem `owner`.
5. Porównaj z tym, co zapamiętałeś przy poprzedniej wysyłce: ten sam `owner` i `serial` nie mniejszy niż wtedy.
6. Sprawdź adres dla wybranej sieci tym samym kodem, co adres wpisany ręcznie.
7. Przed wysłaniem pokaż nick **i** skrócony adres.
8. Po udanej wysyłce zapamiętaj w telefonie `owner` i `serial`.

Jeśli `owner` się zmienił, zatrzymaj wysyłkę i napisz wprost, że pod tym nickiem jest teraz ktoś inny. Nie dawaj przycisku „wyślij mimo to”.

## Przed czym to chroni, a przed czym nie

| Sytuacja | Skutek |
|---|---|
| Ktoś podmienia adres we wpisie | Podpis się nie zgadza, wysyłka zablokowana. |
| Serwer oddaje stary wpis | Widać to po `serial`, jeśli już wysyłałeś na ten nick. |
| Serwer podstawia całkiem inny wpis | Widać to po `owner`, jeśli już wysyłałeś na ten nick. |
| Serwer podstawia inny wpis **przy pierwszej wysyłce** | **Tego protokół nie wykryje.** Dlatego przy pierwszej większej kwocie porównajcie skrócony adres. |
| Ktoś zakłada podobny nick, np. `ad1x` | Protokół tego nie wykryje. Pomaga skrócony adres na podglądzie. |

**Prywatność:** kto zna nick, zna wszystkie podpięte adresy, a przez nie salda i historię. Użytkownik musi to przeczytać, zanim założy nick. Serwer widzi też, kto pyta o jaki nick, więc nie zapisuj tych zapytań.

**Zgubiona fraza:** nick należy do klucza `owner`. Bez frazy nie da się go odzyskać ani przenieść.

## Przykładowy kod

W folderze [example](example/) jest gotowy odczyt w JavaScript, bez bibliotek. Jest na licencji MIT, więc możesz go wkleić także do zamkniętego portfela:

- `names.mjs`: `lookup()` pobiera i sprawdza wpis, `check()` robi kroki 2–5, `message()` składa podpisywany tekst
- `vectors.json`: wpis z tej strony, jego tekst i klucz testowy, do sprawdzenia własnej implementacji
- `names.test.mjs`: testy, w tym podmienione adresy i zmiana właściciela

```bash
node --test names/example/names.test.mjs
```

Implementacja jest zgodna, gdy z `vectors.json` składa identyczny `message`, przyjmuje `record`, a po zmianie dowolnego pola go odrzuca. Wpis `other` ma poprawny podpis, ale innego właściciela: trzeba go odrzucić, jeśli wcześniej zapamiętano `record`.

## Do ustalenia z drugim portfelem

- [ ] jego krótka nazwa, czyli końcówka po `@`
- [ ] adres jego serwera
- [ ] które sieci obsługuje i pod jakimi nazwami
- [ ] czy ma klucz Ed25519, czy trzeba go dodać
- [ ] czy zgadza się na ten format, zanim obaj zaczniemy go wbudowywać

## Serwer Spectry

W folderze [server](server/) jest serwer Spectry: Cloudflare Worker z bazą D1. Partner nie musi go używać. Do współpracy wystarcza odczyt opisany wyżej, a zakładanie nicków każdy portfel robi po swojemu.

| Zapytanie | Do czego | Kto podpisuje |
|---|---|---|
| `GET /v1/names/{nick}?network=…` | odczyt wpisu, jak wyżej | nikt |
| `POST /v1/names/{nick}` | zajęcie lub zmiana nicka, w treści gotowy podpisany wpis | `owner` |
| `POST /v1/mine` | własny wpis, ostatni `serial` i lista swoich nicków | `owner` |
| `POST /v1/remove` | koniec używania nicka | `owner` |

`mine` i `remove` podpisują osobny tekst: `Wallet Names v1`, `action: …`, `network: …`, `owner: …`, `serial: …`, `updated: …`.

- Jeden właściciel ma jeden czynny nick i może zająć najwyżej pięć. Stare zostają zablokowane, wrócić do nich może tylko on.
- Nowy `serial` musi być dokładnie o 1 większy od poprzedniego, a `updated` nie może odbiegać od czasu serwera o więcej niż 10 minut.
- Kody odmowy: 403 za dużo nicków, 409 zajęty, 412 stary `serial`, 422 zły czas, 429 za dużo prób.
- Nazwy takie jak `support` czy `spectra` są zablokowane. Zapytań serwer nie zapisuje.

```bash
cd names/server && npm install && npm test
```

Adresy serwerów trafiają do aplikacji z `local.properties`, po przecinku. Bez tego wpisu aplikacja działa bez nicków:

```
names.servers=spectra=https://adres-spectry,partner=https://adres-partnera
```
