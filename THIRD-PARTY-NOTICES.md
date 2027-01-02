# Third-party notices

Ham Companion includes code from other projects, follows protocols others worked out, and uses public data. This file lists
all of it. License texts are in [docs/third-party](docs/third-party/).

## Code included in the app

### PocketPacket
- By Bub's Garage (Hamer Radio Labs). <https://github.com/BubsGarage/PocketPacket>, commit d184096ef5ab.
- Used for AX.25 connected mode (Winlink by radio and the packet terminal), the Winlink B2F session, message format and
  LZHUF (`app/src/main/java/com/eastmanlabs/hamcompanion/winlink/core/`), and their tests
  (`app/src/test/java/com/eastmanlabs/hamcompanion/winlink/core/`).
- Winlink over the internet (`winlink/TelnetTransport.kt`) and the mail exchange in `winlink/WinlinkSession.kt` are adapted
  from its `WinlinkEngine.java`. The UV-5R Mini's packet link (`radio/uv5rmini/HrlTncLink.kt`) follows its `BtTnc.java`.
- Copyright (c) 2026 Bub's Garage. MIT License: [PocketPacket-LICENSE.txt](docs/third-party/PocketPacket-LICENSE.txt). The
  license doesn't cover the HRL and Hamer Radio Labs names and logos, and the app uses none of them as its own.

### APRS2TAK
- By Bub's Garage (Hamer Radio Labs). <https://github.com/BubsGarage/APRS2TAK>, commit 539724204b3e.
- The ATAK code in `app/src/main/java/com/eastmanlabs/hamcompanion/atak/` is ported from it to Kotlin, with changes: the
  local TAK server (`LocalTak.kt`), the map markers and APRS icon paths (`Cot.kt`), and sending to other ATAK devices on
  the same Wi-Fi (`AtakService.kt`).
- Copyright (c) 2026 BubsGarage. MIT License: [APRS2TAK-LICENSE.txt](docs/third-party/APRS2TAK-LICENSE.txt).

### wl2k-go and Pat
- By Martin Hebnes Pedersen, LA5NTA. <https://github.com/la5nta/wl2k-go>, <https://github.com/la5nta/pat>
- PocketPacket's B2F, secure login, message format and LZHUF are ports of wl2k-go. The LZHUF reference files in
  `app/src/test/resources/lzhuf/` come from it. The Winlink gateway list is refreshed from the copy Pat publishes.
- wl2k-go: Copyright (c) 2014-2017 Martin Hebnes Pedersen. MIT License:
  [wl2k-go-LICENSE.txt](docs/third-party/wl2k-go-LICENSE.txt).

### lzhuf.c
- LZSS by Haruhiko Okumura, adaptive Huffman coding by Haruyasu Yoshizaki, edited by Kenji Rikitake.
- "Use, distribute, and modify this program freely". History: [lzhuf-COPYRIGHT.txt](docs/third-party/lzhuf-COPYRIGHT.txt).

### Blue950
- By Manny Gonzalez. <https://github.com/gonzalu/Blue950>
- The RT-950 Pro memory format and the Ferrite link code (`radio/rt950/Rt950Codec.kt`, `radio/ferrite/FerriteFrame.kt`,
  `radio/ferrite/FerriteSession.kt`) are ported from it.
- Copyright (c) 2026 Manny Gonzalez. MIT License: [Blue950-LICENSE.txt](docs/third-party/Blue950-LICENSE.txt).
- Blue950 in turn follows MIT-licensed work by:
  - Nivin Goonesekera, VK3NWG, (c) 2026: <https://github.com/nivingoonesekera/Radtel-RT-950Pro-BLE-bridge-for-CHIRP-and-CPS>
  - Nathan G. Barguss, 2E0NBS, (c) 2025: <https://github.com/NathanBarguss/Chirp_Radtel-RT-950-Pro>

### MapLibre GL JS
- Draws the 3D view (`app/src/main/assets/terrain3d/`). <https://maplibre.org/>
- BSD-3-Clause: [MAPLIBRE-LICENSE.txt](app/src/main/assets/terrain3d/MAPLIBRE-LICENSE.txt).

