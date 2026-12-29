#!/usr/bin/env python3
"""Build the compact offline callsign database from FCC ULS weekly "complete" files.

Usage:
  python3 build_callsign_db.py --amateur l_amat.zip [--gmrs l_gmrs.zip] --out callsigns.sqlite

Only active licenses (HD status 'A') are kept. Street addresses are never stored.
Stdlib only.
"""
import argparse
import io
import os
import sqlite3
import zipfile

SCHEMA = """
CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT);
CREATE TABLE callsign(call TEXT PRIMARY KEY, service TEXT,
  name TEXT, license_class TEXT, city TEXT, state TEXT, zip TEXT,
  grant_date TEXT, expiry_date TEXT) WITHOUT ROWID;
"""
SERVICES = {"HA": "HAM", "HV": "HAM", "ZA": "GMRS"}


def _lines(z, name):
    with z.open(name) as f:
        for line in io.TextIOWrapper(f, encoding="latin-1", newline=""):
            line = line.rstrip("\r\n")
            if line:
                yield line.split("|")


def _iso(mdy):
    if not mdy or mdy.count("/") != 2:
        return None
    m, d, y = mdy.split("/")
    return f"{y}-{m.zfill(2)}-{d.zfill(2)}"


def _as_of(z):
    y, m, d = z.getinfo("HD.dat").date_time[:3]
    return f"{y:04d}-{m:02d}-{d:02d}"


def _read(zip_path):
    """Yield callsign rows (call, service, name, class, city, state, zip, grant, expiry) from one ULS zip."""
    with zipfile.ZipFile(zip_path) as z:
        active = {}  # usi -> [call, service, grant, expiry]
        for f in _lines(z, "HD.dat"):
            if len(f) > 8 and f[5] == "A" and f[6] in SERVICES:
                active[f[1]] = [f[4], SERVICES[f[6]], _iso(f[7]), _iso(f[8])]
        ent = {}
        for f in _lines(z, "EN.dat"):
            if len(f) > 18 and f[5] == "L" and f[1] in active:
                full = " ".join(p for p in (f[8], f[9], f[10]) if p).strip()
                ent[f[1]] = (full or f[7] or None, f[16] or None, f[17] or None, f[18][:5] or None)
        cls = {}
        if "AM.dat" in z.namelist():
            for f in _lines(z, "AM.dat"):
                if len(f) > 5 and f[1] in active and f[5]:
                    cls[f[1]] = f[5]
        for usi, (call, svc, grant, exp) in active.items():
            name, city, state, zp = ent.get(usi, (None, None, None, None))
            yield (call, svc, name, cls.get(usi), city, state, zp, grant, exp)
        return _as_of(z)


def build(amateur_zip, gmrs_zip, out_path):
    tmp = out_path + ".tmp"
    if os.path.exists(tmp):
        os.remove(tmp)
    db = sqlite3.connect(tmp)
    db.executescript(SCHEMA)
    as_of = []
    for path in filter(None, (amateur_zip, gmrs_zip)):
        gen = _read(path)
        while True:
            try:
                db.execute("INSERT OR REPLACE INTO callsign VALUES (?,?,?,?,?,?,?,?,?)", next(gen))
            except StopIteration as done:
                as_of.append(done.value)
                break
    db.execute("INSERT INTO meta VALUES ('as_of', ?)", (min(as_of),))
    db.commit()
    db.execute("VACUUM")
    db.close()
    os.replace(tmp, out_path)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--amateur", required=True)
    p.add_argument("--gmrs")
    p.add_argument("--out", required=True)
    a = p.parse_args()
    build(a.amateur, a.gmrs, a.out)
    n = sqlite3.connect(a.out).execute("SELECT count(*) FROM callsign").fetchone()[0]
    print(f"{n} active licenses -> {a.out} ({os.path.getsize(a.out) / 1e6:.1f} MB)")


if __name__ == "__main__":
    main()
