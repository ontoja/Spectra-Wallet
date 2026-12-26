# Spectra

![Spectra on a phone](docs/spectra.png)

A crypto wallet for Android where only you hold the keys. It works with Solana, Bitcoin, Ethereum and Litecoin, and with Safari on a Mac.

**[Download it from spectra.adixlink.pl](https://spectra.adixlink.pl)**

Spectra is in testing, and nobody outside has audited it. Start with small amounts.

## What it does

- Keeps your recovery phrase encrypted on the phone, behind a PIN or your fingerprint.
- Sends to an address or a nick, and swaps any token on Solana.
- Tries a transaction before you sign it, and blocks the ones that would empty your wallet.
- Stakes SOL and ETH, and turns coins into dollars that earn.
- Has a second PIN that opens a small separate wallet.
- Works in Safari. The extension holds no keys, and the phone approves everything.

## What's inside

| Folder | What it is |
| --- | --- |
| `app` | The Android app, in Kotlin and Compose |
| `core` | Keys, signing, networks and checks, without any Android code |
| `computer` | The Safari extension and the relay between the computer and the phone |
| `names` | Nicks that can work between wallets: the protocol, an example and a server |
| `api` | A small server that keeps the service keys out of the app |

## Build it

You need JDK 21 or newer, the Android SDK and a phone with Android 13 or newer.

```bash
./gradlew :core:test
./gradlew :app:assembleDebug
```

The debug app is called Spectra Test and uses test networks. It works without any settings. For nicks, the computer and Ethereum history, run your own servers and put their addresses in `local.properties`:

```properties
api.server=https://…
names.servers=spectra=https://…
link.relay=https://…
```

## Found a hole?

Please don't describe it in a public issue. Open one that only says you found something, and we'll agree on a private way to talk.

## Licence

There's no licence yet. You can read the code, but ask before you reuse it. Fonts, lists and icons made by others keep their own licences, listed in `licenses` and next to the files.
