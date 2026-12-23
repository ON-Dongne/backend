"""OpenStreetMap 길을 20m 이하 조각으로 잘라 14단계 칸 파일로 만든다.

파일 모양과 실행 방법: artifact specs/008-road-footprints/contracts/road-data.md
길을 고르고 합치는 규칙: artifact specs/008-road-footprints/research.md 2장

python tools/roads/build_roads.py <입력> <출력 디렉터리> --bbox <서,남,동,북> --version 20261223-1
"""
import argparse
import collections
import gzip
import json
import math
import os
import re
import sys

ZOOM = 14
PIECE_M = 20.0
SIDEWALK_MERGE_M = 22.0
PARALLEL_MERGE_M = 12.0
PARALLEL_DEG = 25.0
M_PER_DEG = 6_371_000 * math.pi / 180
# 갈림길을 놓치지 않게 bbox보다 조금 넓게 읽는다
READ_MARGIN_DEG = 0.005

ALLEY = {"residential", "living_street", "unclassified", "pedestrian", "footway", "path", "steps", "cycleway"}
BIG = {"primary", "secondary", "tertiary", "primary_link", "secondary_link", "tertiary_link"}
CROSSING = {"crossing", "traffic_island"}
WALK_OK = {"yes", "designated"}
NO_ENTRY = {"no", "private"}

Way = collections.namedtuple("Way", "id tags nodes coords")
# rank가 낮은 길이 겹친 길을 대표한다: 큰길 가운데 선, 골목, 인도, 진입로
Kind = collections.namedtuple("Kind", "code rank sidewalk")


class Piece:
    __slots__ = ("id", "code", "rank", "sidewalk", "street", "a", "b", "path", "mid", "rep")

    def __init__(self, pid, kind, street, a, b, path):
        self.id, self.street, self.a, self.b, self.path = pid, street, a, b, path
        self.code, self.rank, self.sidewalk = kind
        self.mid = midpoint(path)
        self.rep = None


def classify(tags):
    """넣을 길이면 Kind, 뺄 길이면 None."""
    highway = tags.get("highway")
    foot = tags.get("foot")
    if tags.get("motorroad") == "yes" or tags.get("area") == "yes":
        return None
    if foot in NO_ENTRY or (tags.get("access") in NO_ENTRY and foot not in WALK_OK):
        return None
    if tags.get("tunnel", "no") != "no" or tags.get("layer", "0").startswith("-"):
        return None
    if tags.get("level") or tags.get("indoor", "no") != "no":
        return None
    if tags.get("service") in ("parking_aisle", "driveway"):
        return None
    if {tags.get(k) for k in ("footway", "cycleway", "path")} & CROSSING:
        return Kind("L", 9, False)
    if tags.get("footway") == "sidewalk":
        return Kind("O", 2, True)
    if highway in BIG:
        return Kind("O", 0, False)
    if highway in ("trunk", "trunk_link"):
        sidewalk = tags.get("sidewalk", "no")
        return Kind("O", 0, False) if foot in WALK_OK or sidewalk not in ("no", "none") else None
    if highway in ALLEY:
        return Kind("A", 1, False)
    if highway == "service":
        return Kind("O", 3, False)
    return None


def read_json(path):
    with open(path, encoding="utf-8") as f:
        for e in json.load(f)["elements"]:
            if e.get("type") != "way" or "highway" not in e.get("tags", {}):
                continue
            geometry = e["geometry"]
            if len(geometry) != len(e["nodes"]) or None in geometry:
                sys.exit("좌표가 빠진 길이 있다. 'out body geom'으로 받은 파일이어야 한다")
            yield Way(e["id"], e["tags"], e["nodes"], [(g["lat"], g["lon"]) for g in geometry])


def read_pbf(path, bbox):
    try:
        import osmium
    except ImportError:
        sys.exit(".osm.pbf를 읽으려면 pip install -r tools/roads/requirements.txt 가 필요하다")
    west, south, east, north = bbox
    m = READ_MARGIN_DEG
    reader = osmium.FileProcessor(path).with_locations().with_filter(osmium.filter.KeyFilter("highway"))
    for o in reader:
        if not o.is_way() or not all(n.location.valid() for n in o.nodes):
            continue
        coords = [(n.lat, n.lon) for n in o.nodes]
        if any(south - m <= la <= north + m and west - m <= ln <= east + m for la, ln in coords):
            yield Way(o.id, {t.k: t.v for t in o.tags}, [n.ref for n in o.nodes], coords)


def dist(p, q):
    k = math.cos(math.radians((p[0] + q[0]) / 2))
    return math.hypot((q[1] - p[1]) * k, q[0] - p[0]) * M_PER_DEG


