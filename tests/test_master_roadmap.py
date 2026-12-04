import json
import unittest
from pathlib import Path
from scripts.check_master_roadmap import validate

class MasterRoadmapTest(unittest.TestCase):
    def setUp(self):
        self.data = json.loads((Path(__file__).resolve().parents[1] / "docs/master-roadmap.json").read_text())

    def test_valid(self):
        self.assertEqual(validate(self.data), len(self.data["tickets"]))

    def test_unknown_dependency(self):
        self.data["tickets"][0]["dependencies"] = ["M0-T99"]
        with self.assertRaises(ValueError):
            validate(self.data)

    def test_self_cycle(self):
        self.data["tickets"][0]["dependencies"] = [self.data["tickets"][0]["id"]]
        with self.assertRaises(ValueError):
            validate(self.data)

    def test_no_evidence(self):
        self.data["tickets"][0].update(status="verified-done", evidence=[])
        with self.assertRaises(ValueError):
            validate(self.data)

    def test_invalid_leaf_parent(self):
        leaf = next(t for t in self.data["tickets"] if "-S" in t["id"])
        leaf["parent"] = "M0-T01"
        with self.assertRaises(ValueError):
            validate(self.data)

    def test_missing_order_entry(self):
        self.data["topologicalOrder"].pop()
        with self.assertRaises(ValueError):
            validate(self.data)
