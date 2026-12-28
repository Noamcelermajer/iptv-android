# IPTV

A fast, native IPTV player for **Android TV** and **Android phones**, in a single ~125 KB APK.

Sign in with your own Xtream Codes compatible subscription and browse live channels, movies and
series with a remote or by touch. No ads, no accounts, no tracking.

> **This is a player only.** It comes with no provider, no channels, no playlists and no streams,
> and it is not affiliated with any IPTV service. It is intended solely for content you have the
> legal right to watch. See the [legal disclaimer](DISCLAIMER.md).

![Sign-in screen with QR pairing](docs/screenshots/sign-in.png)

## Features

- **Live TV** — categories, channel list with now/next programme guide, favourites, recently watched.
- **Movies and series** — poster grids, detail pages, seasons and episodes, resume where you left off.
- **Home** — live category shortcuts, Continue Watching, latest and recommended titles.
- **Search** across channels, movies and series, with results as you type.
- **Built for a remote** — every action reachable with arrows, OK and Back; hold OK for options.
- **Touch** — tap, drag and long-press on phones and tablets (landscape).
- **Language and region filters** — show only what you watch; hide or pin individual categories.
- **Player** — channel zapping, last-channel recall, audio and subtitle tracks, picture modes,
  accelerated seeking, automatic next episode.
- **Phone pairing** — scan a QR code on the TV to type your sign-in on your phone.
- **Stremio addon**: use your channels, movies and series inside StreamDL or another player for
  Stremio addons on the same device.
- **Large libraries** — the catalogue is stored in SQLite; 150,000+ titles stay smooth on a 2 GB box.

## Requirements

- Android 8.0 (API 26) or newer, phone or Android TV / Google TV.
- An Xtream Codes compatible subscription: server address, username and password.

The project cannot help you find a subscription or content; requests for sources are closed.

## Build

The project deliberately has no Gradle and no third-party dependencies. It compiles with the JDK and
the Android SDK command-line tools.

Prerequisites: JDK 17, Android SDK with `build-tools` and a `platforms/android-*` package.
Adjust the paths at the top of `build-apk.ps1` if yours differ.

```powershell
powershell -ExecutionPolicy Bypass -File build-apk.ps1
```

The signed APK is written to `dist\iptv.apk`. The first build creates a local signing key in
`build\iptv-release.jks`; keep that file if you want later builds to install as updates.

## Download

Get the latest APK from the [Releases page](https://github.com/Noamcelermajer/iptv-android/releases/latest).
One universal APK covers Android TV, phones and tablets on every CPU type (the app has no native code).

## Install

On a phone or tablet, open the downloaded APK. On Android TV:

```bash
adb connect <device-ip>:5555
adb install -r dist/iptv.apk
```

or run `install-to-tv.bat` on Windows for a guided wireless install.

## Controls

| Where | Remote | Touch | Action |
| --- | --- | --- | --- |
| Lists | OK | Tap | Open or play |
| Lists | Hold OK | Long-press | Favourite, My List, hide or pin a category |
| Anywhere | Back | Back | Up one level; twice on Home to exit |
| Live playback | Up / Down | — | Previous / next channel |
| Live playback | OK | Tap | Channel list |
| Live playback | Left / Right | — | Last channel / options |
| Movie playback | Left / Right | — | Seek (hold to accelerate) |
| Movie playback | OK | Tap | Pause, show controls |

## Use it as a Stremio addon

The app can offer your library to other players on the same device through Stremio's addon protocol.

1. Sign in to the IPTV app and let it load your library. It then offers **Add to StreamDL** (every
   installed player that takes `stremio://` links is listed).
2. Confirm the install in the player.

The same choice is always in **Settings > Watch in StreamDL** (it carries the name of your player, or is
called **Stremio Addon** when there are several or none).

The player then has rows and filters for live TV, movies and series, search, programme information on
channel pages, seasons and episodes. Hidden categories, languages, regions and the adult setting of the
IPTV app apply there too. Favourites get their own rows; add the addon again after you mark the first one.

Movies and series of the player's own lists get your versions among their sources: open a movie, and what
your subscription has of it stands there as **IPTV**, next to the other addons. It is found by the movie's id
at The Movie Database where your provider sends one, else by title and year. A translated title without that
id is not found. To learn the title of an IMDb id, the addon asks Cinemeta, Stremio's public title list.

Live channels come as one list for each country, read from the provider's category names ("EU | FR | NEWS"
is the group News of France), with the channels by name. What belongs to no country is under VIP, under its
region (Arabic, Africa) or under Other. A channel that is there as FHD, HEVC and SD stands in the list once, and has
the others as sources. Placeholders without an event ("NO EVENT") are left out.

The addon is off until you turn it on. While it is on, a small server runs on `127.0.0.1:7117`, also
after a restart of the device. It cannot be reached from the network, and its address contains a random
secret, because stream links include your subscription's username and password. The IPTV app must stay
installed and signed in.

## Project layout

```
android/
  AndroidManifest.xml
  res/                      launcher icon, TV banner, strings
  src/tv/iptv/player/
    MainActivity.java       navigation, Back handling, sync
    RList.java              recycling list/grid that owns focus and eases scroll per frame
    *Screen.java            Home, Live, Browse, Detail, Search, Settings
    PlayerController.java   playback on the platform MediaPlayer, off the UI thread
    Db.java                 SQLite catalogue, favourites, progress
    Xtream.java             Xtream Codes client and library sync
    Img.java, Epg.java      image cache and programme guide
    Qr.java                 QR encoder for phone pairing
    Addon*.java             Stremio addon: answers, local HTTP server, service that keeps it running
    Places.java             Which country and group a live category is, and how channels are sorted
build-apk.ps1               aapt2 -> javac -> d8 -> zipalign -> apksigner
```

## Status

Developed and tested on Android TV (Google TV streamer, Android 14). Touch support is new and has
had less testing than remote control.

## Legal

- **No content is included or provided.** The app plays only what the server you enter delivers.
- **Lawful use only.** Use it with sources you are authorised to access. The contributors do not
  condone piracy, and you are responsible for complying with the laws that apply to you.
- **No affiliation.** Names and logos shown in the app come from your own source and belong to
  their owners.
- **No data collection.** Your sign-in stays on your device.
- **No warranty.** Provided "as is" under the MIT License.

Full text: [DISCLAIMER.md](DISCLAIMER.md).

## License

[MIT](LICENSE)