def length(path):
    return sum(dist(p, q) for p, q in zip(path, path[1:]))


def midpoint(path):
    left = length(path) / 2
    for p, q in zip(path, path[1:]):
        d = dist(p, q)
        if d > 0 and left <= d:
            t = left / d
            return p[0] + (q[0] - p[0]) * t, p[1] + (q[1] - p[1]) * t
        left -= d
    return path[-1]


def split(path, count):
    """길이가 같은 count개로 나눈다."""
    step = length(path) / count
    out, current, walked, target = [], [path[0]], 0.0, step
    for p, q in zip(path, path[1:]):
        d = dist(p, q)
        while len(out) < count - 1 and d > 0 and walked + d >= target - 1e-6:
            t = min(1.0, (target - walked) / d)
            cut = (p[0] + (q[0] - p[0]) * t, p[1] + (q[1] - p[1]) * t)
            out.append(current + [cut])
            current = [cut]
            target += step
        walked += d
        current.append(q)
    out.append(current)
    return out


def cut_ways(ways):
    """갈림길에서 자르고 다시 20m 이하로 나눈다."""
    kept = [(w, k) for w, k in ((w, classify(w.tags)) for w in sorted(ways, key=lambda w: w.id)) if k]
    uses = collections.Counter(n for w, _ in kept for n in w.nodes)
    pieces = []
    for way, kind in kept:
        start = seq = 0
        last = len(way.nodes) - 1
        for i in range(1, last + 1):
            if i != last and uses[way.nodes[i]] < 2:
                continue
            section = way.coords[start:i + 1]
            parts = split(section, max(1, math.ceil(length(section) / PIECE_M - 1e-9)))
            node = f"n{way.nodes[start]}"
            for no, part in enumerate(parts):
                end = f"n{way.nodes[i]}" if no == len(parts) - 1 else f"{way.id}:{seq}"
                pieces.append(Piece(f"{way.id}-{seq}", kind, way.id, node, end, part))
                node = end
                seq += 1
            start = i
    return pieces


def bearing(path):
    p, q = path[0], path[-1]
    k = math.cos(math.radians(p[0]))
    return math.degrees(math.atan2(q[0] - p[0], (q[1] - p[1]) * k)) % 180


def beside(point, path):
    """점이 선의 옆에 있으면 그 거리, 앞이나 뒤에 있으면 None. 이어지는 길을 겹친 길로 보지 않게 한다."""
    k = math.cos(math.radians(point[0])) * M_PER_DEG
    flat = [((ln - point[1]) * k, (la - point[0]) * M_PER_DEG) for la, ln in path]
    best = None
    for (x1, y1), (x2, y2) in zip(flat, flat[1:]):
        dx, dy = x2 - x1, y2 - y1
        d2 = dx * dx + dy * dy
        if d2 == 0:
            continue
        t = -(x1 * dx + y1 * dy) / d2
        slack = 3.0 / math.sqrt(d2)
        if not -slack <= t <= 1 + slack:
            continue
        t = max(0.0, min(1.0, t))
        d = math.hypot(x1 + dx * t, y1 + dy * t)
        best = d if best is None else min(best, d)
    return best


def merge_parallel(pieces):
    """나란히 붙은 길은 하나만 남기고 나머지는 잇기 전용(LINK)으로 바꾼다."""
    cell = 0.0004  # 약 35~44m. 이웃 칸까지 보면 32m 안을 모두 찾는다
    grid = collections.defaultdict(list)
    for p in sorted((p for p in pieces if p.code != "L"), key=lambda p: p.rank):
        limit = SIDEWALK_MERGE_M if p.sidewalk else PARALLEL_MERGE_M
        row, col = math.floor(p.mid[0] / cell), math.floor(p.mid[1] / cell)
        angle, found = bearing(p.path), None
        for r in (row - 1, row, row + 1):
            for c in (col - 1, col, col + 1):
                for q in grid.get((r, c), ()):
                    if q.street == p.street or {p.a, p.b} & {q.a, q.b}:
                        continue
                    diff = abs(angle - bearing(q.path))
                    if min(diff, 180 - diff) >= PARALLEL_DEG:
                        continue
                    side = beside(p.mid, q.path)
                    if side is None or side >= limit:
                        continue
                    key = (dist(p.mid, q.mid), q.id)
                    if found is None or key < found[0]:
                        found = (key, q)
        if found:
            p.code, p.rep = "L", found[1].id
        else:
            grid[(row, col)].append(p)


