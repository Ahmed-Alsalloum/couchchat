# CouchChat

A free, open-source **Kick** app for Google TV, Android TV and Fire TV where you can **write and speak in
chat from the couch**.

> **Unofficial.** CouchChat isn't made, endorsed or supported by Kick. "Kick" is a trademark of its owner.

## Install

1. On the TV, install **Downloader** (by AFTVnews) from the app store.
2. Let Downloader install apps: **Settings → Apps → Security & restrictions → Unknown sources → Downloader**.
3. Open Downloader and enter:

```
ahmed-alsalloum.github.io/couchchat/tv.apk
```

The link always has the newest version ([direct download](https://github.com/Ahmed-Alsalloum/couchchat/releases/latest/download/CouchChat.apk)). CouchChat also offers updates by itself.

## Chat with the remote

| Do this while watching | What happens |
| --- | --- |
| **Hold OK**, or OK → the pencil button | Opens the message box |
| **OK on the box** | Type with the TV's keyboard |
| **OK on the microphone** | Speak; your words appear as text. Check them, then press Send |
| **OK on an emote** | Adds it to the message |

The button in the corner of the box changes the language the microphone listens for.

## Everything else

Live streams with chat beside or over the video, 7TV emotes, followed channels, search, categories, past
broadcasts with chat replay, clips, multi-view, picture-in-picture, go-live alerts, quality control and more.

## Privacy

No ads, no analytics. Your Kick sign-in is stored encrypted on the TV and only sent to Kick. Details:
[PRIVACY.md](PRIVACY.md).

## Building

JDK 21 and Android SDK 37: `./gradlew assembleDebug testDebugUnitTest`

## Credits and license

[MIT](LICENSE). CouchChat is a modified version of **[Sidekick](https://github.com/DIRIKtv/sidekick)**
© DIRIKtv, which does the hard work of playing Kick on a TV. The layout is inspired by S0undTV; no S0undTV
code or artwork is used. Icons from [Phosphor Icons](https://phosphoricons.com) (MIT) and Material Icons
(Apache 2.0). Fonts: Figtree, Inter and Manrope ([SIL OFL 1.1](docs/licenses)).
