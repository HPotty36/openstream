<div align="center">

<img alt="OpenStream — YouTube, CHZZK and Twitch in one Android app, without an account" src=".github/assets/banner-en.png" width="100%">

<br>

**An Android app for watching YouTube, CHZZK, Twitch and VK Video without signing in**<br>
The home screen shows only what your subscribed channels uploaded. Comments and live chat can be translated with Claude.

[![Release](https://img.shields.io/github/v/release/HPotty36/openstream?style=flat-square&color=FF6B5E&label=release)](https://github.com/HPotty36/openstream/releases/latest)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](#install)
[![Platforms](https://img.shields.io/badge/YouTube%20%C2%B7%20CHZZK%20%C2%B7%20Twitch%20%C2%B7%20VK-no%20login-111111?style=flat-square)](#features)
[![Claude](https://img.shields.io/badge/translation-Claude-D97757?style=flat-square&logo=claude&logoColor=white)](#turning-translation-on)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#building)
[![License](https://img.shields.io/badge/license-GPL--3.0-blue?style=flat-square)](LICENSE)

[**Get the APK**](https://github.com/HPotty36/openstream/releases/latest) · [Install](#install) · [Features](#features) · [Translation](#turning-translation-on) · [Building](#building) · [한국어](README.md)

</div>

<br>

![Home, video, search and settings screens](.github/assets/gallery-ko.png)

The interface is in Korean; translation targets Korean.

## Install

1. Download `openstream-x.y.z.apk` from the [latest release](https://github.com/HPotty36/openstream/releases/latest) and open it.
2. Allow "install unknown apps" for your browser or file manager when Android asks.

Requires Android 8.0 or later. Later versions install from **Settings → Update**: the app checks for a new release once a day and compares the downloaded file's size and SHA-256 with the release before installing.

## Features

### A home screen of subscriptions only
Uploads from the channels you subscribed to, newest first. No recommendations, no trending, no live streams from channels you do not follow. Channels that are live move to the front of the row at the top and open straight into the broadcast (hold one for its channel); **전체** next to it lists every subscription by platform, with a name filter. Shorts appear only for subscribed channels and are left out of search.

### Four platforms
| | Search | Videos | Live | Chat and comments | Download |
|---|---|---|---|---|---|
| **YouTube** | ✓ | ✓ | ✓ | comments, live chat | up to 1080p |
| **CHZZK** | ✓ | replays | ✓ | live chat | replays |
| **Twitch** | ✓ | past broadcasts | ✓ | live chat | — |
| **VK Video** | ✓ | ✓ | — | comments | MP4 at each quality |

All four are read without an account. Videos that need a login (age verification, memberships) do not play. Twitch past broadcasts are blocked in South Korea; a channel's videos tab says so, with how many are hidden.

VK Video is read with the token the VK Video app uses while signed out. Its search has no adult filter, so 18+ videos come up as they are. Many films and series are blocked in South Korea; lists mark them "한국에서 볼 수 없음" and opening one says why. VK's live broadcasts moved to a separate service (VK Video Live) and are not included; ended broadcasts show as ordinary videos.

### Translation
With an Anthropic API key, video titles and channel names that are neither Korean nor English show up in Korean from the start, with a button to see the original. Comments, video descriptions and channel descriptions get a translate button, and live chat is translated as it arrives while translation is on. Korean text is left alone. Translated titles are kept on the device and not sent again.

### Playback
- **Quality**: live streams and replays start at the highest quality the broadcast offers (usually 1080p60); a menu picks a lower one or automatic
- **Bottom player**: going back from a video shrinks it to a bar at the bottom, where it keeps playing while you use the other tabs and pages; tap the bar to open it again, X to close it. Opening another video replaces it
- **Chat in full screen**: a live stream watched full screen keeps its chat beside the picture; hidden, it comes back from a button at the top right of the video
- **Picture-in-picture** when you leave the app while a video plays; locking the phone keeps the sound going
- **Sound only** with the screen off or another app in front; while nobody sees the video only its sound is played, so a phone slowed down by a dark screen does not cut it
- **SponsorBlock** skips sponsor segments on YouTube
- **Double tap** the right half of a video to go 10 seconds forward, the left half to go back; more taps add 10 seconds each. Not on live streams
- **Resume** from where you stopped
- **Playlists**: YouTube, CHZZK and VK channel pages have a playlists tab. Played as a playlist, the next video starts five seconds after one ends; a bar under the video turns autoplay off or jumps to another video. Each playlist remembers how far you got, and saved ones collect in the library
- **Timestamps**: a time like "12:34" in the description or a comment jumps there
- **Chapters**: YouTube chapters are marked on the seek bar, the current one is named under the video, and tapping it opens a list to jump from
- **Links** in descriptions, comments and channel descriptions open YouTube, CHZZK, Twitch and VK videos and channels inside the app; a link with a time starts there (or seeks there, on the video you're watching), anything else opens in the browser
- **GIFs and emotes**: GIFs in YouTube comments and Twitch chat, and emotes in YouTube, Twitch and CHZZK chat, show as pictures and move when they're animated; chat translation leaves emotes out
- **Keyboard**: Space/K play-pause, J/L/←/→ seek 10 s, F full screen

### Downloads
Videos are saved to `Download/OpenStream` and play from the library. YouTube's separate video and audio streams are joined into one MP4 without re-encoding; CHZZK and VK hand over complete MP4s at the quality you pick. A download that fails gets a **retry** button in the library.

### Subtitles
Korean subtitles for downloaded Japanese videos. **자막 만들기** on a video in the library's download list puts it in a queue that keeps running with the app closed.
- **Transcription** on the phone with Kanaria (sherpa-onnx). The speech model (about 290 MB) is downloaded once, the first time. Stretches drowned out by a cheering crowd are transcribed too. On a OnePlus 8 an 8-minute video took about two minutes, translation included.
- **Translation** of the Japanese lines with Claude (Sonnet), at roughly $0.08 for a 13-minute video. Without an API key the video is transcribed and waits; saving a key carries on with the translation.
- **Text on screen**: captions and telops in the picture are read too. A still every three seconds goes to Claude (Haiku), and the translation shows at the top of the picture, clear of the speech at the bottom. A caption that only writes out what is being said is left to the speech subtitle. A switch in the settings turns it off.
- **Glossary** in **설정 → 자막 → 용어집**: Japanese and Korean spellings of names and words that come out wrong, used in transcription and translation. After a change, subtitles already made can be translated again without transcribing.
- **SRT files**: videos the app downloaded get an `.srt` of the same name next to them, so other players pick it up too. Videos from elsewhere get subtitles inside the app, and **영상 폴더에도 저장** puts the `.srt` beside them.
- **Other videos** open from **다른 영상 열기** in the download list or from another app's open and share menus, and can get subtitles the same way.
- **Charging only**: a switch in the settings to make subtitles only while the phone charges.
- **Making them again**: **자막 다시 만들기** on a video that has subtitles starts over from transcription, for subtitles made before the app got better at it.
- Japanese only for now. Stretches where speech was probably missed are counted as "빠진 구간".

### Importing subscriptions
Pick the zip from [Google Takeout](https://takeout.google.com) (YouTube subscriptions only) as it is. NewPipe's json and zip exports and this app's own backup are read too.

### Also
- **Tablets and external monitors**: side navigation, grids, and comments beside the video
- **Notifications** for new uploads and streams going live, checked every 30 minutes; off by default
- **Video menu**: a long press on a video in any list offers watch later, download and share
- **Sharing** from the video screen, the channel screen, or a long press on a channel or playlist sends the platform's own address (youtu.be, chzzk.naver.com, twitch.tv, vkvideo.ru); videos and replays can be shared from the moment you're at
- **Themes**: system, light, dark (pure black)
- **Backup** of subscriptions, watch later, history, saved playlists and the glossary to one file

## Turning translation on

1. Create an API key in the [Anthropic Console](https://console.anthropic.com).
2. Save it under **Settings → 번역**.

The key is encrypted with the Android Keystore and stays on the device; it is not written to backups. Only text being translated is sent to Anthropic: titles and channel names that are neither Korean nor English when they appear on screen, and comments, descriptions and chat when you translate them or turn chat translation on; for subtitles, the transcribed Japanese lines and the video's title, never the video or its sound. Usage is billed to your Anthropic account.

## Building

Needs Android Studio (JDK 17 or later) and the Android SDK.

```bash
git clone https://github.com/HPotty36/openstream.git
cd openstream
./gradlew testDebugUnitTest assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/`. Debug builds use a different app id (`dev.openstream.debug`), install next to the release build and do not receive updates. Checks that talk to the real services run only with `-Plive=true`.

## Notice

A personal hobby project, not affiliated with YouTube, NAVER (CHZZK), Twitch or VK. It reads public web responses, not official APIs, and can stop working without notice when a service changes. Videos and channel images in the screenshots belong to their owners.

YouTube is read with [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) (GPL-3.0); sponsor segments come from [SponsorBlock](https://sponsor.ajay.app). Subtitles are transcribed with [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache-2.0) and the [Kanaria v1.0](https://huggingface.co/Parakeet-Inc/kanaria) model (Apache-2.0). This repository is licensed under [GPL-3.0](LICENSE).
