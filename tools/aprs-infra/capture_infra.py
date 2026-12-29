#!/usr/bin/env python3
"""Build the bundled APRS digipeater / iGate list from the public APRS-IS full feed.

Receive only: logs in with passcode -1 and never sends a packet. Keeps only infrastructure
(digipeaters and iGates) that beacon a position inside the 144.390 MHz region (North America);
mobile and home stations are never stored.

  python3 tools/aprs-infra/capture_infra.py --minutes 240 --out app/src/main/assets/seed/aprs-infra.json

The output is rewritten every 5 minutes, so a run cut short still leaves a usable file.
"""
import argparse, datetime, json, os, re, socket, sys, time

GENERIC = re.compile(r"^(WIDE\d?(-\d)?|TRACE\d?(-\d)?|RELAY|ECHO|GATE|TCPIP|TCPXX|NOGATE|RFONLY|q\w\w)\*?$", re.I)
CALL = re.compile(r"^[A-Z0-9]{3,6}(-\d{1,2})?$")
REGION = (15.0, 72.0, -170.0, -50.0)  # lat min/max, lon min/max: where 144.390 MHz is the APRS frequency


def parse_line(line):
    """TNC2 'SRC>DST,PATH:INFO' -> (src, path list, info) or None."""
    if not line or line.startswith("#") or ">" not in line or ":" not in line:
        return None
    head, info = line.split(":", 1)
    src, rest = head.split(">", 1)
    return src.strip().upper(), rest.split(",")[1:], info


def path_roles(path):
    """(used digipeater calls, iGate call or None) from a path."""
    digis, igate = [], None
    rf = []
    for i, p in enumerate(path):
        if p.startswith("qA"):
            if p in ("qAR", "qAO", "qAo", "qAS") and i + 1 < len(path):
                igate = path[i + 1].upper()
            break
        rf.append(p)
    last_used = max((i for i, p in enumerate(rf) if p.endswith("*")), default=-1)
    for p in rf[: last_used + 1]:
        c = p.rstrip("*").upper()
        if not GENERIC.match(c) and CALL.match(c):
            digis.append(c)
    if igate and not CALL.match(igate):
        igate = None
    return digis, igate


def _b91(s):
    v = 0
    for ch in s:
        o = ord(ch) - 33
        if not 0 <= o < 91:
            raise ValueError
        v = v * 91 + o
    return v


def parse_position(info):
    """(lat, lon, symbol 'table+code', comment) for ! = / @ position reports, else None."""
    if not info or info[0] not in "!=/@":
        return None
    body = info[8:] if info[0] in "/@" else info[1:]
    try:
        if body[:1].isdigit():  # uncompressed: DDMM.mmN T DDDMM.mmW C
            m = re.match(r"^(\d{2})([\d ]{2}\.[\d ]{2})([NS])(.)(\d{3})([\d ]{2}\.[\d ]{2})([EW])(.)", body)
            if not m:
                return None
            lat = int(m.group(1)) + float(m.group(2).replace(" ", "0")) / 60
            lon = int(m.group(5)) + float(m.group(6).replace(" ", "0")) / 60
            if m.group(3) == "S": lat = -lat
            if m.group(7) == "W": lon = -lon
            sym, comment = m.group(4) + m.group(8), body[19:]
        else:  # compressed: T YYYY XXXX C cs t
            if len(body) < 13:
                return None
            lat = 90 - _b91(body[1:5]) / 380926.0
            lon = -180 + _b91(body[5:9]) / 190463.0
            sym, comment = body[0] + body[9], body[13:]
    except (ValueError, IndexError):
        return None
    if not (-90 <= lat <= 90 and -180 <= lon <= 180) or (lat == 0 and lon == 0):
        return None
    comment = "".join(ch for ch in comment if 32 <= ord(ch) < 127).strip()[:60]
    return round(lat, 5), round(lon, 5), sym, comment


class Collector:
    def __init__(self):
        self.pos = {}       # call -> (lat, lon, sym, comment, unix time)
        self.digis = set()  # seen digipeating
        self.igates = set() # seen gating

    def add(self, line):
        p = parse_line(line)
        if not p:
            return
        src, path, info = p
        digis, igate = path_roles(path)
        self.digis.update(digis)
        if igate:
            self.igates.add(igate)
        pos = parse_position(info)
        if pos and CALL.match(src):
            self.pos[src] = pos + (int(time.time()),)

    def stations(self):
        out = []
        lat0, lat1, lon0, lon1 = REGION
        for call, (lat, lon, sym, comment, t) in self.pos.items():
            code = sym[1:2]
            is_digi = call in self.digis or code == "#"
            is_igate = call in self.igates or code == "&"
            if not (is_digi or is_igate) or not (lat0 <= lat <= lat1 and lon0 <= lon <= lon1):
                continue
            out.append({"call": call, "kind": "digi" if is_digi else "igate", "lat": lat, "lon": lon,
                        "symbol": sym, "comment": comment, "heard": t})
        return sorted(out, key=lambda s: s["call"])


def write(collector, out_path):
    tmp = out_path + ".tmp"
    with open(tmp, "w") as f:
        json.dump({"as_of": datetime.date.today().isoformat(), "stations": collector.stations()}, f, separators=(",", ":"))
    os.replace(tmp, out_path)


def run(minutes, out_path, call, host="rotate.aprs2.net", port=10152):
    c = Collector()
    end = time.time() + minutes * 60
    next_write = time.time() + 300
    while time.time() < end:
        try:
            with socket.create_connection((host, port), timeout=30) as s:
                s.settimeout(120)
                s.sendall(f"user {call} pass -1 vers HamCompanion-infra 0.4\r\n".encode())
                f = s.makefile("r", encoding="latin-1", newline="\n")
                for line in f:
                    c.add(line.rstrip("\r\n"))
                    if time.time() >= next_write:
                        write(c, out_path); next_write = time.time() + 300
                        print(f"{len(c.pos)} positions, {len(c.stations())} infrastructure", flush=True)
                    if time.time() >= end:
                        break
        except OSError as e:
            print(f"reconnecting: {e}", file=sys.stderr, flush=True)
            time.sleep(10)
    write(c, out_path)
    print(f"done: {len(c.stations())} digipeaters/iGates -> {out_path}")


if __name__ == "__main__":
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument("--minutes", type=float, default=240)
    a.add_argument("--out", required=True)
    a.add_argument("--call", default="N0CALL")
    x = a.parse_args()
    run(x.minutes, x.out, x.call)
