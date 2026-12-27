# Spectra on a computer

A Safari extension with the whole wallet in it: balance, prices, Send, Receive, Swap, Cash, staking and activity, as a popup or a full tab. Sites can use it too. It holds no recovery phrase and no wallet keys. The computer only says what you want to do. The phone builds the transaction, checks it, shows it and signs it.

## Touch ID

In the extension’s settings you choose how you approve. The phone has to agree to every change.

- **Phone**, the start: everything waits on the phone.
- **Touch ID**: a finger connects a site right away. It also approves `send`, `swap` and `pay` up to a daily limit of $20, $50, $100 or $250, fees included, while Spectra is open and unlocked on the phone. Larger amounts, coins without a price, staking, Cash and everything a site asks you to sign still wait on the phone.
- **Both**: a finger first, then the phone, for everything.

The keys of the wallet never leave the phone. The Mac gets one key of its own in the Secure Enclave, which signs only after a fingerprint, and the phone keeps the public half. The phone counts the limit and refuses a proof it has already seen. Without a sensor the Mac password takes its place. Changing the saved fingerprints breaks the key, so you choose Touch ID again.

**Lock** hides the wallet on the Mac after 10 minutes without use. It guards the screen, not the files on the disk.

## Parts

- `extension/` the Safari extension
- `safari/` the Mac app that carries the extension
- `relay/` a small Cloudflare Worker that passes sealed letters between the two
- `test/` rules, and a shell that runs the extension in the Safari engine without touching Safari

## Turn it on

1. Deploy the relay: `cd relay && npm run deploy`.
2. Put its address in `local.properties` as `link.relay=https://…`. The phone app and the extension both read it.
3. Build and install the phone app.
4. Put your Apple team ID in `local.properties` as `apple.team=…`, then run `npm run safari` here. It builds the Mac app and opens it.
5. Tick Spectra in Safari Settings, Extensions.
6. Click the moon in the toolbar and scan the code in Spectra, Settings, Computers.

## Link protocol, version 1

The code reads `spectra-computer:1:<main|test>:<computer X25519 key>:<32 byte secret>`, both in base64url.

- Channel: HKDF-SHA256 of the secret, salt `Spectra Link v1`, info `channel`, 32 bytes, base64url.
- Keys: HKDF-SHA256 of the X25519 result, salt is the secret, info is `Spectra Link v1`, the computer key and the phone key. The first 32 bytes seal letters to the phone, the last 32 seal letters to the computer.
- Letter: `{ "n": number, "box": base64url(nonce 12 | AES-256-GCM) }`, bound to `Spectra Link v1|<channel>|<phone|desk>|<n>`. The first letter from the phone also has `key`. A letter with a number that was already used is dropped.

The relay sees the channel, sizes and times. It can’t read, change or repeat a letter. It keeps up to 32 letters per side, for one day at most.

## Letters

Phone to computer: `hello`, `wallet`, `activity`, `answer`, `leave`, `forget`. Computer to phone: `hello`, `ask`, `touch`, `cancel`, `look`, `leave`, `forget`.

An `ask` has `id`, `at`, `kind` and, for sites, `origin` and `title`. Kinds: `connect`, `solana.sign`, `solana.send`, `solana.message`, `ethereum.send`, `ethereum.message`, `ethereum.typed`, and from the wallet itself, never with an `origin`, `send`, `pay`, `swap`, `cash`, `stake`, `release`, `guard`. An ask older than 6 minutes is refused, except a proven `connect`, which can wait a day.

Every value in an ask from the wallet is text. `amount` is in the smallest units, or `max`.

| Kind | Fields |
| --- | --- |
| `send` | `coin`, `to` (address or nick), `amount` |
| `swap` | `from`, `to`, `amount`, `slippage` (`auto`, `50`, `100` or `300`, optional) |
| `cash` | `move` (`sell`, `start`, `stop`, `out`), `coin` for `sell`, `amount` for `sell` and `out` |
| `stake` | `chain`, `way` (`liquid`, `native`, or `leave` for stETH), `amount` |
| `release` | `chain`, `stake` (stake account, or Lido request number) |
| `guard` | `mode` (`phone`, `touch`, `both`), `limit`, and unless `phone`: `way` (`touch`, `password`), `key` |

A `touch` letter is an ask with a proof: `ask` holds the ask as text, `proof` is an ECDSA P-256 signature with SHA-256 (DER, base64url) of `Spectra Touch v1|<channel>|<ask>`. `key` is the uncompressed public point, base64url. A `guard` is signed with the key it brings. An ask whose proof doesn’t hold counts as an ordinary ask.

`wallet` carries `coins`, `accounts`, `slippage`, `cash`, `staking` and `guard` (`mode`, `limit`, `left`). `activity` carries up to 80 entries, newest first. `DeskData.kt` builds both.

## Prices and nicks

The extension asks Jupiter, Binance, GeckoTerminal and CoinGecko for prices, charts and swap quotes, without any key. A quote is only a preview: the phone asks for its own. Nicks come from the servers in `names.servers` in `local.properties`, and each answer is checked against the owner’s signature.

## Lists and pictures

`extension/data` comes from eth-phishing-detect. Coin pictures come from cryptocurrency-icons (CC0), the code drawing from uqr (MIT). Sites are checked on the computer, and no address leaves it.

## Tests

- `npm test` in this folder checks the rules and the relay.
- `test/safari/rare.mjs` runs the extension against a phone written in code.
- `test/safari/touch.mjs` checks the three ways to approve, with a sensor written in code, and `lock.mjs` the lock.
- `test/safari/wallet.mjs` walks through every page of the wallet, with live prices.
- `test/safari/run.mjs` runs it against the real app on an emulator.
