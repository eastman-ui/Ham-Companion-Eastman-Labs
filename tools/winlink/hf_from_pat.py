#!/usr/bin/env python3
"""Cut Pat's published Winlink gateway list down to the VARA HF channels, for assets/seed/winlink-hf.json.

    curl -sL https://raw.githubusercontent.com/la5nta/pat/master/internal/cmsapi/gateway_status.json.gz \
      | gunzip | python3 -I tools/winlink/hf_from_pat.py > app/src/main/assets/seed/winlink-hf.json

Keeps the gateway-status JSON shape that HfGateways.kt reads. Comments are left out.
"""
import json, sys

out = []
for g in json.load(sys.stdin)["Gateways"]:
    chans = [{k: c.get(k, "") for k in ("Frequency", "SupportedModes", "OperatingHours", "ServiceCode")}
             for c in g.get("GatewayChannels") or []
             if c["SupportedModes"] in ("VARA", "VARA 500", "VARA 2750") and c["Frequency"] < 30_000_000 and c.get("ServiceCode") == "PUBLIC"]
    if chans:
        out.append({"Callsign": g["Callsign"], "Latitude": round(g["Latitude"], 3), "Longitude": round(g["Longitude"], 3),
                    "LastStatus": g["LastStatus"], "GatewayChannels": chans})
json.dump({"Gateways": out}, sys.stdout, separators=(",", ":"))
