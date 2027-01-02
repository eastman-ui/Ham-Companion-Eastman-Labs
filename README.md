<p align="center"><img src="docs/branding/eastman-labs-logo.png" width="180" alt="Eastman Labs logo: a handheld radio with a compass"></p>

<h1 align="center">Ham Companion</h1>

<p align="center">An Android app for US hams: find repeaters, program your radio by Bluetooth or cable, and use APRS, Winlink and packet from your phone.</p>

<p align="center">
  <b>Works with:</b> BTECH UV-Pro · Baofeng UV-5R Mini, on factory or HRL (WABI) firmware · Radtel RT-950 Pro, on factory, Ferrite or Hiram firmware · Baofeng DM-32UV, on RadioFoundry firmware (other firmware is read only)
</p>

<p align="center"><img src="docs/images/hero.jpg" width="820" alt="Four screens: map, a trip with stops, radio channels and APRS"></p>

## What it does

### Map and planning

- **Map:** repeaters, GMRS, DMR, Winlink gateways, packet nodes and airports near you. Filter them, search, and star your favorites.
- **Digital repeaters:** see which ones do Fusion, D-STAR, P25, NXDN or M17, and the color code and talkgroups on DMR.
- **Will it reach?** Line of sight, coverage and a 3D view of the ground between you and a station.
- **Trips:** plan a route with several stops, find up to 300 stations along it, and send them to your radio.
- **Hikes:** tap points on the map and get a route along the trails, with distance and climb. Works without a signal once the area is downloaded.
- **Weather:** radar, airport reports in plain words, and weather balloons.
- **Live aircraft,** plus drones heard with the phone itself (experimental).
- **Topo maps** from the US Geological Survey, with trails and public land, and areas you can save for use without a signal. T.REX maps can be imported too.
- **Your own repeaters:** add ones the public lists are missing from a photo, a screenshot, a CSV or JSON list, or by typing them in.

### Your radios

- **Programming:** read your radio, add channels from the map, and write them back. Every write is backed up first and checked afterwards.
- **DMR on the DM-32UV** (RadioFoundry firmware): one channel for each talkgroup, and a list of the radio's talkgroups.
- **Several radios:** give each one a name, even if they're the same model.
- **Ready-made channel sets, presets and CSV import.**

### Messages

- **APRS:** stations heard, messages, beacons and weather requests, by radio or internet.
- **Weather by Winlink:** forecast, radar and satellite pictures for where you are, and sea and hurricane charts, with your position marked on the pictures. Made for radio, tried over the internet so far.
- **Winlink email:** by radio through a nearby gateway, or by internet. On HF with a (tr)uSDX on one USB cable, with the modem built in (experimental).
- **Packet terminal:** connect to nodes and BBSes.
- **JS8 (experimental):** with the phone's microphone, a radio's USB sound, or a (tr)uSDX on one USB cable. No interface box needed. It also runs Hiram's JS8 screen from the phone.

### Listening and logging

- **SDR receiver:** listen with an RTL-SDR USB receiver, and hear APRS and aircraft (1090 MHz) straight from the air. Tested with a NooElec receiver.
- **More with the receiver (experimental):** FT8, SSTV pictures, aircraft on 978 MHz, ships, weather balloons, and receivers on your network.
- **Satellites (experimental):** when FM satellites and the space station come over, with a receiver that stays tuned as they move.
- **Contact log:** with a map, signal reports, park and summit numbers, and ADIF export. Callsign lookup works offline.
- **Activations:** log from a park or summit with only a callsign, and see who's on the air from a park now.
- **Nets:** reminders for the ones you join, and a check-in list for the ones you run.
- **Band guide:** what your US license allows on each band.
- **HF conditions, a home screen widget, ATAK sharing,** and one file to **move to a new phone.**

**Experimental** means it has only run with simulated radios or signals. Nobody has confirmed it with the real thing yet.

<p align="center">
  <img src="docs/images/dmr.jpg" width="200" alt="A DMR repeater with its color code, BrandMeister status and talkgroup">
  <img src="docs/images/airport-report.jpg" width="200" alt="The newest weather report from Denver International in plain words">
  <img src="docs/images/listen.jpg" width="200" alt="Receiver page with a button for each thing to listen to">
  <img src="docs/images/contact-map.jpg" width="200" alt="Contacts on a map, with lines and the farthest one">