### Libraries
| Library | License |
| --- | --- |
| [MapLibre Native for Android](https://github.com/maplibre/maplibre-native) | BSD-2-Clause |
| [AndroidX, Jetpack Compose and Room](https://developer.android.com/jetpack/androidx) | Apache-2.0 |
| [Kotlin and kotlinx.coroutines](https://kotlinlang.org/) | Apache-2.0 |
| [Google ML Kit text recognition](https://developers.google.com/ml-kit/terms) | Google's ML Kit terms (not open source) |
| [Robolectric](https://robolectric.org/) (tests only) | MIT |
| [JUnit 4](https://junit.org/junit4/) (tests only) | EPL-1.0 |

## Protocols and formats

The app has its own code for these. The projects below documented how the radios and services talk.

### BTECH UV-Pro
- [benlink](https://github.com/khusmann/benlink) by Kyle Husmann, KC3SLD. Apache-2.0.
- [HTCommander](https://github.com/Ylianst/HTCommander) by Ylianst. Apache-2.0. Also the method for tuning through a saved channel.
- [PocketRepeater](https://github.com/BubsGarage/PocketRepeater), Copyright (c) 2026 Bub's Garage. MIT License:
  [PocketRepeater-LICENSE.txt](docs/third-party/PocketRepeater-LICENSE.txt).
- Apache License 2.0: [Apache-2.0.txt](docs/third-party/Apache-2.0.txt).

### Baofeng UV-5R Mini
Channel programming follows the published clone protocol and memory map used by the radio's factory software and by
[CHIRP](https://github.com/kk7ds/chirp)'s UV-5R Mini driver (`chirp/drivers/baofeng_uv17Pro.py`, GPL). Bluetooth LE details were checked against
[KREEKET](https://github.com/michalsiman/kreeket) (GPL, a CHIRP fork), F4HXN's Web Bluetooth notes, and PocketRepeater, which uploads the whole clone and
ends the session with E. No CHIRP or KREEKET source is included; this app reimplements the protocol.

### Firmware projects
The app talks to radios running these. None of their source is included.

| Firmware | By | License |
| --- | --- | --- |
| [Ferrite](https://ferritefw.dev/) | Alex Harvey | PolyForm Noncommercial 1.0.0 |
| [Hiram](https://github.com/RAD950-Mode/hiram), built from Ferrite | Matt, NQ6N | PolyForm Noncommercial 1.0.0 |
| [HRL firmware](https://github.com/BubsGarage/hrl-firmware) | Hamer Radio Labs, Bub's Garage | MIT with the Commons Clause and a credit condition |
| [Open UV-5R Mini](https://github.com/MegaTheLEGEND/Open-UV5R-Mini), which HRL is made from | MegaTheLEGEND and contributors | MIT with the Commons Clause and a credit condition |

### Export formats
- [qdmr](https://dm3mat.darc.de/qdmr/) YAML codeplugs, for RadioFoundry's codeplug editor.

### Winlink
Ham Companion talks to the Winlink system using its published B2F protocol. It is not affiliated with
or endorsed by the Winlink Development Team or the Amateur Radio Safety Foundation. Winlink is a
trademark of ARSFI.

The HF modem inside the app is [XARA](https://github.com/NR5P/xara) (MIT License, copyright (c) 2026 x0rro, with (tr)uSDX support from
Shane Curless, VA3SHC): [XARA-MIT.txt](docs/third-party/XARA-MIT.txt). It is compiled without changes from commit d4c1ef74196a as
`app/src/main/jniLibs/arm64-v8a/libxara_ffi.so` by `tools/hf-modem/build.sh`, and its small interface file `Native.kt` is included, shortened. The library's
SHA-256 is `3b731abf43ca69721d8ef47c91819159cd60b0f94bbe20de87c9df523a599fed`, which the build script also prints. The library
leaves out the speeds XARA offers to people with a VARA license, and Hamlib. It also contains Rust packages and the Rust standard
library, all under the MIT License: [hf-modem-rust-MIT.txt](docs/third-party/hf-modem-rust-MIT.txt). The separate XARA app can be used instead.
The setup of the radio's USB chip follows [usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android), MIT License:
[usb-serial-for-android-MIT.txt](docs/third-party/usb-serial-for-android-MIT.txt). VARA is a modem by Jose Alberto Nieto Ros, EA5HVK, who
isn't connected with either app.

### Baofeng DM-32UV
- Baofeng's programming session follows [dm32uv-linux](https://github.com/fivelidz/dm32uv-linux), MIT License:
  [dm32uv-linux-MIT.txt](docs/third-party/dm32uv-linux-MIT.txt).
- The memory layouts of Baofeng's firmware and RadioFoundry, and how to write to RadioFoundry, are from the specifications in
  [RadioFoundry](https://github.com/RadioFoundry/RadioFoundry), MIT License: [RadioFoundry-MIT.txt](docs/third-party/RadioFoundry-MIT.txt).
- The questions [WaveX](https://github.com/uv32-wavex/wavex-dm32) answers over the cable were worked out from its published source, GPL-3.0.
  The app has its own code and includes none of WaveX's.
- The setup of FTDI and Silicon Labs CP210x cables follows usb-serial-for-android, credited above.

### Hiking routes
The app includes [BRouter](https://github.com/abrensch/brouter), which finds hiking routes on the phone, with its hiking profile, unchanged.
Copyright (c) 2019 BRouter contributors. MIT License: [BRouter-MIT.txt](docs/third-party/BRouter-MIT.txt). Each phone downloads the trails it needs from
[brouter.de](https://brouter.de/), data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright) (ODbL).

### Drones
Drone Remote ID messages follow the byte layout documented by [Open Drone ID](https://github.com/opendroneid/opendroneid-core-c) (core library and
[Android receiver](https://github.com/opendroneid/receiver-android)). Apache-2.0. The app has its own code; the core library's encoder made the test messages.

### SDR receiver
The driver for receivers plugged into the phone is rewritten in Kotlin, with changes, from [Web RTL-SDR](https://github.com/jtarrio/webrtlsdr).
Copyright 2024 Jacobo Tarrio Barreiro, Copyright 2013 Google Inc. Apache License 2.0: [Apache-2.0.txt](docs/third-party/Apache-2.0.txt).

FT8 decoding is rewritten in Kotlin, with changes, from [ft8_lib](https://github.com/kgoba/ft8_lib).
Copyright (c) 2018 Kārlis Goba. MIT License: [ft8_lib-MIT.txt](docs/third-party/ft8_lib-MIT.txt). FT8 was designed by Joe Taylor, K1JT, Steve Franke, K9AN, and
the [WSJT-X](https://wsjt.sourceforge.io/) team; none of WSJT-X's code is included.

JS8 is written in Kotlin from the tables and message formats in [JS8Core](https://github.com/JS8Call-improved/JS8Core), and finds signals with the same
code as FT8. The app also includes JS8's word list (`js8-words.bin`), the same 262,144 words in the same order, repacked from JS8Core. Copyright (c) 2025 js8core contributors, 2018 Jordan Sherer,
2026 JS8Call (Official). MIT License: [JS8Core-MIT.txt](docs/third-party/JS8Core-MIT.txt). JS8 with a (tr)uSDX follows the way XARA (above) uses its USB commands. JS8 and JS8Call were created by Jordan Sherer, KN4CRD. This app isn't affiliated with JS8Call.

The SDR receiver page follows the rtl_tcp network protocol of [rtl-sdr](https://github.com/osmocom/rtl-sdr) and starts the separate
[SDR driver](https://github.com/signalwareltd/rtl_tcp_andro-) app. None of their code is included. Parts of its layout were inspired by [Mayhem Mobile](https://github.com/RocketGod-git/mayhem-mobile);
none of its code or images are included.

## Data

| Data | Source |
| --- | --- |
| Repeaters | [HearHam](https://hearham.com/) |
| Parks and summits (looked up when you log one) | [Parks on the Air](https://pota.app/), [Summits on the Air](https://www.sota.org.uk/) |
| DMR repeaters and talkgroups | [RadioID.net](https://radioid.net/) |
| More DMR repeaters, their status and talkgroups (downloaded by each phone, not bundled) | [BrandMeister](https://brandmeister.network/) |
| Winlink gateways | [Winlink](https://winlink.org/), through Pat's published copy |
| Packet hubs | [TPRFN network map](https://tprfn.k1ajd.net/) by K1AJD |
| Packet nodes and BBSes | WW2BSA's Nationwide AX.25 Packet Directory |
| Callsigns | FCC Universal Licensing System |
| Airports and airband | FAA NASR (public domain) |
| APRS digipeaters and iGates, live stations | [APRS-IS](https://www.aprs-is.net/) |
| HF conditions | [N0NBH, hamqsl.com](https://www.hamqsl.com/solar.html); NOAA Space Weather Prediction Center; [KC2G](https://prop.kc2g.com/) and GIRO ionosondes |
| Public safety interop channels | CISA National Interoperability Field Operations Guide |

## Maps

- Map tiles: [OpenFreeMap](https://openfreemap.org/), data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright) (ODbL).
- Place search: [Nominatim](https://nominatim.org/). Routes: [OSRM](https://project-osrm.org/). Both use OpenStreetMap data.
- Airport weather: [US National Weather Service, Aviation Weather Center](https://aviationweather.gov/)
- Weather radar: [Iowa Environmental Mesonet](https://mesonet.agron.iastate.edu/), Iowa State University, from NWS NEXRAD data.
- Aircraft: [adsb.lol](https://www.adsb.lol/) and its contributors, under the [Open Database License](https://opendatacommons.org/licenses/odbl/1-0/).
- Weather balloons: [SondeHub](https://sondehub.org/) and its contributors, under [CC BY-SA 2.0](https://creativecommons.org/licenses/by-sa/2.0/).
- Satellite orbits: [CelesTrak](https://celestrak.org/). Satellite frequencies: [AMSAT](https://www.amsat.org/)
- Ground heights: [Terrain Tiles](https://registry.opendata.aws/terrain-tiles/) by Mapzen, with U.S. 3DEP, global GMTED2010 and SRTM data courtesy of the
  U.S. Geological Survey, ETOPO1 from the U.S. National Oceanic and Atmospheric Administration, Canada data under the Open
  Government Licence – Canada, and Mexico data from INEGI, Continental relief, 2016.
- Topo maps, trails: [U.S. Geological Survey, National Geospatial Program](https://www.usgs.gov/programs/national-geospatial-program). Trails also from the partners named there. Public domain.
- Public land: U.S. Geological Survey (USGS) Gap Analysis Project (GAP), 2024, Protected Areas Database of the United States (PAD-US) 4.1,
  [doi.org/10.5066/P96WBCHS](https://doi.org/10.5066/P96WBCHS). Public domain.
- Topo maps you can import: [T.REX Arms Map Server](https://maps.trex-arms.com/). The app also links to [myGMRS](https://mygmrs.com/map).

Something missing or credited wrong? Please [open an issue](https://github.com/eastman-ui/Ham-Companion-Eastman-Labs/issues).
