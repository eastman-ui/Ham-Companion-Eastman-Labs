<p align="center"><img src="docs/branding/eastman-labs-logo.png" width="180" alt="Eastman Labs logo: a handheld radio with a compass"></p>

<h1 align="center">Ham Companion</h1>

<p align="center">An Android app for US hams: find repeaters, program your radio over Bluetooth, and use APRS, Winlink and packet from your phone.</p>

<p align="center">
  <b>Works with:</b> BTECH UV-Pro · Baofeng UV-5R Mini, on factory or HRL (WABI) firmware · Radtel RT-950 Pro, on factory, Ferrite or Hiram firmware
</p>

<p align="center"><img src="docs/images/hero.jpg" width="820" alt="Four screens: map, line of sight, radio channels and APRS"></p>

## What it does

- **Map:** repeaters, GMRS, DMR, Winlink gateways, packet nodes and airports near you, with filters, line of sight,
  coverage, a 3D view, weather radar, live aircraft and weather balloons, ships heard with an SDR receiver (experimental), nearby drones heard with the phone itself (experimental) and offline maps, including topo maps from the free T.REX Map Server.
- **Your own repeaters:** add ones the public lists are missing, in **Settings → My repeaters**. Take a photo of a listing, use a
  screenshot, type it in, or import a CSV or JSON list. They show on the map with the rest.
- **Radio programming:** read your radio over Bluetooth, add channels from the map, and write them back. Every write is
  backed up first and checked afterwards.
- **APRS:** stations heard, messages, beacons and weather requests, by radio or internet. Airport weather in plain words.
- **Winlink email:** by radio through a nearby gateway, or by internet. On HF with a (tr)uSDX on one USB cable, with the modem built in (experimental, not tried with a real radio yet).
- **Packet terminal:** connect to nodes and BBSes.
- **JS8 (experimental):** read and send JS8 messages with the phone's microphone or a radio's USB sound, or a (tr)uSDX on one USB cable, with no interface box, or run Hiram's JS8 screen from the phone.
- **SDR receiver:** listen with an RTL-SDR USB receiver, plugged in or on your network, and hear APRS and aircraft (1090 MHz) straight from the air. Tested with a NooElec receiver. **Experimental, not tried with a real receiver yet:** FT8, SSTV pictures, aircraft on 978 MHz, ships, weather balloons, and receivers on the network.
- **Satellites (experimental):** when FM satellites and the space station come over, with a receiver that stays tuned as they move, and channels for your radio. **Not tried with a real satellite yet.**
- **Trips, callsign lookup, contact log with a map and ADIF export, HF conditions and ATAK sharing.**
- **Move to a new phone:** your settings, contacts, presets and own repeaters in one file.

See every feature, with pictures, in the **[feature guide](docs/features.md)**.

