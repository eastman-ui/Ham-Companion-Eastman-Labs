# Roadmap

Ideas for what comes next, based on what each supported radio and its firmware can do. **These aren't promises, and none
of them have dates.** Want one sooner, or have the radio to test it? [Open an issue](https://github.com/eastman-ui/Ham-Companion-Eastman-Labs/issues).

What works today is in [Radios and firmware](radios.md).

## First: confirm what's already built

These are in the app but haven't been proven on the air. Reports from real radios help most here.

| Radio | Needs a real-world test |
| --- | --- |
| UV-Pro | Winlink by radio, automatic position beacon, a full packet session with a node |
| RT-950 Pro on Ferrite or Hiram | Winlink by radio, automatic beacon, adding and renaming zones, WWV channels, sending JS8 (Hiram) |
| UV-5R Mini, factory firmware | Reading, writing, backup and restore |
| UV-5R Mini, HRL firmware | Winlink by radio, sending APRS and packet, restoring a backup |
| DM-32UV on RadioFoundry | A DMR call on a channel the app added, moving and renaming channels, filling a zone, restoring a backup |
| DM-32UV on factory or WaveX firmware | Reading |
| All of them | Noticing that the radio was switched off |

## For every radio

- **Setup help inside the app:** steps for your radio and firmware, with ⓘ tips next to the settings that cause trouble.
- **One "Update everything" button,** with a reminder when a list gets old.
- **Callsign catch-up:** download a full newer copy when yours is more than a week old.
- **Open a map straight from Downloads:** share an `.mbtiles` file to the app, instead of finding it from Settings → Maps.
- **Buildings in 3D and line of sight.** The app's map data already includes building outlines, many with heights. They
  could be drawn in the 3D view and count as obstacles near each end of a path. Many smaller buildings only carry a
  default height, and trees would still be missing, so results would stay estimates.
- **Try JS8 on the air,** listening and sending, also with a real (tr)uSDX over USB. Then: keying other radios over USB instead of VOX, and the UV-Pro's sound over Bluetooth.
- **Try the drones layer near a real drone,** over Bluetooth and Wi-Fi. So far it has only met simulated ones.

## HF

- **Try Winlink on HF with a real (tr)uSDX.** The modem is built in and passes mail between simulated radios, but it hasn't
  met a real one yet. The right transmit level, and what the radio does when its cable comes loose, need checking first.

## SDR receiver

- **Test it with real SDR receivers.** NOAA weather, APRS and aircraft have worked with one NooElec receiver plugged into a phone. FT8, SSTV pictures, aircraft on 978 MHz, ships, weather balloons and network receivers haven't been tried yet, and other receivers would be good to hear about.
- **Hear weaker aircraft** by sampling faster, now that the 1090 MHz decoder has worked with a real receiver.
- **Where a weather balloon will land,** worked out from its path and the wind, and the iMet-4 transmitter that some US stations fly.
- **Temperature and humidity from balloons you hear yourself,** which the app only shows for balloons from SondeHub.
- **Free weather from 978 MHz.** In the US, ground stations send radar pictures, airport weather and warnings to planes there, which the receiver could show with no internet.
- **More from satellites:** try it with real ones, the space station's pictures too, then weather pictures from the Meteor satellites, and satellites for sideband and Morse.
- **Lower bands (20 m, 40 m)** through an upconverter, by letting you enter how far it moves the frequency.

## BTECH UV-Pro

- **BSS messages.** BTECH's own short-message format. [HTCommander](https://github.com/Ylianst/HTCommander) supports it.
- **Sister radios.** [benlink](https://github.com/khusmann/benlink) lists the Radioddity GA-5WB as using the same
  Bluetooth protocol, with the Vero VR-N76, VR-N7500 and BTECH GMRS-Pro as likely but untested. This needs owners willing to test.

## Radtel RT-950 Pro

**On Ferrite.** Its [published link protocol](https://ferritefw.dev/dev/link-protocol/) already allows these:

- **Set the radio's clock** from the phone.
- **Send waypoints** both ways: a pin on the map to the radio, and the radio's saved places to the map.
- **Store each repeater's position** with its channel, which Ferrite can use to sort by distance.
- **Update satellite data** for the radio's own satellite tracking, without a computer.
- **Edit quick messages, contacts and scan ranges** on the phone.
- **Edit the radio's APRS settings:** path, symbol, comment and beacon timing.

**On Hiram:**

- **More digital modes** on the phone, starting with FT8. JS8 is the only one so far. This depends on what Hiram makes
  available over Bluetooth.
- **Log contacts** made on the radio in the app's contact log.

**On factory firmware:** channels only, because the app has no way to use APRS or tuning there.

## Baofeng UV-5R Mini

**On HRL firmware:**

- **Tune from the app.** Today you set the frequency on the radio. This needs HRL to offer it over Bluetooth, and it would
  also make automatic beacons safe to turn on.
- **CW from the phone.** HRL can send and read Morse on the radio. This also needs a way in over Bluetooth.

**On [Open UV-5R Mini](https://github.com/MegaTheLEGEND/Open-UV5R-Mini),** the project HRL is made from: test it, and list
what works. It also runs on the NRF kind of Mini, which HRL's installer says not to flash.

**On factory firmware:** channels only.

## Baofeng DM-32UV

- **Add, rename and delete zones** on RadioFoundry.
- **DMR channels in presets.** Presets hold only FM and AM channels today.
- **Writing on Baofeng's own firmware and WaveX.** Reading them needs a real-world test first.

## Not planned

- **Transmitting without you asking.** The app sends when you tap, or when you switch on a beacon yourself.
- **Opening up transmit outside the ham bands.** Those channels stay receive only.
