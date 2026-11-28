# NFC Music

Tap an NFC tag with your phone → the album starts playing on your Sonos.

An Android app that turns cheap NFC stickers into physical "play" buttons for your music. Each tag holds a link to a **Spotify, Tidal, Deezer, or Apple Music** album/playlist/track, or a **Plex** album/playlist/artist/track. Tap it and the app tells your Sonos speaker what to play — entirely over your local network — then shows a now-playing screen with album art, a scrubber, and transport controls. It writes the tags for you, too.

Everything runs locally. No Sonos cloud account, no server, no login — just your phone, your speakers, and your Wi-Fi.

## Features

- **Tap to play** from any of five sources, with the app closed or open.
- **Now Playing** — full-bleed album art, track/artist/album, a scrubber you can drag, play/pause/skip, repeat (off → song → album), a live queue you can jump around in, and volume.
- **Background tinted to the album cover** — the dominant color of the art becomes the screen's wash.
- **A small source icon** shows where the audio is coming from, like Android Auto.
- **Speaker groups** — pick a main speaker, then pull other rooms in from the speaker chip (individual checkboxes, existing Sonos groups, or "All speakers"). Volume follows the group.
- **Shows whatever is playing on your speaker**, even if it was started from the Sonos app or grouped under another room.
- **Full-screen mode** (auto-enabled on tap) and **screen management**: stays awake while music plays, fades to black after 60 s of silence, wakes on touch or on the next tag.
- **Tag writer** built in — paste a share link, hold a blank tag to the phone.

## Requirements

- An Android phone with NFC, running **Android 10 (API 29) or newer**.
- One or more **Sonos** speakers on the same Wi-Fi network as the phone.
- For streaming tags: the service (Spotify, etc.) must already be **linked to your Sonos household** — i.e. playable from the official Sonos app. Sonos does the streaming; this app never needs your Spotify/Tidal login.
- For Plex tags: a **Plex Media Server** the *speakers* can reach on the LAN, plus your `X-Plex-Token`.
- NFC tags. NTAG213 stickers are plenty — the links are ~30–60 bytes.

## Building

**Android Studio** (2026.2.2 or newer, which supports Android Gradle Plugin 9.5): open the project, let Gradle sync, then **Run** on your phone (enable USB debugging in Developer Options).

**Command line:** the Gradle wrapper is included, so no local Gradle install is needed — just a JDK (17 through 25) and the Android SDK (point to it with `ANDROID_HOME` or a `local.properties` containing `sdk.dir=…`).

```bash
./gradlew assembleDebug
```

The debug APK lands in `app/build/outputs/apk/debug/`.

No secrets are baked into the build. API keys and tokens are entered in the app's Settings screen and stored **encrypted on the device** (AES-256-GCM via the Android Keystore; hardware-backed where the phone supports it). They are excluded from Android backups and device transfers.

## First-time setup (in the app)

Open the ⋮ menu → **Settings**.

