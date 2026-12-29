#!/usr/bin/env python3
"""Turn MacWinlink's cached Packet 1200 gateway list into the app's seed (assets/seed/winlink.json).

MacWinlink (ARSFI) caches the list when you update channels online. Refresh it there, then run:
    python3 -I tools/winlink/from_macwinlink.py            # writes app/src/main/assets/seed/winlink.json
    python3 -I tools/winlink/from_macwinlink.py --check    # self-test only

Output uses the gateway-status JSON shape WinlinkParser.kt already reads (Gateways / GatewayChannels).
"""
import json, os, sys
from datetime import datetime, timezone

CACHE = os.path.expanduser("~/Library/Containers/org.arsfi.macwinlink/Data/Library/Caches/MacWinlink/modeCatalogs.json")
OUT = os.path.join(os.path.dirname(__file__), "../../app/src/main/assets/seed/winlink.json")
APPLE_EPOCH = 978307200  # 2001-01-01 UTC; MacWinlink stores Cocoa reference-date seconds


def last_status(ts):
    return datetime.fromtimestamp(ts + APPLE_EPOCH, timezone.utc).strftime("%a, %d %b %Y %H:%M:%S UTC")


def convert(catalogs):
    # modeCatalogs.json is a flat [mode, catalog, mode, catalog, ...] list
    cat = dict(zip(catalogs[0::2], catalogs[1::2])).get("Packet1200")
    if not cat:
        raise SystemExit("No Packet1200 catalog in MacWinlink's cache — update channels online in MacWinlink first.")
    out = []
    for g in cat["gateways"]:
        chans = [{
            "Frequency": int(c["frequency"]),
            "SupportedModes": "Packet 1200",
            "Gridsquare": g.get("gridsquare", ""),
            "OperatingHours": (c.get("hours") or {}).get("hours", ""),
        } for c in g.get("channels", []) if c.get("mode") == "Packet1200" and c.get("frequency")]
        if not chans or g.get("latitude") is None or g.get("longitude") is None:
            continue
        out.append({
            "Callsign": g["callsign"].strip().upper(),
            "Latitude": g["latitude"], "Longitude": g["longitude"],
            "LastStatus": last_status(g.get("lastUpdated", cat.get("lastUpdated", 0))),
            "Comments": "",
            "GatewayChannels": chans,
        })
    return {"Gateways": sorted(out, key=lambda g: g["Callsign"])}


def check():
    sample = ["Packet1200", {"gateways": [
        {"callsign": "w8abc-10 ", "latitude": 41.7, "longitude": -83.6, "gridsquare": "EN81", "lastUpdated": 819245865.4,
         "channels": [{"frequency": 145050000, "mode": "Packet1200", "hours": {"hours": "00-23"}},
                      {"frequency": 145070000, "mode": "VaraFM"}]},
        {"callsign": "NOPOS-10", "channels": [{"frequency": 145010000, "mode": "Packet1200"}]},
    ]}]
    g = convert(sample)["Gateways"]
    assert [x["Callsign"] for x in g] == ["W8ABC-10"], g
    assert g[0]["GatewayChannels"] == [{"Frequency": 145050000, "SupportedModes": "Packet 1200", "Gridsquare": "EN81", "OperatingHours": "00-23"}]
    assert g[0]["LastStatus"] == "Fri, 18 Dec 2026 00:17:45 UTC", g[0]["LastStatus"]
    print("self-check ok")


if __name__ == "__main__":
    check()
    if "--check" in sys.argv:
        sys.exit()
    data = convert(json.load(open(CACHE)))
    json.dump(data, open(OUT, "w"), separators=(",", ":"))
    n = len(data["Gateways"])
    newest = max(g["LastStatus"] for g in data["Gateways"]) if n else "-"
    print(f"wrote {n} gateways, {sum(len(g['GatewayChannels']) for g in data['Gateways'])} channels → {os.path.normpath(OUT)}")
