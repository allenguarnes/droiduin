# App Compatibility List

Apps and games confirmed to run on Droiduin. This list is community-maintained and reflects real-world testing; results can vary as apps update or as Droiduin changes.

> [!NOTE]
> In addition to the entries below, 49 open-source F-Droid apps are checked automatically for startup and first-frame rendering by [`tests/compat/survey.sh`](../tests/compat/survey.sh).

## Status legend

| Status | Meaning |
|---|---|
| **Working** | Launches and core features work as expected. |
| **Partial** | Launches and is usable, with known caveats noted in the **Notes** column. |
| **Launches** | Starts and reaches its main screen; full sign-in or in-app usage not yet verified. |

## Apps

Sorted alphabetically by name.

| App | Package | Status | Requirements | Tested on | Notes |
|---|---|---|---|---|---|
| Aurora Store | `com.aurora.store` | Working | None | 0.2.3 | Grant **Install other apps** in Droiduin Hub to install APKs. |
| Bitwarden | `com.x8bit.bitwarden` | Working | None | 0.2.3 | Password vault and autofill. |
| Brave | `com.brave.browser` | Working | None | 0.4.0 | Web browsing, URL/search bar, and video playback (including YouTube) work. |
| F-Droid | `org.fdroid.fdroid` | Working | None | 0.2.3 | Grant **Install other apps** in Droiduin Hub to install APKs. |
| Facebook | `com.facebook.katana` | Working | None | 0.2.3 | Feed, browsing, and core features work with no issues found so far. |
| Firefox | `org.mozilla.firefox` | Working | None | 0.4.0 | Gecko rendering and video/audio playback (AV1, VP9, H.264, Opus) work. |
| Google Calculator | `com.google.android.calculator` | Working | None | 0.2.3 | Full functionality. |
| Google Chrome | `com.android.chrome` | Working | microG (optional, for Google account sync) | 0.4.0 | Web browsing, Google account sign-in, and video playback work. |
| Google Drive | `com.google.android.apps.docs` | Working | microG | 0.2.3 | Account sign-in and browsing files work. |
| Google Keep | `com.google.android.keep` | Working | microG | 0.2.3 | Notes sync and editing work. |
| Google Maps | `com.google.android.apps.maps` | Working | microG | 0.2.3 | Map rendering, search, and location work. |
| Google Photos | `com.google.android.apps.photos` | Working | microG | 0.2.3 | Photo browsing and library sync work. |
| Google Translate | `com.google.android.apps.translate` | Working | None | 0.2.3 | Translation works. |
| Grab | `com.grabtaxi.passenger` | Working | ARM translation, microG | 0.2.3 | Runs with ARM translation (some native libraries are ARM-only). |
| ibisPaint X | `jp.ne.ibis.ibispaintx.app` | Working | None | 0.2.3 | Drawing and canvas work. |
| Instagram | `com.instagram.android` | Working | None | 0.2.3 | Feed, posts, and reels. |
| KeePassDX | `com.kunzisoft.keepass.free` | Working | None | 0.2.2 | Android Autofill and Credential Manager passkeys work. |
| Lazada | `com.lazada.android` | Working | ARM translation | 0.2.3 | Browsing and shopping work. |
| Messenger | `com.facebook.orca` | Working | ARM translation | 0.2.3 | Login and messaging work; chat bubbles are buggy, and the Gallery, `+`, and Emoji bottom panels do not open yet. |
| Mihon | `app.mihon` | Working | None | 0.2.3 | Extensions and manga reader work. |
| Mochy | `com.mochy.mochymusic` | Launches | None | 0.4.7 | Home feed and the bundled Essentials pack's providers load with the fix released in 0.4.8 (needs 0.4.8 or newer); playback not yet verified. |
| Moon+ Reader Pro | `com.flyersoft.moonreaderp` | Working | None | 0.2.2 | Checked end to end. |
| Neo Store | `com.machiav3lli.fdroid` | Working | None | 0.2.3 | Grant **Install other apps** in Droiduin Hub to install APKs. |
| NewPipe | `org.schabi.newpipe` | Working | None | 0.2.3 | Video and audio playback work. |
| Nuvio | `com.nuvio.media` | Working | None | 0.2.3 | Media playback works. |
| OpenCalculator | `com.darkempire78.opencalculator` | Working | None | 0.2.3 | Used in release package smoke tests. |
| PipePipe | `InfinityLoop1309.NewPipeEnhanced` | Working | None | 0.2.3 | Video and audio playback work. |
| Reddit | `com.reddit.frontpage` | Working | None | 0.2.3 | Feed, posts, and browsing work. |
| Roblox | `com.roblox.client` | Launches | None | 0.2.3 | Launches cleanly; in-game play not yet tested. |
| Shopee | `com.shopee.ph` | Partial | ARM translation | 0.2.3 | Home screen loads; product pages fail to load (likely server-side security checks). |
| Signal | `org.thoughtcrime.securesms` | Launches | None | 0.2.3 | Launches cleanly; account login/registration not yet tested. |
| Spotify | `com.spotify.music` | Working | None | 0.2.3 | Music streaming and playback work. |
| Telegram | `org.telegram.messenger` | Working | None | 0.2.3 | Messaging and media work. |
| TikTok | `com.zhiliaoapp.musically` | Partial | ARM translation | 0.5.0 | For You feed and video playback work (hardware H.264/HEVC decoding via VA-API); email/phone account login is still refused server-side. |
| Twitch | `tv.twitch.android.app` | Working | None | 0.2.3 | Login, feeds, and video playback work. |
| WhatsApp | `com.whatsapp` | Working | None | 0.2.3 | Verified on both `en-US` and non-US locales (e.g. `en-IN`). |
| X | `com.twitter.android` | Partial | ARM translation | 0.2.3 | Launches; account login has not succeeded yet. |
| YouTube | `com.google.android.youtube` | Working | microG | 0.2.3 | Feeds and video playback work. |

