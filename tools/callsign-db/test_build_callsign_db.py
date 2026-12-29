import os
import sqlite3
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, os.path.dirname(__file__))
import build_callsign_db as b  # noqa: E402

AMAT = {
    "HD.dat": "HD|1|||N0CALL|A|HA|12/16/2026|12/16/2036||||\n"
              "HD|2|||W1OLD|C|HA|01/01/2000|01/01/2010||||\n"
              "HD|3|||N8LPQ|A|HA|03/04/2020|03/04/2030||||\n",
    "EN.dat": "EN|1|||N0CALL|L|L1|Doe, Pat|Pat||Doe|||||1 Main St|San Pedro|CA|90731|||\n"
              "EN|2|||W1OLD|L|L2|Old, Al|Al||Old|||||2 Main St|Boston|MA|02101|||\n"
              "EN|3|||N8LPQ|L|L3|Club, Radio|||||||||Toledo|OH|43601|||\n",
    "AM.dat": "AM|1|||N0CALL|G|D|6||||\nAM|2|||W1OLD|E|D|6||||\nAM|3|||N8LPQ|E|D|6||||\n",
}
GMRS = {
    "HD.dat": "HD|9|0012||WSPQ698|A|ZA|11/24/2026|11/24/2036||||\n",
    "EN.dat": "EN|9|||WSPQ698|L|L1|Doe, Pat|Pat||Doe|||||1 Main St|San Pedro|CA|90731|||\n",
}


def make_zip(path, files):
    with zipfile.ZipFile(path, "w") as z:
        for name, text in files.items():
            info = zipfile.ZipInfo(name, date_time=(2026, 12, 20, 0, 0, 0))
            z.writestr(info, text)


class BuildTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp()
        self.amat = os.path.join(self.dir, "l_amat.zip")
        self.gmrs = os.path.join(self.dir, "l_gmrs.zip")
        make_zip(self.amat, AMAT)
        make_zip(self.gmrs, GMRS)
        self.out = os.path.join(self.dir, "callsigns.sqlite")
        b.build(self.amat, self.gmrs, self.out)
        self.db = sqlite3.connect(self.out)

    def row(self, call):
        return self.db.execute(
            "SELECT service, name, license_class, city, state, zip, grant_date, expiry_date FROM callsign WHERE call=?",
            (call,)).fetchone()

    def test_active_ham(self):
        self.assertEqual(self.row("N0CALL"),
                         ("HAM", "Pat Doe", "G", "San Pedro", "CA", "90731", "2026-12-16", "2036-12-16"))

    def test_inactive_excluded(self):
        self.assertIsNone(self.row("W1OLD"))

    def test_gmrs(self):
        self.assertEqual(self.row("WSPQ698")[0], "GMRS")
        self.assertIsNone(self.row("WSPQ698")[2])

    def test_entity_name_when_no_first_last(self):
        self.assertEqual(self.row("N8LPQ")[1], "Club, Radio")

    def test_no_street_address_stored(self):
        cols = [r[1] for r in self.db.execute("PRAGMA table_info(callsign)")]
        self.assertNotIn("street", cols)
        dump = "\n".join(self.db.iterdump())
        self.assertNotIn("Main St", dump)

    def test_as_of(self):
        self.assertEqual(self.db.execute("SELECT value FROM meta WHERE key='as_of'").fetchone()[0], "2026-12-20")

    def test_amateur_only(self):
        out = os.path.join(self.dir, "a.sqlite")
        b.build(self.amat, None, out)
        n = sqlite3.connect(out).execute("SELECT count(*) FROM callsign").fetchone()[0]
        self.assertEqual(n, 2)


if __name__ == "__main__":
    unittest.main()
