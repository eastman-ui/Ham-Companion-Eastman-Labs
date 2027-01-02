# Features

A tour of the app, tab by tab. There are five tabs along the bottom, and the switch at the top of a tab changes between its pages. **Settings** is the gear at the top right.

Most pictures use the Eastman Labs theme, Denver as the location and made-up callsigns for people. For what works with your radio, see [Radios and firmware](radios.md).

| Tab | Pages |
|---|---|
| **Map** | [Map](#map) · [Trip](#trip) |
| **Messages** | [APRS](#aprs) · [Winlink](#winlink) · [Packet](#packet-terminal) · [JS8](#js8) |
| **Radio** | [Radio](#radio) |
| **Listen** | [Receiver](#receiver) · [Satellites](#satellites-experimental) · [HF](#hf-conditions) · [Bands](#band-guide) |
| **Log** | [Lookup](#lookup) · [Contacts](#contacts) · [Activate](#activate-parks-and-summits) · [Nets](#nets) |
| Gear | [Settings](#settings) |

## Map

<p>
  <img src="images/map.jpg" width="230" alt="Map of Denver with repeaters, Winlink gateways, DMR and packet stations">
  <img src="images/map-filters.jpg" width="230" alt="Filter menu with favorites, station types, bands, repeater modes and map layers">
  <img src="images/search-1-of-8.jpg" width="230" alt="Search for a callsign, showing the repeater it found, marked as a favorite">
  <img src="images/dmr.jpg" width="230" alt="A DMR repeater with its color code, BrandMeister status and talkgroup">
  <img src="images/airport.jpg" width="230" alt="Centennial Airport on the map with its newest weather">
  <img src="images/weather-radar.jpg" width="230" alt="Weather radar drawn over the map">
  <img src="images/trails-land.jpg" width="230" alt="USGS topo map west of Denver with trails and public land">
  <img src="images/aircraft.jpg" width="230" alt="Live aircraft over Denver, with one plane's details">
  <img src="images/ships.jpg" width="230" alt="Made-up ships in San Francisco Bay, with one ship's details">
  <img src="images/sondehub.jpg" width="230" alt="A real weather balloon from SondeHub, with its weather and the dashed line to where it should land">
  <img src="images/drones.jpg" width="230" alt="Two made-up drones over Denver with their paths, and one drone's height, speed, distance and pilot">
</p>

Shows repeaters, GMRS, DMR, Winlink gateways, packet BBSes and nodes, APRS stations and airports. Tap one for its
frequency, offset, tone and distance, and **+ Radio** to add it to your channel list. When several share one dot, the card lists
the others under **Also at this spot**: tap one to switch to it.

- **Favorites:** tap the star on a station's card to keep it. **Favorites only** in the filters shows just your starred stations, however far
  away, on the map and in the list below it. An airport is one favorite with all its frequencies.
- **Filters** (☰): choose station types, bands and map layers. Lit tiles are showing. **Hide all** clears the stations when you only want planes, ships, balloons or drones.
- **Digital repeaters:** Fusion, D-STAR, P25, NXDN and M17 repeaters say so, with the access code, D-STAR module or linked reflector when the
  directory has them (many entries don't). **Repeater modes** in the filters shows only the ones your radio can use. DMR has its own station type.
- **DMR repeaters:** shows the color code and talkgroups. **Check status and talkgroups** asks [BrandMeister](https://brandmeister.network/) whether the repeater is
  linked now and which talkgroups are always on. Refreshing station data also adds BrandMeister repeaters the main list is missing.
- **Search:** by callsign, town or frequency. The count and arrows in the search box step through the matches, and the ✕ in it clears the search. Fold the box away with the ⌃ arrow: a small card keeps the arrows in reach.
- **Stations close together:** icons that would cover each other are moved a little apart, so each can be seen and tapped. Distances still use the true place.
- **Nearby:** pull up the bottom sheet for a list, closest first.
- **Weather radar:** animated US radar from Iowa State University. Needs internet.
- **Aircraft:** planes in the air from [adsb.lol](https://www.adsb.lol/), within about 290 miles of the middle of the map. Tap one for its altitude,
  speed, heading and distance. Needs internet. adsb.lol allows about 500 updates a day for each internet connection, so tap the
  timer to choose how often it updates, from 5 seconds to 2 minutes, and see how long that will last. It only updates while the
  map is open. Not for flying or keeping clear of aircraft: some planes don't show, and positions can be late or wrong.
- **Aircraft from your own receiver:** with an RTL-SDR you can hear planes yourself on 1090 MHz, with no internet or daily limit. Turn on
  Aircraft, tap the button beside the count and choose **My receiver**. It listens only while the map is open. An antenna made for these frequencies,
  up high or by a window, hears much farther. In the US many small planes use 978 MHz instead: the same button lets you listen there, or on both in turns.
  1090 MHz was tested with a real receiver, a NooElec plugged into a phone. **978 MHz is experimental**, only tested with simulated signals and recorded messages.
- **Ships from your own receiver (experimental):** with an RTL-SDR near the water you can hear ships and boats yourself on 162 MHz (AIS), with no internet.
  Turn on **Ships (SDR)** in the filters, or **Listen → Receiver → Ships**. Tap one for its name, type, speed, heading, destination and
  distance. It also shows shore stations, buoys and distress beacons that send their position. It listens only while the map is open. Expect 5 to 40 miles.
  One receiver hears planes, ships or balloons, one at a time. Not for steering or keeping clear of ships. **Not yet tested with a real SDR receiver**, only with simulated signals.
- **Weather balloons:** weather services send up balloons twice a day, and volunteers' receivers share them on [SondeHub](https://sondehub.org/). Turn on **Weather balloons**
  in the filters to see those within about 500 miles of the middle of the map, from the last 3 hours. Tap one for the temperature, humidity, air pressure and wind where it is
  (not every kind sends all of them), its height, and when and where it should land, with a dashed line to the spot. Landing predictions take a minute or two to come in and can be miles off.
  Needs internet. The list is loaded once, then follows SondeHub's live feed while the map is open.
- **Weather balloons from your own receiver (experimental):** tap the button on the balloon bar and choose **My receiver**, or use **Listen → Receiver → Balloons**. The app searches
  400 to 406 MHz with your RTL-SDR, which takes up to half a minute, then follows the first balloon it hears and draws its path, with no internet. Tap the bar to go to it, or **Next** to look for others.
  The mark stays for 6 hours where it was last heard; it lands farther on. This way shows height, speed and position, not temperature or humidity. It reads the Vaisala RS41 and the GRAW DFM-09 and
  DFM-17, but not the iMet-4 that some US stations fly. **Not yet tested with a real SDR receiver**, only with simulated signals.
- **Drones (experimental):** most drones must broadcast an ID with their position (Remote ID). Turn on **Drones** in the filters and your phone listens with its own Bluetooth and
  Wi-Fi, with no internet and no extra receiver. Tap a drone for its height, speed, distance and the pilot's or takeoff spot. It listens only while the map is open, sends nothing, and doesn't save or share
  what it hears. Expect a few hundred yards to about a mile, depending on the phone. Drones that use Wi-Fi update only about every half minute. Small drones flown for fun don't always have to send an ID, and
  one that breaks the rules may send nothing or something false, so don't count on this to keep clear of drones. Leave pilots alone; if something looks unsafe, call the local police.
  **Not yet tried with a real drone**, only with simulated Bluetooth signals and sample messages.
- **USGS topo:** contour lines, water, roads and many trails, for the US. Turn on **USGS topo** under **Map layers**, move to where you're going, then tap its
  bar to save the area for use without a signal. An area 20 miles across is roughly 50 to 100 MB.
- **Trails and Public land:** two more map layers, from the US Geological Survey. Tap a trail for its name and what it's listed for. Land is
  colored by access: green is open to the public, amber is limited, red is closed and gray isn't known. Saving a USGS topo area saves both with it.
  **Don't use them to decide where you may go:** lines can be off, many trails are missing, and closures change. Follow signs. Private property lines aren't shown.
- **Offline maps:** save the normal map in **Settings → Maps**, or import a topo map from the free T.REX Map Server, for more places and styles.
  [How to add a T.REX map](data.md#add-a-trex-topo-map).

### Weather alerts, parks on the air and ARES stations

<p>
  <img src="images/weather-alerts.jpg" width="230" alt="A winter storm warning in red and a watch in amber on the map, with the warning's card">
  <img src="images/ares-stations.jpg" width="230" alt="Made-up ARES stations in Denver, with one station's details">
</p>

Turn these on under **Map layers** in the map's filter menu.

- **Weather alerts:** warnings (red) and watches (amber) from the US National Weather Service. The bar says if one covers where you are. Tap an
  area to read it. Checked every 3 minutes while the map is open. It doesn't notify you when it's closed, and advisories aren't shown.
  **Don't rely on it for your safety:** keep a weather radio or your phone's emergency alerts on.
- **Parks on the air:** hams on the air from a park now, from [pota.app](https://pota.app). Tap the bar for a list by band and mode. **Log contact**
  fills in the frequency, mode and park.
- **ARES stations:** places your Amateur Radio Emergency Service group works from. No public national list exists, so add your own, or import
  a file from your group. **Save to share** makes that file. It's a CSV with the columns `name`, `lat` and `lon`, and if you like `place`,
  `group`, `callsign`, `mhz`, `tone` and `note`. Ask your group before you share it.

### Line of sight, coverage and 3D

<p>
  <img src="images/line-of-sight.jpg" width="230" alt="Side view of the ground between you and a repeater, blocked by a mountain">
  <img src="images/3d-terrain.jpg" width="230" alt="3D terrain with the sight line drawn across it">
  <img src="images/coverage.jpg" width="230" alt="Estimated coverage of a repeater, shaded by signal strength">
</p>

Pick a station to see the ground between you and it, and whether hills block the path. Set the antenna heights at both
ends. **Coverage** colors the area a station should reach, and **3D** shows the terrain with the sight line drawn in,
and a compass that says which way you're looking. Tap it to look north.
These are estimates from ground heights. They don't know about trees or buildings.

## Trip

<p>
  <img src="images/trip.jpg" width="230" alt="Trip to Grand Junction by way of Moab, with two numbered stops and what to look for">
  <img src="images/trip-stations.jpg" width="230" alt="Choosing how far to look and up to 300 stations, with DMR repeaters in the list">
  <img src="images/plan-hike.jpg" width="230" alt="A 5 mile hike planned on the map, with its climb">
  <img src="images/trip-on-map.jpg" width="230" alt="The route on the map with its stops and the stations along it">
</p>

Enter where you're going. The app finds the route, then lists stations along it in driving order. Choose what to look for: FM,
digital and GMRS repeaters, DMR, Winlink, packet, APRS and airports. Set the bands, how far from the road to look and how many
to keep, then send them to your radio. When there are too many, each kind keeps a fair share.

Some are for the map only. All APRS stations share one frequency, and the radios here can't hold D-STAR, Fusion, P25, NXDN or
M17. A repeater that also has FM is sent as an FM channel. DMR adds one channel per talkgroup, for a DMR radio.
Airports are receive only and need a radio that can hear AM. You get one frequency for each airport, its weather if it has one.

Tap **+ Add a stop** to visit several places. Stops can be moved or removed, and the route is planned again each time, which
needs internet. A trip can list up to 300 stations. If that's more than one zone or group holds, fill one on the Radio tab,
then pick the next and fill that.

**Plan a hike on the map** follows trails instead of roads:

1. On the Trip tab, tap **Plan a hike on the map**, then tap the map where you'll start.
2. The first time in an area, tap **Download**. One download covers 5 degrees each way and is 7 to 65 MB for most of the US. After that, no signal is needed.
3. Tap where you're going, and more points to shape the route. For a loop, end where you started. The card shows the distance, climb and descent.
4. Tap **Save**. It's kept with your trips, where you can find the repeaters along it or change it.

Trails are from OpenStreetMap, which can be wrong or out of date, and very hard ones are left out. Climb is an estimate. Hikes go up to 60 miles.
Save the [topo map](#map) for the area too, so you can see where you are.

**Show on map** draws the route. The card at the top of the map opens the trip again, and its ✕ takes it off the map.

## APRS

<p>
  <img src="images/aprs.jpg" width="230" alt="Stations heard on APRS, with buttons for a message, weather and a beacon">
  <img src="images/weather.jpg" width="230" alt="Asking for a forecast by APRS">
  <img src="images/airport-report.jpg" width="230" alt="The newest weather report from Denver International in plain words">
  <img src="images/aprs-send.jpg" width="230" alt="Sending waiting Winlink email by APRS, with buttons for the Winlink commands">
  <img src="images/aprs-settings.jpg" width="230" alt="APRS settings: callsign, SSID and listening area">
</p>

- **Listen** by radio, internet or both. A station heard both ways shows once.
- **Messages:** tap **Message** to write one. There's an inbox, replies, and a mark when the other station confirms it got yours.
- **Beacon:** tap it to send your position once, or automatically.
- **Weather requests:** tap **Weather** on the APRS page and choose who to ask: WXBOT, WXYO, WXNOW or MPAD. The page says what each one is for. It sends only when you tap **Transmit** or **Send**. Replies are spelled out in plain words.
- **Airport weather:** tap **Weather**, then **Airport report**, then pick one of the nearest or type a code, such as KLAX or EGLL. You get the airport's newest report (METAR) in plain
  words, over the internet. It works worldwide, needs no callsign and transmits nothing. An airport on the map has a **Weather** button too. A METAR
  that arrives as an APRS message, such as from MPAD, is also spelled out. **View original** shows it as sent. Not for flight planning.
- **One page for everything you send:** pick **Message**, **Text** (to a phone), **Winlink** or **Position** at the top.
- **Winlink email by APRS:** email in your Winlink outbox, or still being written, shows under **Winlink**. Tap **Send**, check what goes out, and the
  app sends it line by line, waiting for Winlink to confirm each one. If Winlink asks for a login, the app asks you first. For 10 minutes after you send something to Winlink, and only
  while the page is open, the app also confirms each of Winlink's answers, because Winlink holds back the next one until the last is confirmed. By radio, that's a
  short transmission each time. The email stays in the outbox until Winlink says it was sent. Winlink doesn't take email to yourself by APRS, and its catalog can't read requests sent that way. It needs Radio or Internet
  listening on, and can't carry attachments or long email. Tried with the real Winlink server over the internet, not yet by radio.
- **SSID:** give each phone or radio its own number in **Settings → APRS**.

**With an RTL-SDR receiver:** tap **SDR** to hear APRS on 144.390 MHz without tying up a radio. The button shows when a receiver is
plugged in or the Receiver page has a network receiver's address. It keeps listening with the screen off, which uses more battery, and pauses
while the Receiver page or the map's aircraft use the receiver. It only receives; sending still needs a radio or the internet.
Tested with a real receiver, a NooElec plugged into a phone.

Sending by internet needs an APRS-IS passcode for your callsign. You enter it once, on your phone.

## Winlink

<p>
  <img src="images/winlink.jpg" width="230" alt="Winlink inbox and nearby gateways">
  <img src="images/winlink-message.jpg" width="230" alt="Reading a Winlink message">
</p>

Inbox, outbox and sent mail, with secure login. Connect by internet, or by radio through a 1200-baud gateway. The gateway
list is sorted closest first. To use one that isn't listed, tap **Radio**, then **Type a station**, and enter its callsign and frequency. The app remembers it. You need a Winlink account and your password, saved in **Settings → Winlink**.

An orange dot marks mail you haven't opened. To delete several messages, tap **Show all**, then **Select**, or press and hold any message.

### Weather by Winlink

Tap **Request weather** on the Winlink page. It starts with where you are:

- **7-day forecast** from the US National Weather Service, in plain words, with any warnings (US only).
- **5-day outlook** with temperature, wind and rain every 6 hours, for anywhere in the world.
- **Radar** and **satellite picture** for your area, plus pictures of the whole US and the surface chart.

<p>
  <img src="images/winlink-weather-request.jpg" width="230" alt="Request weather page near Denver, with the forecast picked">
  <img src="images/winlink-weather-forecast.jpg" width="230" alt="A 7-day forecast received by Winlink, shown day by day">
  <img src="images/winlink-weather-radar.jpg" width="230" alt="A radar picture received by Winlink, with a red dot on Denver">
</p>

Each one shows how long it takes to receive at 1200 baud. Add what you want to the outbox, connect to send it, then wait a minute or two
and connect again. Forecasts open as a day-by-day card, and a red dot marks where you are on the pictures. The dot is right to about
2 miles on a radar picture. Tap **Change** to ask for another town or a grid square,
or the three dots on a row to pick any of the 136 radars or 11 satellite regions.

**Other pictures** has 70 more, listed by area with the nearest sea first:

- **Satellite:** US West and East Coasts, Alaska, Central America, the Pacific, East Asia and Australia, some in infrared for use at night.
- **Sea charts:** fronts, wind and waves, time between waves, and upper air, from now to 96 hours ahead. They cover the North Pacific,
  the tropical Pacific, Hawaii and the Pacific islands, the Caribbean and the North Atlantic.
- **Hurricane danger areas,** from mid-May to November. Outside the season they say so.

Tap a received picture to fill the screen, then pinch to zoom. Wide ones open sideways, and a button turns them. Every picture was requested and checked on January 1, 2027. The sea charts come from
the US National Weather Service, East Asia's satellite picture from the Japan Meteorological Agency, and the small US radar from AccuWeather.

Forecasts come through [Saildocs](http://www.saildocs.com), a free service with its own [terms](http://www.saildocs.com/terms). It gets
your callsign and the nearest airport, or your place to about 7 miles. Pictures come from Winlink's catalog. Tried over the internet, not yet over a radio.

If no reply ever arrives, sign in at [winlink.org](https://winlink.org), open **My Account** and make sure no forwarding email address is set.

### Winlink on HF with a (tr)uSDX (experimental)

**Not tried with a real (tr)uSDX or on the air yet.** Only tested with simulated radios. Reports from real radios are welcome.

Reach a gateway hundreds of miles away with no internet, using a (tr)uSDX and one USB cable. The modem is
[XARA](https://github.com/NR5P/xara), built into the app. It's compatible with VARA HF and carries the radio's sound and keying
over that cable.

1. Connect an antenna made for the band. Plug the (tr)uSDX into the phone with a USB data cable and turn it on. It needs
   DL2MAN / PE1NNZ firmware with audio over USB.
2. Open **Messages → Winlink → HF** and choose **Built-in modem**. Pick a band and a gateway.
3. Listen on the gateway's frequency first, so you don't call over a contact in progress.
4. Tap **Connect** and let the app use the radio's USB cable if Android asks. The app sets the frequency and checks it. It
   transmits only after you confirm, and not at all if the radio doesn't report the right frequency.

While it runs, the page shows whether the radio is listening or transmitting and how loud it hears the band. The screen stays
on. Turning the phone is fine, but leaving the page or locking the phone ends the session. **Stop** ends it straight away.

> **Keep the radio's power switch in reach.** If the USB cable comes loose while the radio is transmitting, the app can't tell
> it to stop.

**If the built-in modem doesn't work for you,** or for other radios on a USB sound card such as a Digirig, choose **XARA app**.
Install XARA from its [releases page](https://github.com/NR5P/xara/releases) (the Android file is `xara-android.apk`, a test build),
enter your callsign and pick your radio and an HF mode there, and press **Start**. Set the radio's frequency yourself, in upper
sideband (USB), then connect from Ham Companion.

In the US, sending data on these bands takes a General license or higher. Mail on HF is slow, so keep messages short.

## Packet terminal

<p>
  <img src="images/packet-terminal.jpg" width="230" alt="Packet terminal, ready to connect">
</p>

**Messages → Packet.** Connect to a packet node or BBS, type commands and read replies. It has saved routes, digipeater paths, stations
heard and raw frames. Opening it only listens. **Connect** transmits. Works with the UV-Pro, the RT-950 Pro on Ferrite or a Hiram with APRS, and the UV-5R Mini
on HRL firmware.

**Tune** puts the radio on the node's frequency. It never transmits, and closing the terminal puts the radio back. If the app can't confirm
the frequency, it doesn't send. What it changes depends on the radio: see [Radios](radios.md). On the UV-5R Mini and the RT-950 Pro this is
**experimental**: it hasn't been tried on a real radio yet.

## JS8

<p>
  <img src="images/js8.jpg" width="230" alt="JS8 page with the ways to listen">
</p>

**Messages → JS8.** Short typed messages over very weak signals, mostly on HF.

> **Experimental: not tried on the air yet.** So far it has only run with simulated signals.

The phone reads and makes the tones itself, at all four speeds, so it needs only the radio's sound:

- **(tr)uSDX:** one USB data cable carries everything, with no VOX or interface box. Pick a band; the app sets the frequency and switches the
  radio to transmit. It needs DL2MAN / PE1NNZ firmware with audio over USB.
- **Microphone:** lay the phone next to the radio's speaker.
- **USB sound:** a radio with a sound card inside, such as the QMX, IC-7300 or IC-705, on a USB-C adapter.
- **SDR receiver:** listening only, on 12 m and up. It opens the Receiver page on JS8.

Set other radios to upper sideband on a frequency from the list on the page. Tap a message to answer its sender. The app stops listening when you leave the page.

> **Send, CQ, Ask report and Report transmit** on a (tr)uSDX, and on any other radio with VOX on. The app explains this before the first
> message. It never sends by itself, and it doesn't send on a (tr)uSDX that hasn't confirmed its frequency. **Stop sending** ends it at once.

> **Keep a (tr)uSDX's power switch in reach.** If the USB cable comes loose while it's transmitting, the app can't tell it to stop.

JS8 and Winlink take turns with the (tr)uSDX: leave one before starting the other.

### On the RT-950 Pro

Runs the JS8 screen of an RT-950 Pro on [Hiram](radios.md#hiram) from the phone. It shows decoded text, and lets you change band, send, answer
and call CQ.

> **Send, Answer and CQ transmit** on the radio's next 15-second slot, with no second confirmation.

## Radio

<p>
  <img src="images/radio-channels.jpg" width="230" alt="Channels read from a radio, in groups">
  <img src="images/add-channels.jpg" width="230" alt="Adding nearby channels by type, band and distance">
  <img src="images/talkgroups.jpg" width="230" alt="A pretend DM-32UV with the Talkgroups button and a DMR channel">
</p>

1. Tap **Read**. A backup is saved.
2. **Add channels:** from the map, by typing them in, or with **+ Add channels**: stations **Nearby**, **My presets** (saved or imported), or ready-made **Channel sets**.
3. Tap a channel, then tap the slot it should go in. If the slot is taken, you choose to replace or move what's there.
4. **Review & write.** The app lists every change, saves a backup, writes, reads back and compares.

<p>
  <img src="images/channel-sets.jpg" width="230" alt="Ready-made channel sets">
  <img src="images/named-radios.jpg" width="230" alt="A list of eleven made-up radios, each with a pencil and a trash can">
</p>

**Ready-made sets:** ham calling, NOAA weather, MURS, FRS/GMRS, marine, public safety interop, WWV time signals and airband.

**Your own presets:** save channels, a group, or several groups you read from one radio, and put them on another. Groups
saved together go back into separate groups, starting at the one you have open. You can also
import a CSV. DMR, YSF and NXDN channels are left out, and the app tells you which.

**Several radios:** tap the radio's name to pick another one, add one, or rename or forget any of them.

**DM-32UV:** its channels are read over the programming cable, and written on [RadioFoundry firmware](radios.md#writing-to-radiofoundry), FM and DMR. A DMR repeater adds
one channel for each talkgroup. **Talkgroups** shows what uses each one, and deletes those nothing uses.

**Receive only:** a switch in the channel window keeps a channel from transmitting.

**Also here:** rename and delete groups or zones, tune the radio, backups, a radio log, and exports for the UV-Pro and DM-32UV. What works depends on
the radio: see [At a glance](radios.md#at-a-glance).

**My repeaters** (in **Settings**): add repeaters the public lists are missing. Type them in, scan a photo or screenshot, or import a CHIRP CSV. Drop
a pin on the map to set the location.

## Receiver

<p>
  <img src="images/listen.jpg" width="230" alt="Receiver page with a button for each thing to listen to">
  <img src="images/sdr.jpg" width="230" alt="Receiver page tuned to a weather channel, with signals in the picture (simulated receiver)">
  <img src="images/ft8.jpg" width="230" alt="FT8 stations heard, with their distance and signal strength (simulated receiver, example callsigns)">
  <img src="images/sstv.jpg" width="230" alt="An SSTV picture being drawn (simulated receiver, made-up picture)">
  <img src="images/ft8-map.jpg" width="230" alt="FT8 stations on a map, with lines from your location (simulated receiver, example callsigns)">
</p>

**Listen → Receiver** listens with an RTL-SDR USB receiver, such as a NooElec NESDR. It can't transmit.

**Pick what to hear.** Each thing the receiver can do has its own button: weather, air traffic, FM radio, ham bands, APRS, FT8, JS8, pictures,
aircraft, ships, balloons and satellites. With a receiver plugged in, one tap starts listening. An amber dot marks what is still experimental.
The same buttons stay in a row at the top while you listen.

> **Listening, APRS and aircraft on 1090 MHz work with a real receiver**, a NooElec plugged into a phone. Tools marked experimental, and receivers on the
> network, have only run with simulated signals, so they may not work.
> If you try it, please [tell us how it went](https://github.com/eastman-ui/Ham-Companion-Eastman-Labs/issues), with your receiver's name and your phone.

- **Plugged into the phone:** needs a USB-C adapter. Receivers with an R820T, R860 or R828D tuner work directly. For others, use the free
  [SDR driver](https://play.google.com/store/apps/details?id=marto.rtl_tcp_andro) app.
- **On your network:** connects to a Raspberry Pi or computer running `rtl_tcp -a 0.0.0.0`. rtl_tcp has no password, so only use it on
  your own network. It sends about 1 GB every 8 minutes, so use Wi-Fi. This and the SDR driver are under **Other ways to connect**.
- **FM, AM, SSB (upper sideband) and broadcast FM,** from 24 to 1,766 MHz on most receivers, with squelch and gain.
- **Tune** by tapping the top or bottom of a digit, sliding the picture sideways, tapping a signal, or typing a frequency. The buttons go back
  to where you last were in each band.
- **Picture of the signals** 240 kHz to each side. The strongest are labeled, with the station's name when the app knows it.
- **FT8 (experimental):** tap the FT8 button to decode stations on 10 m, or switch to 12 m, 6 m or 2 m. After each 15-second turn it shows who was heard, how
  strong, their grid square and distance, and **All stations and map** draws them on a map. It only listens. It needs an antenna that works on
  the band, and the phone's clock right to about a second. 20 m and 40 m are below what most RTL-SDR receivers can tune.
  **Not yet tested with a real SDR receiver**, only with simulated signals.
- **Pictures (experimental):** draws SSTV pictures as they come in, from hams on 10 m or from the space station during its events. It knows Robot 36 and 72, Martin,
  Scottie and PD by itself, straightens them, and joins one that has already started. The last 100 stay on the phone, to share or save to your gallery.
  It looks for pictures on every FM and sideband frequency you listen to. **Not yet tested with a real SDR receiver**, only with simulated signals.
- **Scan** up or down the band you're in (on ham bands, the FM voice part or the sideband part). It checks every channel, stops on the first station it hears, and moves on when that one goes quiet.
  A broadcast station never does, so press Scan again for the next one.
- **Stations** lists your saved frequencies, NOAA weather channels, and airports and FM repeaters within 50 miles. **Scan** there goes
  round one list instead.

**Locking the phone or opening another app** doesn't stop the sound. A notification shows the frequency and has a **Stop** button. The phone
keeps working with the screen off, so this uses more battery. Tried with a NooElec receiver on one phone, locked for two minutes.

Opening another page in Ham Companion stops listening, because only one of them can use the receiver at a time. The same receiver can also show [aircraft, ships and weather balloons on the map](#map), which
have buttons on the page before you connect, and [APRS stations](#aprs) from **Messages → APRS**.

## Satellites (experimental)

<p>
  <img src="images/satellites.jpg" width="230" alt="Satellites coming over Denver, with when and how high">
</p>

Shows when ham satellites that use FM, and the space station, come over in the next 24 hours: when they rise, which way they go, and how high they
get. Passes that stay below 10° are left out. Tap one for its path over the sky and its frequencies.

- **Listen** keeps an RTL-SDR receiver tuned as the satellite moves. Its speed shifts the frequency by up to 10 kHz on 70 cm.
- **Add to radio** puts the channels in your Radio list. A radio can't follow the shift, so on 70 cm you get five channels. Start with the first
  as the satellite rises, and step through them. On 2 m, one channel is enough.
- **Listen-only channels can't transmit,** such as the space station's 145.800 MHz.
- The space station's packets on 145.825 MHz show on the Receiver page.
- **Pictures from the space station** draw themselves on the Receiver page. They are sent only during events, a few times a year, which [ARISS](https://www.ariss.org/)
  announces. In 2026 they were on 437.550 MHz, and before that on 145.800 MHz.

Transmitting needs a ham license. Satellites are switched on and off, so check the [AMSAT status page](https://www.amsat.org/status/) before a pass.

The app gets the orbits from [CelesTrak](https://celestrak.org/) at most once a day while you use the page, and works out the passes on your phone. Your location isn't sent.
Without internet they stay good for about a week. Frequencies come from [AMSAT's list](https://www.amsat.org/fm-satellite-frequency-summary/) of December 17, 2026.
The TEVEL2 satellites are left out because AMSAT lists them as unreliable, and ones for sideband and Morse aren't included yet.

**Not yet tried with a satellite.** The space station's position was checked against another tracker, and the tuning only with a simulated receiver.

## HF conditions

<p>
  <img src="images/hf-conditions.jpg" width="230" alt="HF band conditions and space weather">
</p>

Band ratings, Kp, and the maximum usable frequency from the nearest ionosonde. Needs internet, and shows the last reading without it.

## Band guide

<p>
  <img src="images/band-guide.jpg" width="230" alt="The band guide for a General license, with each kind of transmission in its own color">
</p>

Where each US license class may transmit and what it may send, from FCC rules 97.301, 97.305 and 97.313 as of January 2026, with the new 60 m
limits. The class comes from your callsign until you pick one. Type a frequency to check it and see only its band. The receiver, Activate and a channel's
details use your class too. Bands above 1.3 GHz aren't listed, and it's for US rules only.

## Lookup

<p>
  <img src="images/callsign-lookup.jpg" width="230" alt="Looking up W1AW">
</p>

Search US ham and GMRS licenses on the phone, with no internet. Tap **Log contact** to save one with the time, place and frequency filled in,
pick the mode, and add the signal reports.

**Signal reports:** tap how strong they were (1 to 9) and the app moves on to what they gave you, so two clear signals take two taps. If a
signal wasn't clear, tap that number first. CW gets a tone of 9 added, and FT8 and JS8 use a slider in dB. Tap **Type** to enter anything
else, such as 59+20.

## Contacts

<p>
  <img src="images/contact-log.jpg" width="230" alt="Contact log">
  <img src="images/contact-map.jpg" width="230" alt="Contacts on a map, with lines and the farthest one">
  <img src="images/signal-reports.jpg" width="230" alt="Logging a contact, with buttons for the signal reports">
</p>

Everyone you've logged, by day, newest first. Tap one to change it. Export the log from **⋯** as ADIF, the format most logging programs read, or as a CSV.

**Contact map:** tap **Map** above the list to see your contacts, with lines from where you were and the distance to each. The app
finds where they were from:

1. a grid square you type, or a pin you drop
2. their park (POTA) or summit (SOTA) number, which needs internet
3. otherwise the town on their license, shown as a hollow dot. Logging programs don't get this one, because it's only a guess

## Activate: parks and summits

<p>
  <img src="images/activation.jpg" width="230" alt="Three made-up contacts logged from Chatfield State Park">
</p>

Enter the number of the park (POTA) or summit (SOTA) you're at, then log each contact with only a callsign. The frequency, mode and 5-9
reports carry over.

- **It counts for you:** 10 contacts for a park, 4 for a summit, per UTC day. It warns when a contact wouldn't count again.
- **Export** saves the ADIF file pota.app takes, named the way they ask. For a summit, upload the file at sotadata.org.uk.
- **Parks on the air** lists who's on from a park now. Tap one to log them: their park is filled in, and the contact counts for your activation. **Map** shows them all.
- Summit names aren't looked up here, and there are no live summit spots.

## Nets

<p>
  <img src="images/nets.jpg" width="230" alt="A saved net, with when it is next">
  <img src="images/net-check-ins.jpg" width="230" alt="Taking check-ins on a net, with made-up callsigns">
</p>

Save the nets you join to see which is next, and get a reminder before it starts. If you run a net, **Check-ins** keeps the list: type a
callsign, mark who has traffic, then share the list or add it to your contacts. There's no public list of nets to load.

## Settings

<p>
  <img src="images/settings.jpg" width="230" alt="Settings page, opened with the gear">
  <img src="images/appearance.jpg" width="230" alt="The Eastman Labs theme, with accent colors and map icons">
  <img src="images/my-repeaters.jpg" width="230" alt="Adding your own repeaters">
</p>

<p>
  <img src="images/offline-maps.jpg" width="230" alt="Saved and imported maps">
  <img src="images/station-data.jpg" width="230" alt="Where station data comes from and how old it is">
  <img src="images/callsign-data.jpg" width="230" alt="Callsign data and updates">
  <img src="images/atak.jpg" width="230" alt="Sharing stations with ATAK">
</p>

- **Appearance:** 12 themes, five accent colors, and map icons that match the theme or come from one of four fixed sets. A preview shows every icon.
- **ATAK:** share APRS stations with ATAK on the same phone. Nothing is transmitted.
- **Maps, Station data, Callsigns:** offline copies and their dates, with refresh. [How to update them](data.md).
- **Move to a new phone:** save your settings, favorites, contact log, presets, own repeaters and trips to one file, and restore it on
  another phone. The Winlink password and APRS-IS passcode are left out, so enter those again. Mail, messages, maps and radio
  backups aren't in the file either. It holds your callsign, contacts and locations, so keep it private.

### Home screen widget

<p>
  <img src="images/widget.jpg" width="230" alt="The widget on a home screen, with the nearest repeaters and the HF bands">
</p>

The nearest FM repeaters and how the HF bands are doing. Add it from Settings, or from your home screen's widget list. It shows what's near where
you **last opened the app**, because following you would need your location all the time.

### Themes

![Themes: Night, Forest, Desert, Ocean, Alpine, Night vision, Ranger, Coyote, Wolf Grey, NVIS Green and Sunlight](images/themes.jpg)

Top row: Night, Forest, Desert, Ocean, Alpine, Night vision. Bottom row: Ranger, Coyote, Wolf Grey, NVIS Green, Sunlight.

**Eastman Labs** (pictured above, under Settings) uses the colors of the Eastman Labs patch: navy, cream, compass blue and amber. It comes second in the list and
sets its own accent color.

Each theme has its own map icon colors. Shapes help tell icons apart too: circles are voice repeaters, squares are Winlink and packet, hexagons
are APRS and diamonds are airports. Things that move (aircraft, ships, balloons and drones) have no badge, just their own two-tone shape. If you
picked an icon set before, it stays until you choose **Match theme**.
For something quieter, pick **Muted**, **Grey**, **White**, **Olive**, **Tan** or **Slate** in **Settings → Appearance → Map icons**. These also tone down
aircraft, ships, balloons and drones. Emergencies stay red.

Night vision uses deep reds only. NVIS Green changes colors only, and doesn't make a phone safe to use with night-vision goggles.