## Games

Sorted alphabetically by name.

| Game | Package | Status | Requirements | Tested on | Notes |
|---|---|---|---|---|---|
| Candy Crush Saga | `com.king.candycrushsaga` | Working | ARM translation, microG | 0.2.3 | Playable; Google account picker may prompt on launch. |
| Hungry Aliens (Universnack) | `com.DetailGames.HungryAliens` | Working | None | 0.2.3 | Playable. |
| Kingshot | `com.run.tower.defense` | Working | ARM translation | 0.2.3 | Playable. |
| Simple Solitaire Collection | `de.tobiasbielefeld.solitaire` | Working | None | 0.2.3 | Playable. |
| Subway Surfers | `com.kiloo.subwaysurf` | Working | ARM translation | 0.2.3 | Playable. |
| Sword x Staff (SEA) | `com.zjcs.android.sea` | Working | ARM translation, microG | 0.2.3 | Enable **Allow Play Games account registration** in microG Settings (Google Accounts -> menu -> Game Accounts Managed) to avoid a repeated sign-in prompt. |
| Word Search | `in.playsimple.wordsearch` | Working | None | 0.2.3 | Playable. |

---

## How to contribute

Tested an app or game on Droiduin? Pull requests to this file are very welcome and do not require building Droiduin from source.

### Adding or updating an entry via PR

1. Fork the repository and edit [`docs/compatibility.md`](compatibility.md) (you can do this directly in GitHub's web editor).
2. Add your app to **Apps** or **Games** in **alphabetical order** (or update an existing row if a newer Droiduin version changed its status).
3. Use the table columns:
   - **App / Game:** display name (include region if regional builds behave differently, e.g. SEA vs. VN).
   - **Package:** exact Android package ID (shown under the app name in Droiduin Hub).
   - **Status:** `Working`, `Partial`, or `Launches`. (For apps that crash or don't launch, please open an issue instead — see below.)
   - **Requirements:** `None`, `ARM translation`, `microG`, `WebView`, etc.
   - **Tested on:** the Droiduin version you tested with (e.g. `0.2.3`, from `droiduin --version` or Droiduin Hub).
   - **Notes:** brief, practical notes — what works, any setup needed (like microG settings or permissions), and any known caveats if `Partial` or `Launches`.
4. Open a pull request with a short title such as `docs(compat): add <App Name>` or `docs(compat): update <App Name> for 0.2.3`.

### Reporting a broken app

If an app crashes, hangs, or fails to install rather than working, please open an **[App compatibility report](https://github.com/allenguarnes/droiduin/issues/new?template=app-report.yml)** issue with the app log and `droiduin doctor` output instead of adding it here.
