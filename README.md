<div align="center">

<img src="docs/readme/hero-dark.webp" alt="Kite Maps: a calm, private sat nav for iPhone and Android" width="100%">

<br><br>

<a href="#iphone"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/btn-iphone-dark.png"><img src="docs/readme/btn-iphone-light.png" alt="Get it for iPhone" height="56"></picture></a>&nbsp;&nbsp;
<a href="#android"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/btn-android-dark.png"><img src="docs/readme/btn-android-light.png" alt="Get it for Android" height="56"></picture></a>&nbsp;&nbsp;
<a href="https://github.com/matteofx1/kite-maps/releases/latest"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/readme/btn-releases-dark.png"><img src="docs/readme/btn-releases-light.png" alt="Download the .ipa or .apk" height="56"></picture></a>

<br><br>

[![Latest release](https://img.shields.io/github/v/release/matteofx1/kite-maps?style=flat-square&label=version&color=14B8A6)](https://github.com/matteofx1/kite-maps/releases/latest)
[![Build](https://img.shields.io/github/actions/workflow/status/matteofx1/kite-maps/build.yml?branch=main&style=flat-square&label=build&color=14B8A6)](https://github.com/matteofx1/kite-maps/actions/workflows/build.yml)
[![GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-14B8A6?style=flat-square)](LICENSE)
[![iOS 16+](https://img.shields.io/badge/iOS-16%2B-0F766E?style=flat-square&logo=apple)](#iphone)
[![Android 8+](https://img.shields.io/badge/Android-8%2B-0F766E?style=flat-square&logo=android&logoColor=white)](#android)
[![Vibecoded with Claude](https://img.shields.io/badge/vibecoded%20with-Claude-D97757?style=flat-square)](#-made-with-claude)

</div>

<br>

Kite is a free, open-source sat nav made for driving. Google's search and live traffic,
Waze-style speed camera warnings, and maps that work with no signal, **with no account, no
tracking and no Kite server**. Same app, screen for screen, on iPhone and Android.

> [!note]
> **Kite is a hobby project in beta.** Expect bugs, and please [tell me about them](https://github.com/matteofx1/kite-maps/issues/new/choose): a short form asks just what's needed. Security problem? See [SECURITY.md](SECURITY.md).

<br>

<img src="docs/readme/feat-dark.webp" alt="Find anywhere. Every camera, early. Made for the holder. Live traffic. Works with no signal. Yours, not theirs." width="100%">

## ✨ What's inside

- 🔎 **Search like Google, without Google sign-in**: suggestions, ratings, opening hours, photos and reviews. Or ask in your own words with **Smart search** ("quiet cafe with parking, open now").
- 🚗 **Directions** to drive, bike, walk or take transit, with live traffic, other routes, and a faster route offered mid-drive.
- 🚓 **Live Waze reports** *(beta)*: police, crashes, hazards and closures on your route.
- 🌗 **Dark and light**, a calm map that strips down to just roads while you drive.
- 🌍 **Works where you drive**: miles or kilometres, left- or right-hand roundabouts, plus extras like postcode search and clean air zone warnings.
- 🚙 **Android Auto**, Siri shortcuts, backup and import from Google Maps.

<details>
<summary><b>See every feature</b></summary>
<br>

- 🗺️ **A clean, calm map**: dark at night, light by day, on OpenFreeMap tiles. While you drive it
  strips down to just roads and names, with a bold white route line. Live traffic and satellite
  from the layers button.
- 🚘 **Made for driving**: big buttons you can hit in a phone holder, a huge turn banner, a smooth
  car arrow and the road you're on under it. Set off with no route and Kite switches to a driving
  view by itself, cameras and all.
- 🔎 **Search with no account**: suggestions as you type, category chips, ratings, open now, sort
  and filters. Falls back to OpenStreetMap if Google doesn't answer. Paste a Google Maps, Waze or
  Apple Maps link and it opens the place.
- 📍 **Place pages**: photos, rating, hours, phone, website, Street View (360°), save, rename and
  share. Tap the map to look up a spot, or long-press to drop a pin.
- 🚗 **Directions**: drive, bike, walk and public transit, with live traffic times, other routes,
  and avoid tolls or motorways. Road charges and clean air zones on the way are flagged where Kite
  knows them.
- 🧭 **Turn-by-turn** with rerouting, arrival time and the speed limit, and it keeps going with the
  screen off. Switch route mid-drive, get offered a faster one when traffic changes, and see a trip
  summary when you arrive.
- 🚦 **Waze-style driving help**: lane arrows, a roundabout picture with your exit, road signs, and
  camera warnings with a countdown bar and a glow at the screen edge. Average speed checks show your
  average against the limit.
- 📷 **Speed, red light and number plate cameras** on the map, from OpenStreetMap and Waze's map
  together, worldwide.
- 📥 **Offline maps**: download an area (up to a whole country) and the map and its cameras still
  show with no signal. Routes still need signal.
- ✨ **Smart search**: ask in your own words. Answered on the phone (Apple Intelligence where the
  iPhone has it, simple word rules otherwise).
- 🚓 **Live Waze reports (beta)**: police, crashes, hazards, weather, roadworks and closures, on the
  map and as warnings on your route. Pick which ones in **Settings → Road alerts**. Plus police
  aircraft alerts from [adsb.lol](https://adsb.lol).
- 🚆 **Transit**: live departure boards, line colours and delays, from [Transitous](https://transitous.org).
- 🚙 **Android Auto** (Android): Kite's own map and next turn on the car's screen.
- 💾 **Backup and import**: one small file with your places, drives and settings, and your starred
  places can be brought in from Google Maps.
- ⭐ **Your stuff stays on your phone**: home, work, parked car, recent places, stops on the way,
  voice search, and on iPhone Siri shortcuts ("Take me home with Kite").

</details>

## 📲 Get the app

Kite isn't on the App Store or Google Play. You install it yourself, and it updates itself after that.

<a name="iphone"></a>
### 🍎 iPhone

In **AltStore** or **SideStore**, open **Sources**, tap **+** and add:

```
https://raw.githubusercontent.com/MatteoFX1/kite-maps/altstore/apps.json
```

Then install **Kite Maps**. Needs iOS 16+. <sub>No AltStore? Grab `Kite.ipa` from the [latest release](https://github.com/matteofx1/kite-maps/releases/latest) and use [Sideloadly](https://sideloadly.io).</sub>

<a name="android"></a>
### 🤖 Android

In **F-Droid**, open **Settings › Repositories**, tap **+** and add:

```
https://raw.githubusercontent.com/MatteoFX1/kite-maps/fdroid/repo
```

Then search for **Kite Maps**. Needs Android 8+, no Google Play Services needed (GrapheneOS is fine).

## 🔒 Privacy

| You… | What leaves your phone |
| --- | --- |
| Look at the map | **Nothing to Google.** Open map tiles from OpenFreeMap |
| Search, open a place, get directions | **Just that search or trip, anonymously**, like a logged-out browser |
| Get camera and Waze alerts | **The map area or route, anonymously** |
| Save places, drives, settings | **Nothing, ever.** No account, no tracking, no Kite server |

Want no Google at all? Flip **Settings → Use Kite without Google** and everything comes from open data.

## ❓ Questions

<details>
<summary><b>Why isn't Kite on the App Store or Google Play?</b></summary>
<br>

Kite gets Google's search and traffic and Waze's road reports the way a logged-out browser does, and
the stores don't allow that. Installing it yourself keeps Kite free and complete. It still updates
itself after the first install.
</details>

<details>
<summary><b>Does it work with CarPlay?</b></summary>
<br>

Not yet, sorry. Apple only lets apps with a special permission show on CarPlay, and apps you
install yourself can't get it. **Android Auto works**, with Kite's own map on the car's screen.
</details>

<details>
<summary><b>Do I have to reinstall it every week on iPhone?</b></summary>
<br>

No. With a free Apple ID, apps you install yourself need refreshing every 7 days, and AltStore or
SideStore does that for you in the background. Just keep AltStore or SideStore on your phone.
</details>

<details>
<summary><b>Is it really free? Does it track me?</b></summary>
<br>

Free, no ads, no subscription, no account. There is no Kite server, so your places and drives never
leave your phone. See [Privacy](#-privacy) for exactly what is sent where.
</details>

<details>
<summary><b>Does it work outside the UK?</b></summary>
<br>

Yes. Kite speaks English, Spanish, French, German, Italian and Portuguese (it follows your phone),
uses miles or kilometres, knows left- and right-hand roundabouts, and has cameras worldwide. Abroad
it also flags tolls, vignettes and clean air zones where it knows them.
</details>

<details>
<summary><b>Are camera warnings legal where I drive?</b></summary>
<br>

Not everywhere. Switzerland bans them, and Germany and France limit them. Check your
local rules, and switch them off in **Settings → Cameras** if you need to.
</details>

<details>
<summary><b>Does it work with no signal?</b></summary>
<br>

The map and its cameras do, in areas you've downloaded (**Settings → Offline maps**, up to a whole
country). Finding a new route still needs signal.
</details>

## 🤖 Made with Claude

Full honesty: **I'm not a programmer.** I describe what I want, [Claude](https://claude.ai) writes the code, and I test it on my own drives every day. It has automatic tests and a safety check before each bigger release, but it's a hobby project in beta: expect bugs, and [issues](https://github.com/matteofx1/kite-maps/issues) and pull requests are very welcome.

<details>
<summary><b>How it's built</b></summary>
<br>

Kite is one app for both phones, written once in Kotlin
([Kotlin Multiplatform](https://kotlinlang.org/docs/multiplatform.html) +
[Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/)), with the
[MapLibre](https://maplibre.org) map through [maplibre-compose](https://github.com/maplibre/maplibre-compose).

- `android/core` is the engine: search, routing, turn-by-turn, cameras, Waze. Its tests run anywhere
  (`./gradlew -PcoreOnly :core:jvmTest`).
- `android/shared` is the whole app: every screen, the same code on both phones. Only what each
  phone does its own way (GPS, voice, the lock-screen turn) is in `androidMain` and `iosMain`.
- `android/app` is the thin Android shell, published to Kite's own F-Droid repo.
- `App/` and `Widget/` are the thin iPhone shell. `project.yml` describes the Xcode project
  ([XcodeGen](https://github.com/yonaskolb/XcodeGen)); GitHub Actions builds the `.ipa` on a Mac
  runner, so no Mac is needed to make a release.

Every change merged into `main` builds a new release for both phones, with a "What's new" list from
[CHANGELOG.md](CHANGELOG.md).

</details>

---

<div align="center">
<sub>
Map © <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors · tiles <a href="https://openfreemap.org">OpenFreeMap</a> · routing <a href="https://routing.openstreetmap.de">FOSSGIS OSRM</a> · transit <a href="https://transitous.org">Transitous</a> · search fallback Photon · postcodes.io · cameras OSM, DeFlock and Waze · imagery © Esri<br>
Kite started from <a href="https://github.com/PimpinPumpkin/Vela">Vela</a> (GPLv3). Not affiliated with Google, Waze or Apple.<br>
Kite Maps © 2026 MatteoFX1 · free software under the <a href="LICENSE">GPL-3.0</a> (see <a href="NOTICE">NOTICE</a>)
</sub>
</div>
