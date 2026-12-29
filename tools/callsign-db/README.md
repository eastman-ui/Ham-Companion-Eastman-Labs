# Callsign database builder

Turns the FCC ULS weekly "complete" files into one compact SQLite file the app imports (More → Callsigns → Import newer file).

## Build

```bash
curl -O https://data.fcc.gov/download/pub/uls/complete/l_amat.zip   # amateur, ~193 MB
curl -O https://data.fcc.gov/download/pub/uls/complete/l_gmrs.zip   # GMRS (service ZA), ~57 MB
python3 tools/callsign-db/build_callsign_db.py --amateur l_amat.zip --gmrs l_gmrs.zip --out data/callsigns.sqlite
```

The app build bundles `data/callsigns.sqlite` into the APK (about +37 MB compressed) and installs it on first launch, or when an update carries newer data. `tools/release.sh` refuses to release without it. To get newer data onto the phone between releases, copy the file over and use More → Callsigns → Import newer file.

- FCC refreshes the complete files weekly (Sunday).
- Only active licenses (status `A`) are kept. Street addresses, phone and email are never stored — only name, class, city, state, ZIP and dates.
- Club stations have no operator class (blank `license_class`).

## Result (2026-12-20 build)

1,312,983 active licenses (822,207 amateur, 490,776 GMRS) — 98.3 MB (37 MB gzipped), about 17 s on an M-series Mac.

## Test

```bash
python3 -m unittest tools/callsign-db/test_build_callsign_db.py
```
