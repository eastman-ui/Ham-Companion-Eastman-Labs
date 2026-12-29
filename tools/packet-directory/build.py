#!/usr/bin/env python3
"""Builds app/src/main/assets/seed/packet-directory.kml from WW2BSA's Nationwide AX.25 Packet Directory map.

Usage: build.py in.kml out.kml   (in.kml from https://www.google.com/maps/d/kml?mid=1Fh1Ei9of2rGgB7OuBHjRAfW5LiNibYWR&forcekml=1)
Drops the Winlink folder, styles, emails and phone numbers. PacketDirectory.kt reads the rest.
"""
import re, sys

s = open(sys.argv[1], encoding="utf-8", errors="replace").read()
s = re.sub(r"<(Style|StyleMap)\b.*?</\1>", "", s, flags=re.S)
s = re.sub(r"<Folder>\s*<name>[^<]*Winlink[^<]*</name>.*?</Folder>", "", s, flags=re.S | re.I)
s = re.sub(r"<styleUrl>.*?</styleUrl>|<ExtendedData>.*?</ExtendedData>", "", s, flags=re.S)
s = re.sub(r"[\w.+-]+@[\w-]+\.[\w.]+", "", s)
s = re.sub(r"\(?\b\d{3}\)?[ .-]\d{3}[.-]\d{4}\b", "", s)
open(sys.argv[2], "w", encoding="utf-8").write(s)
print(len(re.findall("<Placemark>", s)), "placemarks,", len(s), "bytes")
