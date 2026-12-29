#!/usr/bin/env python3
"""Builds app/src/main/assets/seed/tprfn.json (TPRFN packet BBS hubs) from K1AJD's network map API.

Usage: build.py DIR out.json   DIR holds hubs.json (network-api.php?action=hubs) and hub_<ID>.json (action=hub_info&id=<ID>).
Same shape as slimTprfn() in Tprfn.kt; sysop name and email are dropped.
"""
import datetime, json, os, sys

d = sys.argv[1]
hubs = json.load(open(os.path.join(d, "hubs.json")))["hubs"]
out = []
for h in hubs:
    p = os.path.join(d, f"hub_{h['id']}.json")
    info = (json.load(open(p)).get("info") or {}) if os.path.exists(p) else {}
    out.append({"id": h["id"], "description": h.get("description", ""), "lat": h.get("lat"), "lon": h.get("lon"), "grid": h.get("grid", ""),
                "info": {k: info[k] for k in ("frequencies", "modes", "services", "hours", "power") if k in info}})
json.dump({"asOf": datetime.date.today().isoformat(), "hubs": out}, open(sys.argv[2], "w"), separators=(",", ":"))
print(len(out), "hubs")