1. **Sonos speaker** — the app scans your Wi-Fi via SSDP; tap the room you want as your *main* speaker. (The phone must be on the same network/VLAN as the Sonos.)
2. **Spotify API** *(optional)* — paste the Client ID and Client Secret from an app you create at [developer.spotify.com/dashboard](https://developer.spotify.com/dashboard). No redirect URI needed; the app uses the read-only client-credentials flow purely to fetch names and cover art. Playback works without it.
3. **Plex server** *(only for Plex tags)* — the server's local URL (e.g. `http://192.168.1.50:32400`) and your token ([how to find your X-Plex-Token](https://support.plex.tv/articles/204059436-finding-an-authentication-token-x-plex-token/)). The app refuses to save a *remote* Plex address over plain `http`, so your token is never sent across the internet unencrypted — use `https` for remote servers.

## Writing tags

⋮ menu → **Write tag**.

- **Streaming services** — in the Spotify / Tidal / Deezer / Apple Music app, Share → Copy link on any album, playlist, or track, and paste it in. It's written in a compact canonical form (`spotify:album:…`, `tidal:playlist:…`, `apple:song:…`).
- **Plex** — open the item in Plex Web and paste the browser URL (the app extracts the `ratingKey`), or type `plex://<ratingKey>` directly.
- Tap **Arm tag writing** and hold a blank tag to the back of the phone (on most phones the antenna is near the top-center).

Tags written by other tools work too, as long as they contain an NDEF URI record in one of these forms:

| Form | Example |
|---|---|
| Canonical URI | `spotify:album:…`, `tidal:album:…`, `deezer:playlist:…`, `apple:song:…` |
| Spotify link | `https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M` |
| Tidal link | `https://tidal.com/browse/album/281474253` (listen.tidal.com works too) |
| Deezer link | `https://www.deezer.com/en/album/302127` |
| Apple Music link | `https://music.apple.com/us/album/some-album/1440857781` (with `?i=` → song) |
| Plex custom | `plex://12345` |
| Plex URL | anything containing `/library/metadata/12345` |

Shortened share links (`spotify.link`, `link.deezer.com`, `t.co`, …) aren't recognized — paste the full URL the app's Share sheet produces.

## How it works

- **Sonos control is local UPnP/SOAP** on port 1400 — the same mechanism the [SoCo](https://github.com/SoCo/SoCo) and node-sonos libraries use. Discovery is SSDP; grouping, queueing, volume, and now-playing all come from the speaker itself.
- **Streaming tags** are queued with Sonos's share-link mechanism (`x-rincon-cpcontainer` + a per-service account token). The URI/metadata format is ported exactly from SoCo's `sharelink.py`. For Spotify the app automatically tries both known account tokens (`SA_RINCON2311`, then `SA_RINCON3079` for "Spotify US" households).
- **Plex tags** are resolved via the Plex API into direct HTTP stream URLs (with track durations so the scrubber works), which are queued on the Sonos as plain audio streams. Queueing is capped at 150 tracks; the first track starts before the rest fill in.
- **Now Playing** polls the speaker every 2 s and interpolates smoothly in between. If the speaker is a member of a group led by another room, the app follows the pointer to the group coordinator so metadata and transport state are always for what's actually audible.
- **Metadata & art** for the scanned-tag toast come from each service's public endpoints (Spotify Web API with your key; Deezer, iTunes, and Tidal oEmbed need none).

## Limitations

- **Amazon Music, YouTube Music, Pandora, and Qobuz** have no known Sonos share-link format, so their tags can't be played this way.
- Sonos plays MP3/FLAC/AAC/ALAC/OGG/WAV from Plex directly; other codecs aren't transcoded by this app.
- Playback control targets a single main speaker (plus whatever is grouped with it) — multi-household setups aren't handled.
- The source icons are simple brand-evocative glyphs, not official logos. Drop your own SVG/vector drawables into `res/drawable/ic_source_*.xml` to swap them.

## Troubleshooting

- **"was rejected by the Sonos"** — the service isn't linked to your Sonos household, or the account token didn't match. Confirm it plays from the Sonos app first. Album/playlist tags are more reliable than single-track tags.
- **Plex plays nothing / skips tracks** — the *speaker* (not just the phone) must reach the Plex URL, so use the LAN address, never `localhost`.
- **Speaker's network address changed** (new router lease, router or Sonos settings change) — handled automatically: the app tracks the speaker by its permanent ID and finds its new address within about 30 seconds. No need to re-pick it in Settings.
- **Nothing found during speaker discovery** — some routers block multicast between wireless clients ("AP/client isolation"). If the Sonos app on the same phone can see the speakers, this app should too.
- **No cover art for a Spotify playlist toast** — the client-credentials flow only sees public playlists. The now-playing art comes from the Sonos itself and always works.
- **"offline" badge flickers** — it only appears after several consecutive failed polls; battery speakers (e.g. Move) that nap their Wi-Fi are the usual cause and it clears on its own.

## Contributing

Issues and pull requests are welcome. If you get another streaming service working over the Sonos share-link mechanism, the place to add it is `net/ShareLinks.kt` (service token + ID encoding) and `model/MusicLink.kt` (link parsing).

## License

[MIT](LICENSE) — do what you like, no warranty. Sonos, Spotify, Tidal, Deezer, Apple Music, and Plex are trademarks of their respective owners; this project is not affiliated with any of them.