</p>

See every feature, with pictures, in the **[feature guide](docs/features.md)**.

**More guides:** [radios and firmware](docs/radios.md) · [update the databases](docs/data.md#update-the-databases) ·
[add a T.REX topo map](docs/data.md#add-a-trex-topo-map) · [roadmap](docs/roadmap.md)

## Which radios work

| Radio | Connects by | Factory firmware gives you | Other firmware adds |
| --- | --- | --- | --- |
| **BTECH UV-Pro** | Bluetooth | Channels, tuning, APRS, Winlink, packet | None needed |
| **Radtel RT-950 Pro** | Bluetooth | Channels only (tested on v0.29) | [Ferrite](https://ferritefw.dev/): zones, tuning, APRS, Winlink, airband. [Hiram](https://github.com/RAD950-Mode/hiram): the same plus JS8 (APRS and Winlink need a build with APRS) |
| **Baofeng UV-5R Mini** | Bluetooth | Channels only | [HRL (WABI)](https://bubsgarage.github.io/hrl-firmware/): APRS, packet, Winlink |
| **Baofeng DM-32UV** | Programming cable | Reading channels and zones only (not tried on a real radio yet) | [RadioFoundry](https://github.com/RadioFoundry/RadioFoundry): writing FM and DMR channels, and talkgroups. [WaveX](https://github.com/uv32-wavex/wavex-dm32): reading only (not tried yet) |
| **(tr)uSDX** | USB cable | JS8 and Winlink on HF (experimental) | It needs firmware with audio over USB |
| **No radio** | | Map, trips, lookup, APRS and Winlink by internet | |

The app also exports channel files for the UV-Pro, the DM-32UV and RadioFoundry.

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
3. **Connect a radio:** open the **Radio** tab, tap **Add radio**, choose your model, then tap **Read**. First check the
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
- On the DM-32UV, nobody has tried a DMR call on a channel the app added, or restoring a backup.
- WXNOW weather replies need a position beacon from you first.

## What the app connects to

The app has no account, ads or analytics, and no server of its own. It contacts these services directly when you use the matching feature:

| For | Service | It learns |
| --- | --- | --- |
| Map tiles | OpenFreeMap | The area you're viewing |
| Place search | Nominatim (OpenStreetMap) | What you type |
| Trip routes | OSRM demo server | Start, stops and end |
| Trails for hiking routes | brouter.de | Which 5-degree square you're downloading. Routes are worked out on the phone |
| Ground heights | Terrain Tiles on AWS | The area you're checking |
| Topo map | US Geological Survey (The National Map) | The area you're viewing while the layer is on, or saving |
| Trails and public land | US Geological Survey | The area you're viewing while a layer is on, or saving |
| Weather radar | Iowa State University (IEM) | The area you're viewing |
| Airport weather | US National Weather Service (aviationweather.gov) | The airport you ask about, and your area to about 7 miles when it lists the nearest |
| Weather by Winlink | Winlink, and Saildocs for forecasts | Your callsign, and the nearest airport or your place to about 7 miles, when you ask |
| Weather alerts | US National Weather Service | The area you're viewing, to about 35 miles, and the alert you read, while the layer is on |
| Parks on the air | pota.app | That you downloaded the list, while the layer is on or the list is open |
| Aircraft | adsb.lol | The area you're viewing, while the layer is on |
| Weather balloons | SondeHub | The area you're viewing, to about 7 miles, and the balloon you tap, while the layer is on |
| Satellite orbits | CelesTrak | That you downloaded them |
| Park and summit lookup | Parks on the Air, Summits on the Air | The park or summit number you logged |
| Contact log places | Your phone's place lookup, usually Google | The town on a contact's license, and your location when you log |
| DMR repeater status | BrandMeister | The number of the repeater, when you tap to check it |
| Station data updates | HearHam, BrandMeister, RadioID.net, Pat's gateway list, TPRFN, WW2BSA (Google My Maps), FAA, FCC | That you downloaded them |
| HF conditions | hamqsl.com, NOAA, KC2G | That you downloaded them. The widget does this about once an hour |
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
