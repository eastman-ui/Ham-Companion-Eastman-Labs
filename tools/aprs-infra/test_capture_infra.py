import os, sys, unittest
sys.path.insert(0, os.path.dirname(__file__))
from capture_infra import Collector, parse_position, path_roles


class T(unittest.TestCase):
    def test_uncompressed(self):
        lat, lon, sym, c = parse_position("!3344.47N/11817.54W#PHG5360 Palos Verdes digi")
        self.assertAlmostEqual(lat, 33.74117, 4); self.assertAlmostEqual(lon, -118.29233, 4)
        self.assertEqual(sym, "/#"); self.assertEqual(c, "PHG5360 Palos Verdes digi")

    def test_timestamped_and_ambiguous(self):
        lat, lon, sym, _ = parse_position("@092345z3344.  N/11817.  W&")
        self.assertAlmostEqual(lat, 33.73333, 4); self.assertEqual(sym, "/&")

    def test_compressed(self):
        lat, lon, sym, _ = parse_position("=/5L!!<*e7#  sT")  # APRS spec example 49.5 N, 72.75 W
        self.assertAlmostEqual(lat, 49.5, 3); self.assertAlmostEqual(lon, -72.75, 3); self.assertEqual(sym, "/#")

    def test_not_position(self):
        self.assertIsNone(parse_position(">status"))
        self.assertIsNone(parse_position("!garbage"))
        self.assertIsNone(parse_position("!0000.00N/00000.00E#"))

    def test_path_roles(self):
        d, ig = path_roles(["WIDE1-1", "N6PV-10*", "WIDE2-1", "qAR", "K6IGA"])
        self.assertEqual(d, ["N6PV-10"])
        self.assertEqual(ig, "K6IGA")
        d, ig = path_roles(["N6ABC-1", "W6XYZ-2*", "qAO", "KJ6-IG"])
        self.assertEqual(d, ["N6ABC-1", "W6XYZ-2"]); self.assertIsNone(ig)  # bad iGate call dropped
        self.assertEqual(path_roles(["WIDE1*", "WIDE2-1", "qAC", "T2X"]), ([], None))

    def test_only_infrastructure_in_region_kept(self):
        c = Collector()
        c.add("N6PV-10>APN391,qAR,K6IGA:!3344.47N/11817.54W#digi")       # digi by symbol
        c.add("K6IGA>APRX29,TCPIP*,qAC,T2X:!3350.00N/11820.00W-home igate") # iGate by role
        c.add("KJ6CAR-9>APDR16,N6PV-10*,qAR,K6IGA:!3345.00N/11818.00W>")  # mobile: not kept
        c.add("F1DIG>APRS,qAR,F1IG:!4850.00N/00220.00E#paris")           # outside 144.390 region
        kinds = {s["call"]: s["kind"] for s in c.stations()}
        self.assertEqual(kinds, {"N6PV-10": "digi", "K6IGA": "igate"})


if __name__ == "__main__":
    unittest.main()
