<div align="center">

<br/>
<br/>

<img src="Logo.png" alt="BitChord by fvkinGordo app icon" width="200" />

# BitChord by fvkinGordo

### Custom Android fork of [BitChord](https://github.com/TeamBitChord/BitChord)

<br/>

[![Latest release](https://img.shields.io/github/v/release/fvkinGordo/BitChord-by-fvkinGordo?style=for-the-badge&labelColor=0d1117)](https://github.com/fvkinGordo/BitChord-by-fvkinGordo/releases)
[![License](https://img.shields.io/github/license/fvkinGordo/BitChord-by-fvkinGordo?style=for-the-badge&labelColor=0d1117)](https://github.com/fvkinGordo/BitChord-by-fvkinGordo/blob/main/LICENSE)

<br/>

[**What's Different**](#whats-different) · [**Features**](#features) · [**Download**](#download) · [**Credits**](#credits) · [**Disclaimer**](#disclaimer)

</div>

<br/>

> [!IMPORTANT]
> **BitChord by fvkinGordo** is an independent personal fork of [BitChord](https://github.com/TeamBitChord/BitChord) by [Kusha (`kushagrasinghx`)](https://github.com/kushagrasinghx). It is not affiliated with, endorsed by, or connected to YouTube, Google, Tidal, Qobuz, Deezer, or Spotify in any way. Use it at your own discretion.

---

<div align="center">

<h1><a id="whats-different"></a>What's Different in This Fork</h1>

</div>

- **Refined Liquid Glass & Frosted Glass UI:**
  - **Split floating navigation bar** — 4-tab pill (Home, Explore, Radio, Library) paired with an independent circular Search button that morphs leftward into an inline bottom search pill and lifts cleanly above the keyboard.
  - **See-through glass brand mark** — always-visible BitChord logo in the top bar crafted from the active Liquid Glass (AGSL height-field refraction) or Frosted Glass material, paired with the Replay badge and seasonal holiday/New Year emblems.
  - **Solid slide-up player transition** — clean full-sheet player motion without artwork stretching, with a subtle bounded mini-player lift on open and close.
  - **Unobtrusive software update indicator** — no forced startup popups; a separate breathing circular update button beside the profile avatar flips on tap to open a larger backdrop-blurred changelog modal.
- **Native Paid Streaming Accounts (Kotlin/JVM):**
  - Built-in, zero-Python support for **Tidal** (including Hi-Res FLAC and Dolby Atmos fMP4), **Qobuz**, and **Deezer** with encrypted credential storage and smooth iOS-style login modals.
- **Opinionated UX & Playback Tweaks:**
  - Consistent liked-track star across search, albums, and playlists, plus long-press on the player star to add directly to playlists.
  - Cleaner Song Info sheet, cached playlist picker, breathing play button while loading, and Skip silence removed.

---

<div align="center">

<h1><a id="features"></a>Core Features (from BitChord)</h1>

<table>
  <tr>
    <td width="50%" valign="top">

#### Playback
- **Search, browse and play** anything available on YouTube Music.
- **Hi-Res lossless audio** — FLAC/ALAC from configured sources, with YouTube Music as fallback.
- **Smart Track Buffering** & **gapless playback with true crossfade** (0–12s).
- **Automix** — planner-driven DJ transitions with beat-matching and tempo-stretching.
- **Offline downloads** with embedded metadata and **local music library** integration.
- **Background playback** via a proper foreground media session.
- **Apple-like lyrics animation** — credit to [binimum](https://github.com/binimum/am-lyrics).

#### Connectivity & Accounts
- **Google account sign-in** for personalized feeds and library sync.
- **Spotify integration** — connect your account to play your playlists and Liked Songs.
- **Discord Rich Presence** — live track, artist, album and progress.
- **Scrobbling** to Last.fm and ListenBrainz.
- **Pluggable sources** and **HTTP / SOCKS5 proxy support**.

    </td>
    <td width="50%" valign="top">

#### Experience
- **Animated album canvas** — motion artwork on the now-playing screen.
- **Word-synced lyrics** from multiple providers ([lrc.red](https://lrc.red), [BiniLyrics](https://github.com/binimum), [BetterLyrics](https://github.com/better-lyrics/better-lyrics), [LyricsPlus](https://github.com/ibratabian17/YouLyPlus), [SimpMusic](https://github.com/maxrave-dev/SimpMusic), [Unison](https://unison.boidu.dev), [Megalobiz](https://www.megalobiz.com), [KuGou](https://www.kugou.com), [LRCLIB](https://lrclib.net), and [Genius](https://genius.com)).
- **Dynamic, artwork-driven theming** with Material 3 palettes.
- **Liquid Glass & Frosted Glass** translucent chrome.

#### Controls & Audio
- **Per-network audio quality** — separate quality ceilings for Wi-Fi and mobile data.
- **Playback speed control** (0.5×–2.0×) and **sleep timer**.
- **System equalizer** integration.
- **Bit-perfect USB exclusive output** — sends lossless tracks unchanged to USB DACs. Thanks to [Mornye](https://github.com/mornyeapp/Mornye) for the reference.
- **Stats for nerds** — codec, bit depth, sample rate, and source details.

    </td>
  </tr>
</table>

</div>

---

<div align="center">

<h1><a id="download"></a>Download & Build</h1>

Download signed APKs from the [Releases](https://github.com/fvkinGordo/BitChord-by-fvkinGordo/releases) page once published, or build locally from source:

```bash
./gradlew :app:assembleProdDebug -Pbitchord.bundleWear=false
```

</div>

---

<div align="center">

<h1><a id="credits"></a>Credits</h1>

</div>

- **[BitChord](https://github.com/TeamBitChord/BitChord)** & **[Kusha (`kushagrasinghx`)](https://github.com/kushagrasinghx)** — creator and upstream base of this project. All core architecture, playback engine, and upstream features come from BitChord.
- **[binimum](https://github.com/binimum/am-lyrics)** — Apple Music-style lyrics animation reference.
- **[Mornye](https://github.com/mornyeapp/Mornye)** — USB bit-perfect exclusive audio reference.
- All open-source lyrics providers and contributors of the upstream BitChord repository.

---

<div align="center">

<h1><a id="disclaimer"></a>Disclaimer & Legal Notice</h1>

BitChord by fvkinGordo is an independent third-party audio player and client. It is **not** associated with Google LLC, YouTube Music, Tidal, Qobuz, Deezer, Spotify, or any of their parent companies.

* **No Media Hosting:** This app does not host, upload, or store copyrighted music files. It operates strictly as an interface for local device storage and user-authenticated or public-facing streaming APIs.
* **Fair Use & API Usage:** Created for personal, educational, and fair-use purposes. The user is responsible for complying with local laws and third-party Terms of Service.
* **Copyleft:** Free software licensed under the **GNU General Public License v3.0 (GPLv3)**. See [LICENSE](LICENSE) for details.

</div>
