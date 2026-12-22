# ⚡ VELOCITY

> **Turbo-charged Android Download Manager, Ad-Blocking Smart Browser & Dual-Pane File Manager** — wrapped in an Obsidian NeoPOP interface.

[![CI](https://github.com/SacredNerd/VelocityDM/actions/workflows/ci.yml/badge.svg)](https://github.com/SacredNerd/VelocityDM/actions/workflows/ci.yml)
[![Release](https://github.com/SacredNerd/VelocityDM/actions/workflows/release.yml/badge.svg)](https://github.com/SacredNerd/VelocityDM/actions/workflows/release.yml)
[![Latest Release](https://img.shields.io/github/v/release/SacredNerd/VelocityDM?style=flat-square&color=00FF9D)](https://github.com/SacredNerd/VelocityDM/releases/latest)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg?style=flat-square)](LICENSE)

[**⬇️ Download Latest APK**](https://github.com/SacredNerd/VelocityDM/releases/latest) · [**📦 All Releases**](https://github.com/SacredNerd/VelocityDM/releases)

---

## 📸 Screenshots

| Turbo-Merge Downloads | Smart Download Sheet | YouTube & Social (`yt-dlp`) |
| :---: | :---: | :---: |
| <img src="docs/screenshots/01-downloads-turbomerge.jpg" width="230" alt="Downloads Dashboard"/> | <img src="docs/screenshots/02-download-sheet.jpg" width="230" alt="Smart Download Sheet"/> | <img src="docs/screenshots/04-social-ytdlp-sheet.jpg" width="230" alt="Social Media Formats"/> |
| **Live Wi-Fi + Cellular aggregation** | **Resumable badge & Clock Schedule** | **4K / HD / MP3 format pills** |

| Smart Browser + uBlock | Dual-Pane File Manager | Music Player & Synced Lyrics |
| :---: | :---: | :---: |
| <img src="docs/screenshots/06-browser-menu.jpg" width="230" alt="Smart Browser Menu"/> | <img src="docs/screenshots/08-file-manager-dual-pane.jpg" width="230" alt="Dual-Pane File Manager"/> | <img src="docs/screenshots/10-music-lyrics.jpg" width="230" alt="Music Player Synced Lyrics"/> |
| **uBlock Origin, Sniffer & Grabber** | **Split-pane P1/P2 explorer** | **Karaoke-synced `.lrc` lyrics** |

<details>
<summary><b>More screenshots (Expanded options, Video Player, Metadata Editor & Settings)</b></summary>
<br/>

| Expanded Sheet Options | Browser Home | File Tree Explorer | Music Player |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/03-download-sheet-options.jpg" width="190" alt="Download Options"/> | <img src="docs/screenshots/05-browser-home.jpg" width="190" alt="Browser Home"/> | <img src="docs/screenshots/07-file-manager.jpg" width="190" alt="File Manager"/> | <img src="docs/screenshots/09-music-player.jpg" width="190" alt="Music Player"/> |

| Metadata & Lyrics Editor | Settings: Network & Queue | Settings: Storage & Trash | Settings: Browser & uBlock |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/11-music-metadata-editor.jpg" width="190" alt="Fix Metadata"/> | <img src="docs/screenshots/14-settings-network-queue.jpg" width="190" alt="Settings Network & Queue"/> | <img src="docs/screenshots/15-settings-storage.jpg" width="190" alt="Settings Storage & Archives"/> | <img src="docs/screenshots/16-settings-browser-adblock.jpg" width="190" alt="Settings Browser & Ad Blocker"/> |

| Video Player | Video Track Menu |
| :---: | :---: |
| <img src="docs/screenshots/12-video-player.jpg" width="320" alt="Video Player"/> | <img src="docs/screenshots/13-video-player-menu.jpg" width="320" alt="Video Track Menu"/> |

</details>

---

## 🚀 Why Velocity?

- **⚡ Turbo-Merge (Wi-Fi + Mobile Data Aggregation)**
  Combines Wi-Fi and Cellular links simultaneously with **dynamic work-stealing** — fast interfaces automatically pick up chunks from slower ones instead of sitting idle. Includes a live per-link speed HUD and optional Cellular data cap.
- **⬇️ Universal Download Engine (`aria2c` + Multi-Part HTTP)**
  Up to 16 parallel connections, automatic Range fallback, pause/resume across restarts, download scheduler windows, global speed caps, and auto-retry on network drops.
- **🧲 Full BitTorrent & Magnet Support**
  Stream-friendly sequential piece ordering, selective file picking inside torrents, and multi-path tracker/peer relay.
- **🌐 Smart Browser with uBlock Origin**
  Built-in `uAssets` / EasyList / EasyPrivacy ad & tracker blocking, optional adult-site filter, private tabs, site grabber, and one-tap media sniffing.
- **🎬 Social & Stream Extraction (`yt-dlp` + `FFmpeg`)**
  Pick resolutions or audio-only (`MP3` / `M4A`) directly in the download sheet, or preview streams in-app before downloading.
- **🗂️ Power File Manager & Built-in Viewers**
  Dual-pane explorer, swipe/trash bin with fast restore, dot-prefix hide/unhide, `ZIP` / `RAR` / `7Z` / `TAR` browsing & extraction, disk map, plus built-in Video, Audio (with synced `.lrc` lyrics), Image, PDF, Code, and APK/split-APK viewers.

---

## 📲 Installation

1. Grab the APK matching your phone from [**GitHub Releases**](https://github.com/SacredNerd/VelocityDM/releases/latest) (most modern phones use **`arm64-v8a`**; if unsure, grab **`universal`**).
2. Enable **Install unknown apps** when prompted.
3. Grant **Notifications** and **Unrestricted Battery** on first launch so long downloads and background music aren't killed by Doze.

---

## 🛠️ Build From Source

```bash
git clone https://github.com/SacredNerd/VelocityDM.git
cd VelocityDM

# Run all unit tests
./gradlew testDebugUnitTest testFullDebugUnitTest

# Build debug APK
./gradlew assembleFullDebug

# Build signed release APKs (copy keystore.properties.example -> keystore.properties first)
./gradlew assembleFullRelease
```

---

## ✨ Inspiration & Credits

- **Net-Merge** — inspiration for the dual-link Wi-Fi + Cellular network aggregation engine (`engine-netmerge`).
- **X-plore** — inspiration for the dual-pane file manager & explorer workflow (`feature-filemanager`).

---

## 📄 License

Licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE) for details.
