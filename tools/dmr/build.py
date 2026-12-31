#!/usr/bin/env python3
"""Builds app/src/main/assets/seed/dmr-talkgroups.json from RadioID.net's repeater list.

Usage: build.py rptrs.json out.json      (rptrs.json from https://radioid.net/static/rptrs.json, updated daily)

Keeps, per repeater ID (HearHam's "internet_node"): color code, network, and its talkgroups as
[talkgroup, timeslot, name], and its frequency "f" and offset "o" in MHz. Trustees, map_info text (which holds emails) and everything else are not copied.
"""
import datetime, json, sys


def build(rptrs):
    out = {}
    for r in rptrs["rptrs"]:
        if r.get("identity_type") != "DMR" or r.get("status", "").upper() not in ("ACTIVE", "ON-AIR"):
            continue
        tgs = sorted({(int(t["talkgroup"]), int(t["timeslot"]), (t.get("description") or "").strip()[:16])
                      for t in r.get("talkgroups") or [] if str(t.get("timeslot")) in ("1", "2") and int(t["talkgroup"]) > 0},
                     key=lambda t: (t[1], t[0]))
        seen, keep = set(), []
        for tg, ts, name in tgs:  # one name per talkgroup+slot
            if (tg, ts) not in seen:
                seen.add((tg, ts)); keep.append([tg, ts, name])
        net = (r.get("ipsc_network") or "").strip()[:24]  # a few owners typed their email here
        entry = out[str(r["id"])] = {"cc": r.get("color_code"), "net": net if net and "@" not in net else None, "tgs": keep}
        for key, field in (("f", "frequency"), ("o", "offset")):
            try:
                entry[key] = float(str(r.get(field) or "").strip())
            except ValueError:
                pass
    return {"asOf": datetime.date.today().isoformat(), "repeaters": out}


if __name__ == "__main__":
    data = build(json.load(open(sys.argv[1], encoding="utf-8")))
    with open(sys.argv[2], "w", encoding="utf-8") as f:
        json.dump(data, f, separators=(",", ":"))
    r = data["repeaters"]
    print(len(r), "repeaters,", sum(1 for v in r.values() if v["tgs"]), "with talkgroups,", sum(len(v["tgs"]) for v in r.values()), "talkgroups")
