# Updating the data and adding maps

Ham Companion keeps its station lists, callsigns and maps on the phone, so they work with no signal. They're only as fresh
as your last update. Before a trip, spend a few minutes on Wi-Fi with this page.

- [Update the databases](#update-the-databases)
- [Fix or add a repeater yourself](#fix-or-add-a-repeater-yourself)
- [Save the map for offline use](#save-the-map-for-offline-use)
- [Add a T.REX topo map](#add-a-trex-topo-map)
- [For developers: refresh the bundled data](#for-developers-refresh-the-bundled-data)

## Update the databases

| Data | Where to update it | Source | Good to know |
| --- | --- | --- | --- |
| Repeaters, including GMRS | **Settings → Station data → Refresh station data** | [HearHam](https://hearham.com/) | Replaces the downloaded list. Repeaters you added yourself stay |
| More DMR repeaters | Same button | [BrandMeister](https://brandmeister.network/) | About 1.2 MB. Only adds the ones missing from the list above. Not bundled with the app, so they appear after your first refresh |
| DMR talkgroups, and corrected offsets | Same button | [RadioID.net](https://radioid.net/) | |
| Winlink gateways, VHF/UHF and HF | Same button | The list that ships with [Pat](https://github.com/la5nta/pat) | Kept as it is if yours is newer |
| Packet BBSes and nodes | Same button | TPRFN and WW2BSA's packet directory | |
| Airports | **Settings → Station data → Update airports from FAA** | FAA | About 10 MB. The FAA publishes a new set every 28 days. The screen shows the next date |
| Callsigns (US ham and GMRS) | **Settings → Callsigns → Update from FCC** | FCC license files | About 0.5 MB. Works only if your copy is less than a week old |
| APRS digipeaters and iGates | Comes with app updates | Recorded from APRS-IS | Stations you hear live show up right away |

**Settings → Station data** shows the date of each list. If one source fails, the others still update and the old list is kept.

**Callsigns more than a week old?** The FCC keeps only the last seven days of changes, so the app can't catch up from
further back. Install the newest app release, which brings a full copy. Or build a file with
[`tools/callsign-db`](../tools/callsign-db/README.md), copy it to the phone and use **Settings → Callsigns → Import newer file**.

## Fix or add a repeater yourself

Public lists have gaps and old entries. **Settings → My repeaters** lets you add one by hand, fill it in from a photo, set its
place with a pin on the map, or import a list. Yours survive every refresh. To fix an entry for everyone, correct it at
[HearHam](https://hearham.com/) too.

## Save the map for offline use

1. On the **Map** tab, move the map until it shows the area you want.
2. Open **Settings → Maps** and tap **Download the area shown on the map**.
3. Wait for it to finish. The saved area is listed with its size.

## Add a T.REX topo map

The free [T.REX Map Server](https://maps.trex-arms.com/) makes detailed topographic maps with contour lines, shaded hills
and an optional UTM grid. Ham Companion can show them on the Map tab, with no signal needed.

**Make the map.** A computer is easiest.

1. Open [maps.trex-arms.com](https://maps.trex-arms.com/), or tap **Settings → Maps → Open T.REX map server**.
2. Choose the **ATAK** tab at the top left. The **Print** and **Garmin** tabs make files this app can't read.
3. Find your area, then drag the corners of the box to cover it, or tap **Fit to view**.
4. Set the **Zoom** range. Z12 to Z16 suits hiking. A wider range or bigger box makes a bigger file.
5. Choose light or dark, contours, grid and any layers you want.
6. Tap **Bake ATAK imagery (.mbtiles)** and keep that tab in front until it finishes. The page shows the time and size
   first. As an example, it estimated 57 seconds and 8 MB for an area of 8 × 9 km.

**Put it in the app.**

1. Copy the `.mbtiles` file to the phone, for example into **Downloads**.
2. Open **Settings → Maps → Import .mbtiles map** and pick the file.
3. Go to the **Map** tab and move to that area. To switch the map off and on, use **Imported maps** in the map's filter menu.

**If it doesn't work**

| You see | Do this |
| --- | --- |
| "Not an MBTiles map file." | You picked another kind of file. Use the **ATAK** tab, and check that the name ends in `.mbtiles` |
| "Vector MBTiles aren't supported" | The file holds map shapes, not pictures. T.REX's ATAK export is the right kind |
| Nothing on the map | Move to the area you exported, zoom in, and check that **Imported maps** is lit |
| The map is blurry up close | Export again with a higher top zoom |

Picture-based `.mbtiles` maps from other tools work too. To remove one, use **Remove** next to it in **Settings → Maps**. The
same file also works in ATAK: copy it into `atak/imagery`.

T.REX ARMS isn't connected with this project. Its maps carry credits for OpenStreetMap and other sources, so keep those
with any copy you share.

## For developers: refresh the bundled data

Each release ships with a copy of every list, so the app works on first launch. The scripts are in [`tools/`](../tools),
and each one explains its input files at the top.

| Bundled file in `app/src/main/assets/seed` | Built by |
| --- | --- |
| `hearham.json` | Saved from `https://hearham.com/api/repeaters/v1`. Set `hearham_as_of` in `seed.properties` to that day |
| `dmr-talkgroups.json` | `tools/dmr/build.py` |
| `winlink.json` | `tools/winlink/from_macwinlink.py` (needs MacWinlink on a Mac) |
| `winlink-hf.json` | `tools/winlink/hf_from_pat.py`, with Pat's published list |
| `tprfn.json` | `tools/tprfn/build.py` |
| `packet-directory.kml` | `tools/packet-directory/build.py`. Set `packetDirectoryAsOf` in `seed.properties` |
| `airports.json` | `tools/airports/build.py` |
| `aprs-infra.json` | `tools/aprs-infra/capture_infra.py --call YOURCALL`. It listens for about 4 hours and never sends |
| `data/callsigns.sqlite`, in the project folder | [`tools/callsign-db`](../tools/callsign-db/README.md). Too big for the repository, so git ignores it |
