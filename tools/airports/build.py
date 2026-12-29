#!/usr/bin/env python3
"""Builds app/src/main/assets/seed/airports.json from the FAA's NASR 28-day subscription (public domain).

Get the current cycle's CSVs from
https://www.faa.gov/air_traffic/flight_info/aeronav/aero_data/NASR_Subscription/ (the "extra" CSV zips):
  <date>_APT_CSV.zip -> APT_BASE.csv     <date>_FRQ_CSV.zip -> FRQ.csv
Usage: build.py APT_BASE.csv FRQ.csv out.json

Keeps operational public-use airports and seaplane bases, and the VHF airband voice frequencies a listener wants:
ATIS, AWOS/ASOS (weather by voice), tower, ground, CTAF and UNICOM. Receive only: the app never transmits on these.
Phone numbers in the FAA files are deliberately not copied.
"""
import csv, json, re, sys


def title(s):
    return re.sub(r"[A-Za-z']+", lambda m: m.group() if m.group() in ("FAA", "II", "III") else m.group().capitalize(), s) if s else None


NOT_K = {"AK", "HI", "PR", "VI", "GU", "AS", "MP"}  # outside the contiguous US the K prefix doesn't apply


def ident(r):
    """ICAO code; else the K + 3-character FAA ID that weather reports and pilots use (KI69); else the FAA ID."""
    lid = r["ARPT_ID"]
    if r["ICAO_ID"]: return r["ICAO_ID"]
    return "K" + lid if len(lid) == 3 and r["STATE_CODE"] not in NOT_K else lid


def kind_of(r):
    if r["FACILITY_TYPE"] == "ASOS_AWOS":
        site = r["SERVICED_SITE_TYPE"] or "AWOS"
        return ("ASOS" if site.startswith("ASOS") else "AWOS"), site
    use = r["FREQ_USE"].upper()
    if "ATIS" in use: return "ATIS", " ".join(x for x in (use if use != "ATIS" else "", r["SECTORIZATION"]) if x)
    if use.startswith("CTAF"): return "CTAF", ""
    if use.startswith("UNICOM"): return "UNICOM", ""
    if use.startswith("LCL"): return "TWR", " ".join(x for x in (r["TOWER_OR_COMM_CALL"], r["SECTORIZATION"]) if x)
    if use.startswith("GND"): return "GND", r["SECTORIZATION"]
    return None, None


def build(apt_csv, frq_csv):
    airports, as_of = {}, None
    for r in csv.DictReader(open(apt_csv, encoding="latin-1")):
        if r["SITE_TYPE_CODE"] in ("A", "C") and r["ARPT_STATUS"] == "O" and r["FACILITY_USE_CODE"] == "PU":
            as_of = r["EFF_DATE"].replace("/", "-")
            airports[r["ARPT_ID"]] = {
                "id": ident(r), "name": title(r["ARPT_NAME"]), "city": title(r["CITY"]),
                "lat": round(float(r["LAT_DECIMAL"]), 5), "lon": round(float(r["LONG_DECIMAL"]), 5), "freqs": [],
            }
    for r in csv.DictReader(open(frq_csv, encoding="latin-1")):
        a = airports.get(r["SERVICED_FACILITY"])
        m = re.match(r"\d+\.\d+", r["FREQ"])
        if a is None or m is None:
            continue
        mhz = round(float(m.group()), 3)
        kind, desc = kind_of(r)
        if kind and 118.0 <= mhz <= 137.0 and not any(f[0] == kind and f[1] == mhz for f in a["freqs"]):
            a["freqs"].append([kind, mhz, (desc or "").strip()])
    out = sorted((a for a in airports.values() if a["freqs"]), key=lambda a: a["id"])
    return {"asOf": as_of, "source": "FAA NASR", "airports": out}


if __name__ == "__main__":
    data = build(sys.argv[1], sys.argv[2])
    with open(sys.argv[3], "w", encoding="utf-8") as f:
        json.dump(data, f, separators=(",", ":"))
    print(len(data["airports"]), "airports,", sum(len(a["freqs"]) for a in data["airports"]), "frequencies, as of", data["asOf"])
