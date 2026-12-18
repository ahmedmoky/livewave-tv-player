<div align="center">

<img src="docs/screenshots/icon.png" width="96" alt="LiveWave icon">

# LiveWave

**A light, fast live-TV player for Android TV. Load your M3U list from your phone and zap with the remote.**

About 1 MB. Built from scratch in Kotlin with Media3 ExoPlayer. Arabic interface.

[![Download APK](https://img.shields.io/badge/Download-APK-8b5cff?style=for-the-badge&logo=android&logoColor=white)](https://github.com/ahmedmoky/livewave-tv-player/releases/latest/download/LiveWave.apk)
&nbsp;
[![Website](https://img.shields.io/badge/Website-livewave--iptv.web.app-1f6feb?style=for-the-badge)](https://livewave-iptv.web.app/livewave)

![Version](https://img.shields.io/github/v/release/ahmedmoky/livewave-tv-player?label=version)
![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white)
![Media3](https://img.shields.io/badge/Media3-ExoPlayer-34A853)
![Size](https://img.shields.io/badge/APK-1.1%20MB-informational)
![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white)

<img src="docs/screenshots/banner.jpg" width="80%" alt="LiveWave banner">

</div>

> **Bring your own list.** LiveWave is a player only. It ships with no channels.
> You load your own M3U playlist or Xtream Codes M3U link.

<div dir="rtl">

**بالعربي:** LiveWave برنامج خفيف جدًا للقنوات المباشرة على تلفزيونات أندرويد، حجمه حوالي 1 ميجا. بترفع قايمة القنوات من الموبايل بالـ QR، وبتقلّب بالريموت بسرعة. بيجيب لوجو لكل قناة ودليل البرامج لوحده، وفيه مفضلة وترتيب ومجموعات. البرنامج مافيهوش أي قنوات، بيشغّل قايمتك أنت بس.

</div>

---

## Contents

- [Screenshots](#screenshots)
- [Features](#features)
- [Load your channel list](#load-your-channel-list)
- [Remote control](#remote-control)
- [Install on the TV](#install-on-the-tv)
- [Build from source](#build-from-source)
- [Project layout](#project-layout)
- [Disclaimer](#disclaimer)

## Screenshots

| Channels with logos | Programme guide on the list |
| --- | --- |
| ![Channel list](docs/screenshots/channels.jpg) | ![Guide](docs/screenshots/epg.jpg) |
| **Channel bar while watching** | **Player controls** |
| ![Channel bar](docs/screenshots/bar.jpg) | ![Player controls](docs/screenshots/player-controls.jpg) |
| **Groups** | **Programme details** |
| ![Groups](docs/screenshots/group-icons.jpg) | ![Programme info](docs/screenshots/programme-info.jpg) |
| **Channel options** | **Settings** |
| ![Options](docs/screenshots/options.jpg) | ![Settings](docs/screenshots/settings.jpg) |

## Features

### Made for the remote
- The channel list floats over the picture, so you never lose what you are watching
- **Up / Down** for channels, **Left / Right** for groups
- While watching, **Left / Right** zaps straight to the next channel
- Colour keys for **favourites, guide, sort and groups**
- Holding Left / Right scrolls quickly without opening every channel on the way

### Logos and guide, automatically
- **A logo for every channel:** from your list, from the guide, or from the open
  [iptv-org](https://github.com/iptv-org) database matched by channel name
- **Programme guide (EPG)** from your provider's XMLTV, with progress bars and minutes left
- **Outside guide** from epgshare01 (beIN, Arabic and Gulf channels) for lists that have none,
  matched by channel name even when names carry extras like `4K`, `HD`, `FHD` or `PREMIUM`
- Choose the guide source in Settings: automatic, provider only, or outside only

### Smooth live playback
- Media3 ExoPlayer with **Dolby Atmos**, **HDR10** and 4K support when the TV has it
- Buffer size and aspect ratio (fit, zoom, stretch, 16:9, 4:3) in Settings
- A stream that drops reopens by itself
- Starts on the last channel you watched

### Light and quick
- About **1 MB**, plain Android Views, no heavy UI framework
- Logo and guide data are cached, so the app opens fast even with hundreds of channels
- Works well on entry-level TVs and boxes with 2 GB of RAM

## Load your channel list

No typing with the remote:

<p align="center"><img src="docs/screenshots/upload-qr.jpg" width="70%" alt="Upload page with QR code"></p>

1. Press **Menu** on the remote and choose **رفع قائمة قنوات** (upload a channel list). It shows a QR code and an address on your home network.
2. Scan the QR with your phone, or open the address on a computer on the same Wi-Fi.
3. Choose your `.m3u` file or paste your M3U link. The channels appear on the TV right away.

## Remote control

| Key | In the list | While watching |
| --- | --- | --- |
| Up / Down | Previous / next channel | Open the list |
| Left / Right | Previous / next group | Previous / next channel |
| OK | Play | Show the channel bar |
| Long OK | Channel options | Player controls |
| Red | Add to favourites | |
| Green | Programme guide | |
| Yellow | Sort | |
| Blue | Groups | |
| Menu | Settings | Settings |

## Install on the TV

1. On the TV, install **Downloader** from the Play Store.
2. Open this link in it:
   `https://github.com/ahmedmoky/livewave-tv-player/releases/latest/download/LiveWave.apk`
   (or the short link `livewave-iptv.web.app/l`).
3. Allow Downloader to install unknown apps, then install.
4. Open LiveWave and upload your list as shown above.

Tested on a TCL Android TV.

## Build from source

Requirements: JDK 17 and the Android SDK (compileSdk 34).

```bash
./gradlew assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`. No API keys are needed.

## Project layout

| File | What it does |
| --- | --- |
| `MainActivity.kt` | Player, channel list, zapping, remote keys |
| `Ui.kt` | List, channel bar, menus and settings views |
| `Store.kt` | M3U parsing, saving, favourites and preferences |
| `Epg.kt` | XMLTV guide, outside guide, logo database and matching |
| `UploadActivity.kt`, `UploadServer.kt` | QR screen and the small upload web page |

Changes for each version are in [CHANGELOG.md](CHANGELOG.md).

## Related

- [Moky IPTV Player](https://github.com/ahmedmoky/moky-iptv-player): a Netflix-style player for
  films, series and live TV, by the same author.

## Disclaimer

LiveWave does not provide, host or sell any channels or streams. Use it only with playlists and
subscriptions you have the right to watch.
