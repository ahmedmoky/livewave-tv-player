# Smart List TV - Changelog

## 1.2.2 (versionCode 5) - 2026-12-12 - programme guide from an outside source
- New free guide source for Arabic channels: epgshare01.online (beIN/Al Kass, Gulf and Arabic channels incl. MBC, Egyptian, news and Islamic channels, Saudi). Used for the channels the list's own guide (server xmltv.php / url-tvg) does not cover. Files kept 6 h like the server guide; the parse result is cached.
- Matching by channel name, because lists like the user's carry tvg-id="EPG N/A": decorations are ignored (superscripts like ⁴к / ᴴᴰ, PREMIUM, FHD/HD/HEVC, "SAU:" prefixes, "_DIGITAL_Mono_AR"), so "BEIN SPORTS 1⁴к PREMIUM" finds "beIN_SPORTS1_DIGITAL_Mono_AR". Arabic titles are preferred when a programme has several languages. On the Aroma test list: 118 of 768 channels matched (beIN, Al Kass, MBC, Egyptian, news, sport, Islamic); Netflix/OSN/Shahid-style 24/7 channels have no guide anywhere.
- tvg-id values like "EPG N/A" (or one id on more than 8 channels) are treated as no id.
- Settings: new row "مصدر الدليل" — automatic (server, then outside source), server only, outside source only. The guide row shows how many channels came from each.
- External guide icons also serve as channel logos when the list has none.

## 1.2.1 (versionCode 4) - 2026-12-11 - live speed and fixes
- Faster start of a channel: .ts streams may start on any key frame and frames are found without access-unit markers (same settings as Moky), and with the normal buffer a channel starts moving after 1 s of data instead of 1.5 s.
- A live channel whose server closes the stream no longer freezes for good: it is opened again (up to 3 tries, at the live edge). Retries after an error also restart at the live edge, and a retry left over from a channel already left no longer touches the new one.
- Holding Right/Left (or CH+/CH-) runs through channels with the bar only and opens the stream of the channel you stop on (0.4 s), instead of one server connection per channel passed. A single press still opens at once.
- Programme guide and logo database: downloaded with OkHttp (faster with this kind of server), worked on at low priority so they do not take the CPU from the channel starting, and their parsed results are kept, so a start no longer parses the whole guide file and the 14 MB logo database again.
- One shared HTTP client for player, guide and logos; buffer capped at a quarter of the app's memory (max 64 MB) for the weak TV.
- Fix: the channel list could crash when the shown group disappeared (e.g. "All channels" hidden).
- Logo tiles no longer allocate a new drawable for every row on every refresh.
- Upload path unchanged (UploadActivity.kt, UploadServer.kt, Store.kt untouched).

## 1.2 (versionCode 3) - 2026-11-28 - new name: LiveWave
- New name **LiveWave** (live TV only) and a new original icon and TV banner: a glowing red "live" dot with cyan/violet/pink broadcast waves on a navy-violet background; the banner shows the name under/next to the emblem. Package id unchanged, so data and lists are kept.
- While watching, Right/Left switch to the next/previous channel (CH+/CH- too). Up/Down open the channel list. In the list, Right/Left still change group.
- Channel logos in the list and in the channel bar: from the list (tvg-logo) first, then the programme guide's channel icons, then the open iptv-org logo database (matched by cleaned channel name, downloaded once a week, read as a stream so it stays light). A logo shared by more than 3 channels (a flag, a package logo) is used only when nothing better is found. No logo: two letters on a coloured tile. Logos sit on a light tile so dark ones stay readable.
- Every group has an icon that says what it holds (sport, news, kids, Islamic, music, radio, documentary, films, series, 4K, country flags, favourites, all channels).
- Upload moved to Settings only (approved by the user): the "رفع قنوات" group is gone and MENU now opens Settings, whose "رفع قائمة قنوات" row opens the same upload screen. The upload screen, web page, server, ports and list saving/parsing are unchanged (UploadActivity.kt, UploadServer.kt, Store.kt untouched; the web page still says "Smart List TV").
- minSdk 23 -> 24. New dependency: Coil (images).


