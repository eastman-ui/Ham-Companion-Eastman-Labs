# Radios and firmware

What each radio can do with Ham Companion depends on the firmware it runs. This page covers what you need, what works on
the factory firmware, what needs open or community firmware, and what has really been tried.

- [At a glance](#at-a-glance)
- [BTECH UV-Pro](#btech-uv-pro)
- [Radtel RT-950 Pro](#radtel-rt-950-pro)
- [Baofeng UV-5R Mini](#baofeng-uv-5r-mini)
- [Baofeng DM-32UV and other radios](#baofeng-dm-32uv-and-other-radios)
- [Using the app with no radio](#using-the-app-with-no-radio)
- [More than one radio](#more-than-one-radio)
- [Channel limits](#channel-limits)
- [Before you write to a radio](#before-you-write-to-a-radio)

## At a glance

| Mark | Meaning |
| --- | --- |
| ✅ | Works, and was seen working on a real radio |
| 🟡 | Built and tested with a simulated radio, but not yet confirmed on the air. Try it with care and [report back](https://github.com/eastman-ui/Ham-Companion-Eastman-Labs/issues) |
| ❌ | Not possible, or not supported |

| | UV-Pro<br>factory firmware | RT-950 Pro<br>factory firmware | RT-950 Pro<br>Ferrite | RT-950 Pro<br>Hiram | UV-5R Mini<br>factory firmware | UV-5R Mini<br>HRL firmware | DM-32UV<br>RadioFoundry | DM-32UV<br>factory or WaveX |
| --- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| Connects by | Bluetooth | Bluetooth | Bluetooth | Bluetooth | Bluetooth | Bluetooth | Cable | Cable |
| Read channels | ✅ | ✅ | ✅ | ✅ | 🟡 | ✅ | ✅ | 🟡 |
| Write channels | ✅ | ✅ | ✅ | ✅ | 🟡 | ✅ | ✅ | ❌ |
| Restore a backup | ✅ | ✅ | ✅ | ✅ | 🟡 | 🟡 | 🟡 | ❌ |
| Add and rename zones | ❌ | ❌ | 🟡 | 🟡 | ❌ | ❌ | ❌ | ❌ |
| DMR channels and talkgroups | ❌ | ❌ | ❌ | ❌ | ❌ | ❌ | ✅ ⁴ | Read only 🟡 |
| Tune the radio from the app | ✅ | ❌ | ✅ | ✅ | ❌ | 🟡 ³ | ❌ | ❌ |
| APRS by radio: receive | ✅ | ❌ | 🟡 | ✅ ¹ | ❌ | ✅ | ❌ | ❌ |
| APRS by radio: send | ✅ | ❌ | 🟡 | ✅ ¹ | ❌ | 🟡 | ❌ | ❌ |
| Automatic position beacon by radio | 🟡 | ❌ | 🟡 | 🟡 ¹ | ❌ | ❌ ² | ❌ | ❌ |
| Winlink email by radio | 🟡 | ❌ | 🟡 | 🟡 ¹ | ❌ | 🟡 ³ | ❌ | ❌ |
| Packet terminal (nodes and BBSes) | 🟡 | ❌ | 🟡 | 🟡 ¹ | ❌ | 🟡 ³ | ❌ | ❌ |
| JS8 (HF text) | ❌ | ❌ | ❌ | 🟡 | ❌ | ❌ | ❌ | ❌ |
| Airband channels (AM, receive only) | ❌ | ❌ | 🟡 | 🟡 | 🟡 | 🟡 | ❌ | ❌ |
| Shortwave time signals (WWV) | ❌ | ❌ | 🟡 | 🟡 | ❌ | ❌ | ❌ | ❌ |

¹ Only on a Hiram build that includes APRS. Older Hiram builds left it out. See [Hiram](#hiram).<br>
² The app can't read the Mini's frequency, so it won't send on its own.<br>
³ The app sets the frequency for the packet terminal and Winlink, or you set it on the radio yourself. See [HRL firmware](#hrl-firmware).<br>
⁴ Adding, editing and deleting were tried on a real radio, a DMR call on an added channel was not.

A **(tr)uSDX** can also send JS8 and Winlink on HF over one USB cable. That's experimental: see [JS8](features.md#js8) and
[Winlink on HF](features.md#winlink-on-hf-with-a-trusdx-experimental).

Maps, repeater search, line of sight, the trip planner, callsign lookup, APRS by internet and Winlink by internet need no
radio at all.

## BTECH UV-Pro

**Firmware:** the factory firmware. Nothing to flash. Keep it current with BTECH's own app
([firmware changelog](https://baofengtech.com/uv-pro-firmware-changelog/)). BTECH's changelog first lists Bluetooth KISS
mode in V0.7.11, so use that version or newer if you want to try KISS TNC mode.

This is the simplest radio to use: channels, APRS, Winlink and packet all run on the firmware it ships with.

**Set up**

1. Pair the radio in Android's Bluetooth settings.
2. Close the BTECH app, HTCommander and PocketPacket. The radio talks to one app at a time.
3. On the radio, **KISS TNC** and **Digital Mode** can be on or off. APRS was received on a real radio with both on, from
   version 0.9.79. If writing channels fails, turn KISS TNC off and try again: writing with it on hasn't been confirmed.
4. In the app: **Radio** tab → **UV-Pro** → **Read**.

**Good to know**

- Keep the radio on a **saved channel, not VFO mode**, before sending. In VFO mode it accepts a packet over Bluetooth and
  never transmits it. The app checks for this and says so.
- With KISS TNC off, set **squelch to 1 or more**. At 0 the radio treats the channel as always busy and won't send.
- The packet terminal and Winlink can switch the radio to the right frequency. They use a saved channel, or add one in an
  empty slot, and put the radio back when they finish. Switching from the packet terminal was seen working on a real
  radio. Switching from Winlink wasn't tried yet.
- Channel names hold 10 characters. The radio has a fixed number of groups.
- GMRS channels are written receive only unless you turn on **Transmit on GMRS**. See [GMRS channels](#gmrs-channels).

## Radtel RT-950 Pro

The app works out which firmware the radio runs the first time you tap **Read**.

### Factory firmware

**Firmware:** Radtel's own. Tested on **v0.29**. The app expects the 10 zones × 99 channels layout used from firmware
0.24 on, so update older radios first ([Radtel downloads](https://www.radtels.com/pages/software-download)).

**What you get:** reading, writing, backup and restore over Bluetooth. A read takes about 2 minutes.

**What you don't get:** APRS, Winlink or tuning by radio. Those need Ferrite, or a Hiram build with APRS.

- Channels 961 to 990 are locked in the app, because writing there could touch radio settings.
- Settings and calibration are never written.

### Ferrite

[Ferrite](https://ferritefw.dev/) is free, source-public firmware for this radio, by Alex Harvey. The app was tested with
**v0.9.18**.

**Install it:** with [Ferrite Console](https://github.com/FerriteFW/console/releases) and the programming cable. Console
makes you save a full backup before it installs anything, and can put the factory firmware back. Follow
[Ferrite's own guide](https://ferritefw.dev/manual/), and keep the backup and Radtel's `.BTF` file.

**What it adds:** much larger zones (up to 4,000 channels), adding and renaming zones, tuning slots A and C from the app,
APRS and Winlink by radio, and receive-only airband and shortwave channels.

**Set up**

1. Turn Bluetooth on: **MENU 0 9 2 1**, or hold **\*** and pick Bluetooth.
2. For APRS, set **APRS mode (MENU 0 5 3) to On, not KISS**. In KISS mode the radio doesn't answer the app.
3. Close Ferrite Console and Blue950. The radio talks to one app at a time.
4. If you set a Bluetooth PIN, the app asks for it when reading. APRS can't use a radio with a PIN, so remove it for that.
5. In the app: **Radio** tab → **RT-950 Pro** → **Read**.

**Good to know**

- **Unplug the programming cable to receive.** With it plugged in, the test radio heard nothing at all. Packets came in as
  soon as it was unplugged.
- For Winlink and the packet terminal, the app moves the radio's APRS frequency to the one you call on, then puts it back. That's the
  only frequency the radio sends packets on, and it goes in 5 kHz steps. The packet terminal hasn't been tried on a real RT-950 yet.
- Automatic beacons go out only while the radio's APRS frequency is 144.390 MHz.

### Hiram

[Hiram](https://github.com/RAD950-Mode/hiram) is independent, unofficial firmware built from Ferrite by Matt, NQ6N. It adds
HF and weak-signal modes, including JS8. It isn't affiliated with Ferrite or Radtel.

**Install it:** from Chrome or Edge on a computer at [hiramfirmware.org/install](https://hiramfirmware.org/install/), with
the programming cable. The page has you back up the radio first and can restore Radtel's firmware.

Everything under Ferrite above applies, plus **Messages → JS8**: watch the decoded text, change band, answer, send and call CQ
from the phone.

| Hiram build | APRS and Winlink in the app |
| --- | --- |
| Standard Hiram from December 28, 2026 | Radio and internet |
| Older builds, and builds without APRS | Internet only |

- **After changing firmware, tap Read once** on the Radio tab. Until then the app may remember the old one and hide the
  radio options.
- If the radio holds an unsent APRS message, it may transmit it when the app connects. The app warns you first and can
  cancel it. That warning hasn't been seen with a real waiting message yet.

## Baofeng UV-5R Mini

This is the **Mini**, with Bluetooth. The classic UV-5R isn't supported.

### Factory firmware

**What you get:** reading, writing, backup and restore over Bluetooth. No APRS, Winlink or packet.

1. On the radio: **MENU → Wireless CPS → ON**. It turns off each time the radio restarts.
2. In the app: **Radio** tab → **UV-5R Mini** → **Read**. The radio often shows up as "walkie-talkie".
3. After a write the radio may restart. Turn Wireless CPS on again before the next read or write.

### HRL firmware

[HRL firmware](https://bubsgarage.github.io/hrl-firmware/) (WABI) is community firmware from Hamer Radio Labs, a Bub's
Garage project. It's made from [Open UV-5R Mini](https://github.com/MegaTheLEGEND/Open-UV5R-Mini) by MegaTheLEGEND and
contributors.

**Check your radio first.** HRL is made for the **NRFB** kind of UV-5R Mini / UV-5G Mini. See **MENU → Radio Info** on the
radio. HRL's page
lists factory firmware **V0.04 or V0.05** for NRFB. As of December 28, 2026 it says the plain **NRF** kind isn't supported
yet, so don't flash HRL onto one.

**Install it:** from Chrome or Edge on a computer with the K1 programming cable. HRL's page also has a way back to
Baofeng's firmware.

| To do this | Put the radio on |
| --- | --- |
| Read or write channels | The main screen, with Bluetooth on |
| APRS | Its **APRS** screen, showing 144.390 (US) |
| Packet or Winlink | The main screen with Bluetooth on, and let the app tune it. Or open its **PACKET** screen on the right frequency yourself |

- Set your callsign on the radio, and squelch to 1 or more.
- For APRS and packet there's nothing to pair: the app finds the radio by name. For channels, pair once with the 6-digit
  code the radio shows.
- Close PocketPacket first.
- Writing sends only the channels that changed, so a few channels take much less time than on factory firmware.
- **Tune** in the packet terminal, and **Connect** to a Winlink gateway, set the radio's VFO, check it, and open the radio's PACKET
  screen. Your saved channels don't change. Read the radio once on the **Radio** tab first. Setting the frequency and going back to the
  channel were seen working on a real radio. The whole sequence from the app wasn't tried yet, so it's experimental.
- If the app can't confirm the frequency, it doesn't send, and says why.
- Afterwards the app puts the radio back. If it says it couldn't, press **EXIT** on the radio until the main screen shows, then **V/M**.
- The app can't see a frequency you change on the radio by hand.

## Baofeng DM-32UV and other radios

The **DM-32UV** has no Bluetooth, so the app uses its programming cable. It reads all three firmwares below, and writes to RadioFoundry only.

**Tried on a real radio with RadioFoundry:** reading, adding and deleting an FM channel, adding, editing and deleting DMR channels, and adding and
deleting a talkgroup.

**Not tried yet:** a DMR call on a channel the app added, moving or renaming channels, filling a zone, and restoring a backup. **Reading Baofeng's
firmware and WaveX is experimental:** neither has been tried on a real radio.

You need the two-pin programming cable, with a CH340 or FTDI chip, and a USB-C adapter for the phone. The radio's own USB-C socket
only charges it.

1. Push the cable all the way into the radio, plug it into the phone and turn the radio on.
2. On the Radio tab, add a radio and choose **DM-32UV**.
3. Tap **Read** and let the app use the cable.

The app works out which firmware the radio runs:

| Firmware | What it reads |
|---|---|
| Baofeng's own | Channels, zones and talkgroup names. Take off a programming password first |
| [RadioFoundry](https://github.com/RadioFoundry/RadioFoundry) | Channels, zones and talkgroup names. If it has none of its own yet, the ones Baofeng's firmware left |
| [WaveX](https://github.com/uv32-wavex/wavex-dm32) 1.4.1 or newer | Your zones, and the others the radio shows. First set **Settings > Scan & more > Cable** to **PC link** |

### Writing to RadioFoundry

<p>
  <img src="images/talkgroups.jpg" width="230" alt="A pretend DM-32UV with the Talkgroups button and a DMR channel">
</p>

You can add, edit, rename and delete channels in the zones the radio already has, then tap **Write**. A zone holds 80 channels.

- New channels are FM or DMR, 136 to 174 and 400 to 480 MHz. They use the power set on the radio.
- A DMR repeater from the map, **Add channels** or a trip adds one channel for each of its talkgroups. You can also type one in: tap ⋮ on an
  empty channel, then **Add channel** and **DMR**.
- A DMR channel hears and calls its own talkgroup. The app adds a talkgroup to the radio's list only if it isn't there yet.
- To delete talkgroups, tap **Talkgroups** under the radio's name. Only those that no channel, VFO or receive list uses can be deleted. A backup
  can't bring one back, but adding a channel with the same talkgroup does.
- Some repeaters have no published talkgroups. The app then uses talkgroup 9 on timeslot 2 and marks it as a guess.
- To transmit on DMR the radio needs your own DMR ID, from [radioid.net](https://radioid.net/). The app doesn't set it.
- Channels you made in another mode, such as P25, look like receive-only DMR channels here. Renaming or editing one makes it plain DMR.
- The app can't add, rename or delete zones yet.
- A channel can be in several zones. Renaming or editing it changes it in all of them. Deleting it takes it out of that zone only, and off the
  radio once no zone has it.
- RadioFoundry needs channels of its own first. If the app shows the ones Baofeng's firmware left, make a codeplug with RadioFoundry's editor.

Before each write the app reads the radio again and saves a backup. It writes only to RadioFoundry's channel, zone and talkgroup lists, never to
Baofeng's channels or the factory calibration, and reads back every part it changes. Leave the cable in until it's done.

### Presets and exports

You can save FM and AM channels as a preset and add them to another radio. Digital channels show their settings but can't go in a
preset. If a read fails, turn the radio off and on and try again. The radio log on the **⋯** menu shows what the radio answered.

You can also build a channel list on the phone and export:

- a **CSV** for the DM-32UV's own programming software (CPS)
- a **YAML codeplug** in [qdmr](https://dm3mat.darc.de/qdmr/)'s format, made for RadioFoundry's codeplug editor
- a **CSV** in the BTECH app's format, for the UV-Pro

The **Export** buttons are on the Radio tab, under your channels to add. Check the file in the other program before you write it to a
radio.

## Using the app with no radio

These need only the phone, and internet for some of them:

- the map, search, filters, line of sight, coverage, 3D view, radar and trips
- APRS by internet (APRS-IS). Sending needs your own APRS-IS passcode
- Winlink by internet. This needs your own Winlink account
- callsign lookup, contact log and HF conditions

With a USB receiver (RTL-SDR) you can also listen: see [Receiver](features.md#receiver). Listening, APRS and aircraft on 1090 MHz were tested with a NooElec receiver plugged into a phone. The other tools are experimental.

## More than one radio

Give each radio a name, such as "Truck" or "Go bag", even if several are the same model. On the Radio page, tap the radio's name to see them all:

<p>
  <img src="images/named-radios.jpg" width="230" alt="A list of eleven made-up radios, each with a pencil and a trash can">
</p>

- **Pick a radio** to use it. The app drops what it read from the last one, along with any changes you hadn't written, so channels can't go to the wrong radio.
- **+ Add a radio** asks for its kind and a name. The first time you tap **Read**, choose its Bluetooth device.
- **Pencil** renames that radio. **Rename radio** in **⋯** does the same for the radio in use.
- **Trash can** takes that radio off the list. Its backups stay.

Renaming and forgetting change only the app's list, never the radio.

The radio you pick is also the one APRS, Winlink and the packet terminal use. Backups show the radio's name.

**Two UV-5R Minis with HRL firmware:** the app finds these for APRS by a Bluetooth name they all share, not by which one you picked. Turn on only one
at a time when you use APRS, Winlink or packet. Reading and writing channels isn't affected.

## Is the radio still on?

After you read a radio, the Radio tab keeps checking that it's there. If it stops answering, the app hides its channels and
says so. Changes you haven't written are kept, and everything comes back when the radio does.

| Radio | How the app checks | Battery |
|---|---|---|
| UV-Pro | Stays connected while the Radio tab is open | About every 10 seconds |
| RT-950 Pro | Listens for its Bluetooth signal | When you read it |
| UV-5R Mini | Listens for its Bluetooth signal | Not reported |
| DM-32UV | Whether the cable is plugged into the phone, not whether the radio is on | Not reported |

It takes up to about 15 seconds to notice. None of this transmits. **This is experimental: it hasn't been tried on real radios yet.**

## Channel limits

How many channels the app can put on each radio:

| Radio | In one zone or group | On the whole radio |
| --- | --- | --- |
| UV-Pro | 30 | 30 in each of its groups. The app reads both numbers from the radio |
| RT-950 Pro, factory firmware | 99 (69 in zone 10) | 960. Channels 961 to 990 are never written |
| RT-950 Pro, Ferrite or Hiram | 256 | 4,000 |
| UV-5R Mini | 100 (99 in the last group) | 999 |
| DM-32UV on RadioFoundry | 80 | 1,024 |

**+ Add channels** goes up to the limit of one zone or group, and **Trip** goes past it so you can fill several. Once you've read the radio, **+ Add channels** also
shows how much room is left in the one you picked, and one tap on **Use** sets the number to fill it. For more, pick
another zone or group and add again from a different spot.

The app decides what goes on the radio like this:

- Channels outside the ham bands, or outside the radio's transmit bands, are written **receive only**. That includes FRS, MURS, marine, NOAA
  weather, public safety and airband, and GMRS unless you turn its transmit on.
- When you type in or edit a channel, turn on **Receive only** to keep it from transmitting. It is already on for a channel that is receive only.
- Some 70 cm repeaters in the public list have a 0.6 MHz offset, which belongs to 2 m. The app corrects those that RadioID.net has the right offset
  for, and their card says "Offset from RadioID.net". The rest are written **receive only**, so you don't transmit
  on the wrong frequency. Once you know the right offset, edit the channel and turn off **Receive only**.
- DMR, YSF, NXDN and other digital voice channels are left out. The one exception is DMR on a DM-32UV with RadioFoundry.
- Airband needs a radio that takes AM channels: the RT-950 Pro on Ferrite or Hiram, or the UV-5R Mini.

You're responsible for transmitting only where your license allows.

### GMRS channels

The **FRS / GMRS** set has channels 1 to 22, plus **15R to 22R** for repeaters: the same receive frequency, with transmit
5 MHz higher. Most GMRS repeaters also need a tone. Tap the channel on the radio to set it.

GMRS channels are receive only until you turn on **Transmit on GMRS**. The switch is in **+ Add channels**, and also shows when you
tap a GMRS channel in your list or edit one on the radio.

- The FCC requires a GMRS license, and a radio certified for GMRS. The UV-Pro, RT-950 Pro, UV-5R Mini and DM-32UV are
  not certified for it. Turning the switch on is your choice and your responsibility.
- **Channels 1 to 7** are limited to 5 watts. The app writes them at the middle level on the UV-Pro and RT-950 Pro. High on the UV-5R Mini
  is already 5 watts. An antenna with gain can still put you over the limit, which is measured as radiated power.
- **Channels 15 to 22 and the repeater channels** allow 50 watts, so they are written at high power.
- **Channels 8 to 14** stay receive only. They are limited to half a watt, and the lowest level on these radios is about 1 watt or more
  (not published for the UV-Pro).
- The DM-32UV and RadioFoundry exports always say high power.
- The switch sets up the channel. A radio whose own settings block those frequencies still won't transmit there.

## Before you write to a radio

- **Read first.** Each read saves a backup, and each write saves another.
- Close every other app and web page that talks to the radio.
- Stay close, and don't switch the radio off until the app says it's done.
- The app writes only what you changed, reads it back and compares. If a channel changed on the radio since you read it,
  the app stops and writes nothing. A UV-5R Mini on factory firmware saves only a complete upload, so there the whole set
  is sent, with settings unchanged.
- To undo, open **Backups** on the Radio tab, restore one and write.

Flashing other firmware is between you and that project. It can void a warranty, and a failed flash can leave a radio
unusable. Follow their instructions, save the backup they ask for, and know the way back before you start.
