"""build_roads.py 규칙 시험. 실행: python tools/roads/test_build_roads.py"""
import gzip
import json
import os
import tempfile
import unittest

import build_roads as br

LAT, LNG = 37.5, 127.03
DLAT = 1 / br.M_PER_DEG
DLNG = DLAT / 0.79335  # cos(37.5도)


def way(wid, tags, *points):
    """points는 (노드 번호, 동쪽 m, 북쪽 m)."""
    return br.Way(wid, tags, [n for n, _, _ in points], [(LAT + y * DLAT, LNG + x * DLNG) for _, x, y in points])


def build(*ways):
    pieces = br.cut_ways(ways)
    br.merge_parallel(pieces)
    return pieces


class ClassifyTest(unittest.TestCase):
    def test_leaves_out_roads_nobody_can_walk(self):
        for tags in (
            {"highway": "motorway"}, {"highway": "motorway_link"}, {"highway": "trunk"},
            {"highway": "trunk", "sidewalk": "no"}, {"highway": "primary", "motorroad": "yes"},
            {"highway": "residential", "access": "private"}, {"highway": "footway", "access": "no"},
            {"highway": "residential", "foot": "no"}, {"highway": "path", "foot": "private", "access": "yes"},
            {"highway": "construction"}, {"highway": "proposed"},
            {"highway": "primary", "tunnel": "yes"}, {"highway": "footway", "layer": "-1"},
            {"highway": "steps", "level": "0;-1"}, {"highway": "footway", "indoor": "yes"},
            {"highway": "service", "service": "parking_aisle"}, {"highway": "service", "service": "driveway"},
        ):
            self.assertIsNone(br.classify(tags), tags)

    def test_kinds(self):
        for code, tags in (
            ("A", {"highway": "residential"}), ("A", {"highway": "steps"}), ("A", {"highway": "footway"}),
            ("A", {"highway": "path", "access": "private", "foot": "designated"}),
            ("O", {"highway": "tertiary_link"}), ("O", {"highway": "service"}),
            ("O", {"highway": "trunk", "sidewalk": "both"}), ("O", {"highway": "trunk", "foot": "yes"}),
            ("O", {"highway": "footway", "footway": "sidewalk"}),
            ("O", {"highway": "primary", "tunnel": "no", "layer": "1"}),
            ("L", {"highway": "footway", "footway": "crossing"}), ("L", {"highway": "cycleway", "cycleway": "crossing"}),
        ):
            self.assertEqual(code, br.classify(tags).code, tags)


class CutTest(unittest.TestCase):
    def test_cuts_at_junctions_and_every_20m(self):
        pieces = build(way(1, {"highway": "residential"}, (1, 0, 0), (2, 50, 0), (3, 100, 0)),
                       way(2, {"highway": "residential"}, (2, 50, 0), (4, 50, 30)))
        self.assertEqual(["1-0", "1-1", "1-2", "1-3", "1-4", "1-5", "2-0", "2-1"], [p.id for p in pieces])
        self.assertTrue(all(br.length(p.path) <= 20.01 for p in pieces))
        # 갈림길은 원래 노드 이름, 그 사이는 길마다 붙인 이름이라 겹치지 않는다
        self.assertEqual("n2", pieces[2].b)
        self.assertEqual("n2", pieces[6].a)
        for before, after in zip(pieces[:6], pieces[1:6]):
            self.assertEqual(before.b, after.a)

    def test_way_that_ends_in_excluded_road_is_not_a_junction(self):
        pieces = build(way(1, {"highway": "residential"}, (1, 0, 0), (2, 9, 0), (3, 18, 0)),
                       way(2, {"highway": "motorway"}, (2, 9, 0), (4, 9, 30)))
        self.assertEqual(["1-0"], [p.id for p in pieces])


class MergeTest(unittest.TestCase):
    def test_sidewalks_are_counted_as_the_road(self):
        pieces = build(way(1, {"highway": "primary"}, (1, 0, 0), (2, 99, 0)),
                       way(2, {"highway": "footway", "footway": "sidewalk"}, (3, 0, 15), (4, 99, 15)))
        self.assertTrue(all(p.code == "O" for p in pieces if p.street == 1))
        self.assertTrue(all(p.code == "L" and p.rep == p.id.replace("2-", "1-") for p in pieces if p.street == 2))
        self.assertEqual(10, len(pieces))

    def test_alleys_12m_apart_stay_separate_and_closer_ones_merge(self):
        lane = {"highway": "residential"}
        apart = build(way(1, lane, (1, 0, 0), (2, 60, 0)), way(2, lane, (3, 0, 12.5), (4, 60, 12.5)))
        self.assertEqual({"A"}, {p.code for p in apart})
        close = build(way(1, lane, (1, 0, 0), (2, 60, 0)), way(2, lane, (3, 0, 8), (4, 60, 8)))
        self.assertEqual({"L"}, {p.code for p in close if p.street == 2})

    def test_road_continuing_under_another_id_is_not_hidden(self):
        lane = {"highway": "residential"}
        pieces = build(way(1, lane, (1, 0, 0), (2, 60, 0)), way(2, lane, (2, 60, 0), (3, 120, 0)),
                       way(3, lane, (4, 122, 0), (5, 180, 0)))
        self.assertEqual({"A"}, {p.code for p in pieces})


class WriteTest(unittest.TestCase):
    def test_files(self):
        lane = {"highway": "residential"}
        pieces = build(way(1, lane, (1, 0, 0), (2, 300, 0)),
                       way(2, {"highway": "footway", "footway": "sidewalk"}, (3, 100, 10), (4, 300, 10)))
        with tempfile.TemporaryDirectory() as out:
            # 동쪽 120m까지만 담고, 서쪽으로는 길이 없는 옆 칸까지 넓힌다
            bbox = (LNG - 0.02, LAT - 0.001, LNG + 120 * DLNG, LAT + 0.001)
            written, tiles, _ = br.write(out, pieces, bbox, "20260101-1")
            with open(os.path.join(out, "manifest.json"), encoding="utf-8") as f:
                manifest = json.load(f)
            self.assertEqual(("20260101-1", "2026-01-01", 14, tiles),
                             tuple(manifest[k] for k in ("roadVersion", "extractedAt", "zoom", "tileCount")))
            rows, empty = [], 0
            for folder, _, names in os.walk(os.path.join(out, "14")):
                for name in names:
                    with gzip.open(os.path.join(folder, name)) as f:
                        tile = json.load(f)["pieces"]
                    rows += tile
                    empty += not tile
            self.assertGreaterEqual(empty, 1)
            self.assertEqual(sorted(p.id for p in written), sorted(r["i"] for r in rows))
            ids = {r["i"] for r in rows}
            self.assertEqual({f"1-{n}" for n in range(6)}, {i for i in ids if i.startswith("1-")})
            self.assertTrue(all(r["r"] in ids for r in rows if "r" in r))
            self.assertTrue(all(len(r["p"]) >= 2 for r in rows))


if __name__ == "__main__":
    unittest.main()
