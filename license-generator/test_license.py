"""Tests: shared test vectors verify in Python; Python-made tokens verify with the shared public key."""
import json
import os
import unittest

import license_core as lc

VECTORS = os.path.join(lc.HERE, "..", "shared", "license", "test-vectors.json")


class LicenseTests(unittest.TestCase):
    def setUp(self):
        self.pub = lc.load_public_key()
        self.key = lc.load_private_key()

    def test_shared_vectors(self):
        tv = json.load(open(VECTORS, encoding="utf-8"))
        for c in tv["cases"]:
            state, _ = lc.verify_token(self.pub, c["token"], c.get("machineId", tv["machineId"]), tv["today"])
            self.assertEqual(state, c["expect"], c["name"])

    def test_roundtrip_and_tamper(self):
        token, p = lc.make_token(self.key, "bc4f7d2991a6e3f2", "Standard", "ACME", "2030-01-31", issued="2026-12-16")
        self.assertEqual(p["mid"], "BC4F-7D29-91A6-E3F2")
        self.assertEqual(lc.verify_token(self.pub, token, "BC4F-7D29-91A6-E3F2", "2026-12-16")[0], "valid")
        self.assertEqual(lc.verify_token(self.pub, token, "BC4F-7D29-91A6-E3F2", "2030-02-01")[0], "expired")
        self.assertEqual(lc.verify_token(self.pub, token[:-3] + "AAA", "BC4F-7D29-91A6-E3F2")[0], "bad-signature")

    def test_input_checks(self):
        with self.assertRaises(ValueError):
            lc.make_token(self.key, "123", "Standard", "x", "lifetime")
        with self.assertRaises(ValueError):
            lc.make_token(self.key, "BC4F-7D29-91A6-E3F2", "Gold", "x", "lifetime")
        with self.assertRaises(ValueError):
            lc.make_token(self.key, "BC4F-7D29-91A6-E3F2", "Standard", "x", "2029-13-40")

    def test_qr_decodes(self):
        try:
            from pyzbar.pyzbar import decode  # optional
        except Exception:
            self.skipTest("pyzbar not installed")
        import smartcut_license_generator as g
        token, _ = lc.make_token(self.key, "BC4F-7D29-91A6-E3F2", "Standard", "ACME", "lifetime")
        self.assertEqual(decode(g.make_qr_image(token))[0].data.decode(), token)


if __name__ == "__main__":
    unittest.main()