**More guides:** [radios and firmware](docs/radios.md) · [update the databases](docs/data.md#update-the-databases) ·
[add a T.REX topo map](docs/data.md#add-a-trex-topo-map) · [roadmap](docs/roadmap.md)

## Which radios work

| Radio | Factory firmware gives you | Other firmware adds |
| --- | --- | --- |
| **BTECH UV-Pro** | Channels, tuning, APRS, Winlink, packet | None needed |
| **Radtel RT-950 Pro** | Channels only (tested on v0.29) | [Ferrite](https://ferritefw.dev/): zones, tuning, APRS, Winlink, airband. [Hiram](https://github.com/RAD950-Mode/hiram): the same plus JS8 (APRS and Winlink need a build with APRS) |
| **Baofeng UV-5R Mini** | Channels only | [HRL (WABI) firmware](https://bubsgarage.github.io/hrl-firmware/): APRS, packet, Winlink |
| **Baofeng DM-32UV** | Read channels and zones over the programming cable, write FM and DMR channels on RadioFoundry firmware, and export a file. It has no Bluetooth | |
| **No radio** | Map, trips, lookup, APRS and Winlink by internet | |

Some of these haven't been confirmed on the air yet. The **[radio and firmware guide](docs/radios.md)** says which, and
covers the firmware versions, setup steps and limits for each radio.

## Install

You need an Android phone on **Android 13 or newer** with a 64-bit ARM processor, which covers nearly all recent phones.

### Install and update with Obtainium

[Obtainium](https://obtainium.imranr.dev/) is a free app that installs apps straight from GitHub and tells you when there's a new version.

1. On your phone, install [Obtainium](https://obtainium.imranr.dev/).
2. Open Obtainium, tap **Add App**, and paste this address:

   ```
   https://github.com/eastman-ui/Ham-Companion-Eastman-Labs
   ```

3. Tap **Add**, then **Install**. If Android asks, allow installs from Obtainium.
4. **To update:** open Obtainium when it tells you about a new version, and tap **Update**. Your settings stay.

There's also an **Add to Obtainium** button on [the Ham Companion website](https://eastman-ui.github.io/eastman-labs-website/#install). Open
it on a phone that has Obtainium.

**Coming from a version before 0.9.67?** Uninstall it first, because newer versions use a different signing key. Uninstalling deletes
that app's settings, messages and presets.

### Install by hand

Download the APK from [Releases](https://github.com/eastman-ui/Ham-Companion-Eastman-Labs/releases/latest) and open it on
the phone. Android asks you to allow installs from that source.

## First steps

1. **Set your callsign:** **Settings → APRS**. Until you do, the app won't send anything on APRS or Winlink.
2. **Allow location** if you want stations near you. Without it, the map still works: search for a place or station.
3. **Connect a radio:** open the **Radio** tab, pick your radio and tap **Read radio**. First check the
   [setup steps for your radio](docs/radios.md).

## Good to know

- **You need an amateur license to transmit on ham bands.** You're responsible for what your radio sends. Channels
  outside the ham bands are written receive only.
- **Repeater data has mistakes.** It comes from public lists, and entries can be old or wrong. Check before you rely on
  one, and never depend on this app in an emergency.
- **Coverage is the United States.** The callsign, airport and GMRS data is US only.
- **Winlink's plain mail isn't private.** Anyone can read what goes over the radio.
- **Position beacons are public.** They show up on sites such as aprs.fi, next to your callsign.

### Known limits

- Winlink by radio, connected packet sessions and JS8 (listening and sending) haven't been confirmed on the air.
- WXNOW weather replies need a position beacon from you first.

## What the app connects to

The app has no account, ads or analytics, and no server of its own. It contacts these services directly when you use the matching feature:

| For | Service | It learns |
| --- | --- | --- |
| Map tiles | OpenFreeMap | The area you're viewing |
| Place search | Nominatim (OpenStreetMap) | What you type |
| Trip routes | OSRM demo server | Start, stops and end |
| Ground heights | Terrain Tiles on AWS | The area you're checking |
| Weather radar | Iowa State University (IEM) | The area you're viewing |
| Airport weather | US National Weather Service (aviationweather.gov) | The airport you ask about, and your area to about 7 miles when it lists the nearest |
| Aircraft | adsb.lol | The area you're viewing, while the layer is on |
| Weather balloons | SondeHub | The area you're viewing, to about 7 miles, and the balloon you tap, while the layer is on |
| Satellite orbits | CelesTrak | That you downloaded them |
| Park and summit lookup | Parks on the Air, Summits on the Air | The park or summit number you logged |
| Contact log places | Your phone's place lookup, usually Google | The town on a contact's license, and your location when you log |
| DMR repeater status | BrandMeister | The number of the repeater, when you tap to check it |
| Station data updates | HearHam, BrandMeister, RadioID.net, Pat's gateway list, TPRFN, WW2BSA (Google My Maps), FAA, FCC | That you downloaded them |
| HF conditions | hamqsl.com, NOAA, KC2G | That you downloaded them |
| APRS by internet | APRS-IS | Your callsign, the area you're listening to, and what you send |
| Winlink by internet | Winlink | Your callsign, sign-in and messages |

Your Winlink password is stored encrypted on the phone. Photos you scan for repeater details are read on the phone, by
Google ML Kit.

## Build it

You need JDK 21 and the Android SDK.

```sh
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest
```

The FCC callsign database isn't in the repository. Without it the app builds and runs, but callsign lookup is empty.
`tools/callsign-db` builds it.

The HF modem is a ready-built library in `app/src/main/jniLibs`. `tools/hf-modem/build.sh` rebuilds it from source; you don't need Rust or
the Android NDK otherwise.

To sign a release build, put your own key in `keystore.properties` (git ignores it): `storeFile`, `storePassword`, `keyAlias` and `keyPassword`.
Without it, `assembleRelease` builds an unsigned APK.

## Credits

Ham Companion is built on other people's work. The main ones:

- **[PocketPacket](https://github.com/BubsGarage/PocketPacket)** (Bub's Garage, MIT): the packet and Winlink engine
- **[APRS2TAK](https://github.com/BubsGarage/APRS2TAK)** (Bub's Garage, MIT): ATAK sharing and the APRS symbols in ATAK
- **[wl2k-go](https://github.com/la5nta/wl2k-go)** and **[Pat](https://github.com/la5nta/pat)** (Martin Hebnes Pedersen LA5NTA, MIT): the Winlink
  code PocketPacket's is ported from
- **[Blue950](https://github.com/gonzalu/Blue950)** (Manny Gonzalez, MIT): RT-950 Pro and Ferrite programming, building on
  work by Nivin Goonesekera VK3NWG and Nathan G. Barguss 2E0NBS
- **[benlink](https://github.com/khusmann/benlink)** (Kyle Husmann KC3SLD) and **[HTCommander](https://github.com/Ylianst/HTCommander)** (Ylianst), both Apache-2.0, and
  **[PocketRepeater](https://github.com/BubsGarage/PocketRepeater)** (Bub's Garage, MIT): how the UV-Pro talks
- **[Ferrite](https://ferritefw.dev/)** (Alex Harvey), **[Hiram](https://github.com/RAD950-Mode/hiram)** (Matt NQ6N) and
  **[HRL firmware](https://github.com/BubsGarage/hrl-firmware)** (Hamer Radio Labs): the firmware that makes the extra features possible
- **[MapLibre](https://maplibre.org/)**, **[OpenFreeMap](https://openfreemap.org/)** and
  **[OpenStreetMap](https://www.openstreetmap.org/copyright)** contributors: the map
- **[HearHam](https://hearham.com/)**, **[BrandMeister](https://brandmeister.network/)**, **[RadioID.net](https://radioid.net/)**, the FCC, the FAA, **[Parks on the Air](https://pota.app/)**,
  **[Summits on the Air](https://www.sota.org.uk/)** and others: the data

The complete list, with licenses, is in **[THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)**.

This project isn't affiliated with or endorsed by BTECH, Baofeng, Radtel, the firmware projects, Winlink or any data source listed here.
Product names belong to their owners.

## License

This project's own code is under the [MIT License](LICENSE). Third-party code and data keep their own licenses, listed in
[THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