def tile_of(lat, lng):
    n = 1 << ZOOM
    y = (1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2
    return int((lng + 180) / 360 * n), int(y * n)


def rounded(path):
    out = []
    for lat, lng in path:
        point = [round(lat, 5), round(lng, 5)]
        if not out or out[-1] != point:
            out.append(point)
    return out if len(out) > 1 else out * 2


def to_json(piece, inside):
    row = {"i": piece.id, "k": piece.code, "a": piece.a, "b": piece.b, "s": piece.street}
    if piece.rep in inside:
        row["r"] = piece.rep
    row["p"] = rounded(piece.path)
    return row


def write(out, pieces, bbox, version):
    west, south, east, north = bbox
    pieces = [p for p in pieces if south <= p.mid[0] <= north and west <= p.mid[1] <= east]
    inside = {p.id for p in pieces}
    x1, y1 = tile_of(north, west)
    x2, y2 = tile_of(south, east)
    # 길이 없는 칸도 빈 파일로 둬야 "자료 없음"과 구분된다
    tiles = {(x, y): [] for x in range(x1, x2 + 1) for y in range(y1, y2 + 1)}
    for p in pieces:
        tiles[tile_of(*p.mid)].append(to_json(p, inside))
    size = 0
    for (x, y), rows in tiles.items():
        folder = os.path.join(out, str(ZOOM), str(x))
        os.makedirs(folder, exist_ok=True)
        body = json.dumps({"pieces": rows}, ensure_ascii=False, separators=(",", ":")).encode()
        # mtime을 비워 같은 입력이면 같은 파일이 나온다
        data = gzip.compress(body, 9, mtime=0)
        with open(os.path.join(folder, f"{y}.json.gz"), "wb") as f:
            f.write(data)
        size += len(data)
    manifest = {
        "roadVersion": version, "source": "OpenStreetMap", "license": "ODbL-1.0",
        "attribution": "© OpenStreetMap contributors",
        "extractedAt": f"{version[:4]}-{version[4:6]}-{version[6:8]}",
        "zoom": ZOOM, "bbox": list(bbox), "tileCount": len(tiles),
    }
    with open(os.path.join(out, "manifest.json"), "w", encoding="utf-8", newline="\n") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
        f.write("\n")
    return pieces, len(tiles), size


def parse_bbox(text):
    try:
        west, south, east, north = (float(v) for v in text.split(","))
    except ValueError:
        raise argparse.ArgumentTypeError("서,남,동,북 네 숫자를 쉼표로 적는다")
    if not (-180 <= west < east <= 180 and -85 <= south < north <= 85):
        raise argparse.ArgumentTypeError("서 < 동, 남 < 북 이어야 한다")
    return west, south, east, north


def parse_version(text):
    if not re.fullmatch(r"\d{8}-\d{1,4}", text):
        raise argparse.ArgumentTypeError("{추출본 날짜}-{변환 규칙 번호} 모양이다. 예: 20261223-1")
    return text


def main():
    parser = argparse.ArgumentParser(description="OSM 길을 길 조각 파일로 바꾼다")
    parser.add_argument("source", help=".osm.pbf 또는 Overpass 결과 .json")
    parser.add_argument("out", help="비어 있거나 없는 디렉터리")
    parser.add_argument("--bbox", type=parse_bbox, required=True, help="서,남,동,북")
    parser.add_argument("--version", type=parse_version, required=True)
    args = parser.parse_args()
    if os.path.isdir(args.out) and os.listdir(args.out):
        sys.exit("출력 디렉터리가 비어 있지 않다. 새 디렉터리에 만든 뒤 바꿔 끼운다")

    if args.source.endswith(".json"):
        ways = read_json(args.source)
    elif args.source.endswith(".osm.pbf"):
        ways = read_pbf(args.source, args.bbox)
    else:
        sys.exit("입력은 .osm.pbf 또는 .json 이어야 한다")
    pieces = cut_ways(ways)
    if not pieces:
        sys.exit("넣을 길이 하나도 없다. 입력과 bbox를 확인한다")
    merge_parallel(pieces)
    os.makedirs(args.out, exist_ok=True)
    written, tiles, size = write(args.out, pieces, args.bbox, args.version)

    total = collections.defaultdict(lambda: [0, 0.0])
    for p in written:
        total[p.code][0] += 1
        total[p.code][1] += length(p.path)
    print(f"조각 {len(written)}개, 칸 {tiles}개, 크기 {size / 1024:.1f}KB")
    for code, name in (("A", "골목"), ("O", "큰길과 진입로"), ("L", "잇기 전용")):
        print(f"  {name}: {total[code][0]}개 {total[code][1] / 1000:.1f}km")


if __name__ == "__main__":
    main()
