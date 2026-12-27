# Spectra

![Spectra on a phone](docs/spectra.png)

A crypto wallet for Android where only you hold the keys. It works with Solana, Bitcoin, Ethereum and Litecoin, and with Safari on a Mac.

**[Download it from spectra.adixlink.pl](https://spectra.adixlink.pl)**

Spectra is in testing, and nobody outside has audited it. Start with small amounts.

## See it

| Only you hold the keys | Hold to swap | Slide along the chart |
| :---: | :---: | :---: |
| <img src="docs/start.gif" width="240" alt="Spectra starts with a moon that turns into an eclipse"> | <img src="docs/swap.gif" width="240" alt="Swapping 50 dollars of SOL to USDC by holding a button"> | <img src="docs/chart.gif" width="240" alt="A finger moves along the Bitcoin chart and the price follows"> |

| Everything in one place | A warning before you buy | Dollars that earn |
| :---: | :---: | :---: |
| <img src="docs/home.png" width="240" alt="Home screen with the balance, cash and coins"> | <img src="docs/risk.png" width="240" alt="Risk report for a new token with a high risk warning"> | <img src="docs/cash.png" width="240" alt="Cash screen with dollars and earnings"> |

This is the real app with sample balances. Pebble is a made-up token.

## What it does

- Keeps your recovery phrase encrypted on the phone, behind a PIN or your fingerprint.
- Sends to an address or a nick, and swaps any token on Solana.
- Tries a transaction before you sign it, and blocks the ones that would empty your wallet.
- Stakes SOL and ETH, and turns coins into dollars that earn.
- Has a second PIN that opens a small separate wallet.
- Works in Safari. The extension holds no wallet keys. You approve on the phone, with Touch ID up to a daily limit, or with both.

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

Spectra is open source under the [GNU AGPL-3.0](LICENSE), with a few extra terms in [NOTICE.md](NOTICE.md). In short, if you share your own version or let people use it over a network:

- Publish its code under the same licence.
- Keep this line in your README: `Based on [Spectra](https://github.com/ontoja/Spectra-Wallet) by Adix`
- Say that you changed it, and give it your own name and logo.

The code in [names/example](names/example) is under the MIT License, so any wallet can add nicks without opening its own code.

This is only a summary. `LICENSE` and `NOTICE.md` are what counts. Fonts, lists and icons made by others keep their own licences.
