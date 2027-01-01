<div align="center">

<br/>

<img src="Banner.png" alt="Octva banner" width="100%" />

<br/>
<br/>

# Octva

### A refined, audiophile-grade Android music player built for Hi-Res, Dolby Atmos, and Liquid Glass.

<br/>

[![Version](https://img.shields.io/badge/version-1.0.0-ffffff?style=for-the-badge&labelColor=0d1117)](https://github.com/fvkinGordo/Octva/releases)
[![Platform](https://img.shields.io/badge/Android-10%2B-3DDC84?style=for-the-badge&labelColor=0d1117)](https://github.com/fvkinGordo/Octva)
[![License](https://img.shields.io/badge/license-GPL--3.0-blue?style=for-the-badge&labelColor=0d1117)](https://github.com/fvkinGordo/Octva/blob/main/LICENSE)

<br/>

[**Screenshots**](#screenshots) · [**Download**](#download) · [**Highlights**](#highlights) · [**Audio & Playback**](#audio--playback) · [**Build**](#build) · [**Credits**](#credits) · [**Disclaimer**](#disclaimer)

</div>

<br/>

> [!IMPORTANT]
> **Octva** is an independent Android music player forked from [BitChord](https://github.com/TeamBitChord/BitChord) by [Kusha (`kushagrasinghx`)](https://github.com/kushagrasinghx). It is not affiliated with, endorsed by, or connected to YouTube, Google, Tidal, Qobuz, Deezer, or Spotify.

---

<div align="center">

## <a id="screenshots"></a>Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/home.jpg" width="230" alt="Home & Liquid Glass Dock"/><br/><sub><b>Home & Liquid Glass Dock</b></sub></td>
    <td align="center"><img src="docs/screenshots/explore.jpg" width="230" alt="Explore"/><br/><sub><b>Explore</b></sub></td>
    <td align="center"><img src="docs/screenshots/search.jpg" width="230" alt="Morphing Search Dock"/><br/><sub><b>Morphing Search Dock</b></sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/artist.jpg" width="230" alt="Artist Page & Compact Dock"/><br/><sub><b>Artist Page & Compact Dock</b></sub></td>
    <td align="center"><img src="docs/screenshots/player.jpg" width="230" alt="Now Playing"/><br/><sub><b>Now Playing</b></sub></td>
    <td align="center"><img src="docs/screenshots/lyrics.jpg" width="230" alt="Synced Lyrics"/><br/><sub><b>Synced Lyrics</b></sub></td>
  </tr>
</table>

</div>

---

<div align="center">

## <a id="highlights"></a>Highlights

</div>

- **Liquid Glass & Frosted Glass UI** — split floating navigation bar with an expanding bottom search pill, 3D chromatic-aberration selection lens, always-visible glass brand mark, and solid slide-up player motion.
- **Native Paid Streaming Sources** — built-in Kotlin/JVM support for **Tidal** (native MPEG-DASH for Hi-Res FLAC & Dolby Atmos with instant seeking), **Qobuz**, and **Deezer**, alongside YouTube Music and local libraries.
- **Editorial Replay '26** — Apple Music-inspired Replay page tinted dynamically by your #1 artist, year/month filtering, tap-to-switch hours & minutes, one-tap save-as-playlist, and true edge-to-edge full-screen Stories.
- **Apple Music-Style Pinned Library** — 3-column mosaic of pinned albums and playlists right at the top of your Library for instant access.
- **Custom Octva Icon Suite** — monochrome (light default on prod, dark), indigo, liquid glass, 8-bit, terminal, CD, cassette, and a developer-exclusive **Blueprint** default on `dev`, all crafted in **Samsung One UI**, **Pixel**, and **iOS** shapes.

---

<div align="center">

## <a id="audio--playback"></a>Audio & Playback

<table>
  <tr>
    <td width="50%" valign="top">

#### Audiophile Engine
- **Hi-Res Lossless & Dolby Atmos** — native FLAC, ALAC, and E-AC-3 JOC playback with tappable quality & source badges.
- **Bit-Perfect USB Exclusive Output** — sends lossless audio directly to USB DACs untouched.
- **Automix & Gapless Crossfade** — beat-matched DJ transitions with smooth tempo ramps and EQ/filter lanes.
- **Offline Downloads & Local Music** — full metadata embedding, WebDAV/SMB support, and smart track buffering.

    </td>
    <td width="50%" valign="top">

#### Lyrics & Experience
- **Word-Synced Lyrics** — screen-centered focus, per-song timing offset, live translation, and multi-provider fallback.
- **Animated Album Canvas** — motion artwork on the Now Playing screen with dynamic mesh palettes.
- **Accounts & Scrobbling** — Google/YouTube Music sync, Spotify playlist import, Discord Rich Presence, Last.fm, and ListenBrainz.
- **Per-Network Quality & Controls** — separate Wi-Fi/mobile caps, playback speed, sleep timer, and system equalizer.

    </td>
  </tr>
</table>

</div>

---

<div align="center">

## <a id="download"></a>Download

Get the latest signed APK from [**GitHub Releases**](https://github.com/fvkinGordo/Octva/releases/latest).

</div>

- **`arm64-v8a`** — recommended for almost all modern Android phones (smaller download).
- **`universal`** — works on any supported Android 10+ device if you're unsure about your CPU architecture.

---

<div align="center">

## <a id="build"></a>Build from Source

</div>

Requires **JDK 17** and the **Android SDK** (API 36/37).

```bash
# Prod debug build (installs as com.fvkingordo.octva)
./gradlew :app:assembleProdDebug -Poctva.bundleWear=false

# Dev build with Blueprint default icon (installs side-by-side as com.fvkingordo.octva.dev)
./gradlew :app:assembleDevDebug -Poctva.bundleWear=false

# Minified R8 release build (uses keystore.properties if present)
./gradlew :app:assembleProdRelease
```

---

<div align="center">

## <a id="credits"></a>Credits

</div>

- **[BitChord](https://github.com/TeamBitChord/BitChord)** & **[Kusha (`kushagrasinghx`)](https://github.com/kushagrasinghx)** — creator and upstream base of this project. All core architecture, playback engine, and foundational features originate from BitChord.
- **[binimum](https://github.com/binimum/am-lyrics)** — Apple Music-style lyrics animation reference.
- **[Mornye](https://github.com/mornyeapp/Mornye)** — USB bit-perfect exclusive audio reference.
- All open-source lyrics providers and contributors of the upstream BitChord repository.

---

<div align="center">

## <a id="disclaimer"></a>Disclaimer

</div>

Octva does not host or distribute any copyrighted audio. All media is streamed directly from third-party services using the user's own accounts and connections.
