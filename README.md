<div align="center">

<img src="docs/icon.svg" width="140" alt="sottp icon">

# sottp

An IPTV player for Android TV: add a link to an m3u playlist, pick a channel, watch.<br>
No accounts, no ads, no analytics, no built-in channels.

<img src="docs/channels.jpg" width="49%" alt="Channel list with the TV guide"> <img src="docs/player.jpg" width="49%" alt="Watching a channel">

</div>

Version 0.6 has playlists, a dense channel list with the TV guide and the video in the corner, the archive of past
programmes, and playback that looks for a way to show the channel. What comes next
is in [SPEC.md](SPEC.md) (in Russian).

## What works

- Playlists by link: several of them, refresh, delete, switch. A failed refresh keeps the old channels.
- m3u and m3u8 lists in UTF-8 or Windows-1251, plain or gzip. A link to a single HLS stream becomes one channel.
- Groups, logos, channel numbers, `User-Agent` and `Referer` set by the playlist.
- TV guide (XMLTV, plain or gzip) from the link in the playlist or one typed in Settings: what is on, progress,
  description, the next three days. Channels are matched by `tvg-id`, then by name. What the playlist has no guide for is
  looked up in a common one: `guideUrl=<XMLTV links, separated by commas>` in `local.properties` when building.
- Archive: what was on in the last days, if the provider keeps it and the playlist says so (`timeshift`, `tvg-rec`,
  `catchup`, `catchup-days`, `catchup-source`). Past programmes are above the current one in the programme of the channel.
- HLS, MPEG-TS, RTSP and RTMP, over `http://` too.
- A channel counts as working when its first frame is on screen. If there is none in 10 seconds, the next way is
  tried: the hardware decoder, the software one, then libVLC. What worked is remembered for the channel. Settings can
  fix one of them for all channels.
- A stream that breaks off is opened again after 1, 3 and 10 seconds.
- If nothing helps, the app says why, offers the button most likely to help, and shows the technical details.
  Addresses are never shown or logged: they can hold a personal key.

## The remote

The app starts with the last channel. A list takes the whole screen and the video goes on in the corner. There is one
list at a time, and Left and Right move between them: main menu, groups, channels. The buttons work as in OTT-play.

| Button | Watching | In the menu |
|---|---|---|
| OK | Open the channels | Open the channel or the group |
| Left | Open the groups | Channels, then groups, then main menu |
| Right | Show or hide what is on | Main menu, then groups, then channels, then the programme of the channel |
| Left, Right in the archive | Back, forward 30 seconds; hold to go further | |
| Guide | Open the programme | Close it |
| Up, Down | Next, previous channel of the group | Move |
| Channel +/− | Next, previous channel | The same |
| Digits | Go to the channel number in the group | The same |
| Menu or yellow | Main menu: playlists, settings, exit | Close it |
| Blue | Open the groups | Close them |
| Info | Show or hide what is on | |
| Back | Hide what is on; from the archive to live; twice to exit | From the channels to the groups, then to the video |

## Install

Android 8.0 or newer, 32-bit or 64-bit. Turn on Developer options and USB or wireless debugging on the TV, connect
with `adb connect <TV address>:<port>`, then:

```bash
adb install -r installers/sottp-0.6.0-Android.apk
```

Or copy the APK to a USB stick and open it on the TV with a file manager.

A long link is easier to type from a phone: the remote in the Google TV app has a keyboard that can paste.

## Build

On a Mac, without Android Studio. Needs JDK 17 (`brew install openjdk@17`) and the Android command line tools
(`brew install --cask android-commandlinetools`) with platform 37.0 and build tools.

```bash
ci-cd-exec/build.sh
```

It installs the tools that are missing, **deletes the old build first**, builds a new one from `main` and cleans up after itself. Downloaded packages and compiled libraries stay for the next build.

The result is `installers/sottp-<version>-Android.apk`, one file for `armeabi-v7a` and `arm64-v8a`. The version is
`appVersion` in `gradle.properties`.

The APK is signed with `release.jks` and `keystore.properties` in the root folder. They are not in git: keep a copy
elsewhere, because without them a new version will not install over the old one. For the very first build ever,
`ci-cd-exec/build.sh --new-key` makes them.

| Folder | What |
|---|---|
| `app/` | Start and screens for the remote |
| `core/` | Playlists, database, settings |
| `player/` | Playback |

## Release

Raise `appVersion` in `gradle.properties`, commit, then:

```sh
ci-cd-exec/push.sh             # or: ci-cd-exec/push.sh "Notes"
```

It pushes `main` and publishes the APK as release `v<version>` on both git servers, `origin` (Forgejo) and `origin-gh` (GitHub). If `installers/` has no build of this commit, it builds first. Without new notes, the message of the commit that set the version is used. If the version is out already and the app has not changed, only the code is pushed. It needs `jq` and a signed-in `gh`.

Forgejo and this Mac keep only the latest release, GitHub keeps all of them.

## Known limits

- Checked on an emulator only (Android 16, arm64). Not yet run on a real TV or as a 32-bit app.
- RTSP, RTMP, Windows-1251 and gzip lists are written but have not been tried on real ones.
- libVLC passes on only the `User-Agent` and `Referer` of a channel, no other headers. It decodes in software, so 4K
  may be too much for the TV.
- libVLC with the video in the corner has not been checked. In one test with libVLC a live channel did not start.
- libVLC makes the APK large: about 43 MB.
- Archive: tried with one provider, whose playlist has `timeshift` only. The `catchup` kinds are written but have not
  been tried. A channel can be marked as having an archive when the provider has none for it. No pause yet. With libVLC
  a recording may start at its end.
- Audio tracks, subtitles, favourites, search and adding by QR code or file are not there yet.
- Playlist links are encrypted with a key from the Android Keystore. Channel addresses are stored in the app's
  private database as they are, so that lists of thousands of channels stay fast.

## Licenses

- Playback: [Media3](https://github.com/androidx/media), Apache License 2.0, and
  [libVLC](https://code.videolan.org/videolan/vlc-android), LGPL 2.1 or later.
- Icons: [Material Symbols](https://github.com/google/material-design-icons), Apache License 2.0.
- Screenshots: sample channels with a public TV guide; the picture is from *Big Buck Bunny*, © Blender Foundation, [CC BY 3.0](https://peach.blender.org/about/).