## 1.1 (versionCode 2) - 2026-11-28
Redesign inspired by the reference screenshots (original design, no files, logo or text copied from Smart IPTV).
- Look: dark navy backdrop, glass panels (see-through dark gradient, soft corners, light rim), a tab with the group name above the list and a colour-key legend under it. Selected row is a light band.
- Channel list rows: number, favourite star, bold channel name, current programme in yellow, minutes left (+N) and a small programme progress gauge.
- Groups: Left/Right still switch group (unchanged). New virtual groups first: Favourites (when any) and All channels (can be hidden in Settings).
- Options (long OK on a channel): Info, add/remove favourite, programme guide, sort A-Z / list order, All channels, Groups, external player, Settings.
- Colour keys: red favourite, green guide, yellow sort, blue groups. INFO opens the programme info.
- Programme guide (EPG): read from the list header (url-tvg) or, for Xtream-style links, from the same server's xmltv.php. Cached 6 h, only the list's channels kept. Channel guide sheet with times; OK on the current programme plays it.
- Channel bar while watching (reference style): programme progress line, number and name, stream details (resolution, HDR kind, audio kind), now/next with times and minutes, clock, favourite star, Live/Paused. Auto-hides (3/5/8/10 s setting).
- Player controls (long OK while watching): previous/next channel, pause/play, audio track, subtitles, aspect ratio, favourite, guide, channel list. Buttons only appear when they work (audio only with 2+ tracks, subtitles only with text tracks, guide only with data). Media keys play/pause/stop/next/previous work everywhere.
- Aspect modes: fit, zoom, stretch, 16:9, 4:3.
- Settings: resume last channel, EPG on/off and refresh, sort, All-channels group, bar time, aspect, buffer size (small/normal/large), prefer Dolby/Atmos audio, panel style (glass / solid lighter), upload a list, version.
- BACK closes the top layer first (sheet, info, list, controls, bar) before leaving.
- Upload path untouched: UploadActivity.kt, UploadServer.kt, Store.kt and AndroidManifest.xml are byte-identical to 1.0. MENU still opens the upload screen and the "رفع قنوات" group is still there. No new permissions.
- Not done: background blur (this TV reports no blur support, and in-window blur over video is not possible) — the "solid" panel style is the light fallback. "Set timer"/reminders and recording from the reference are not supported.


## 1.0 (versionCode 1) - 2026-11-27
- New light live-TV player for a small M3U list (package `tv.mazaj.smartlist`, installs next to Moky).
- One screen: the video fills it; OK opens the channel list over it. Left/Right switch group (wraps around, dots show where you are), Up/Down pick a channel, OK plays, Back closes the list. While watching, Up/Down change channel and Left/Right open the list on the next/previous group.
- Groups come from `group-title` in the M3U (or `#EXTGRP`). The last channel opens automatically on start.
- Upload from a computer or phone: the TV runs a tiny web page (shown as a QR code and an address such as http://192.168.8.9:8080). Send an M3U file or paste a list link; it is saved on the TV and the app reloads it at once. First start with no list opens the upload screen. MENU key opens it any time.
- Playback: ExoPlayer with hardware decoding, Dolby Atmos (E-AC3 JOC), Dolby Digital/Plus, TrueHD and DTS audio preferred when a channel offers them, Dolby Vision / HDR10 / HDR10+ / HLG passed to the TV (window colour mode set to HDR). The info bar names what a channel carries (resolution, HDR kind, audio kind).
- Auto-retry (3 times) when a stream drops. VLC user agent for providers that need it.
- Not done / not verified: HDR and Atmos could not be seen on the test channels (they are SD H.264/AAC); the TV itself reports support for HDR10, HLG, HDR10+, Dolby Vision and Atmos (E-AC3 JOC).
