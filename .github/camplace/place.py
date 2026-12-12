"""How far each camera stands from the nearest road line (Kite only warns for one within 35 m of the route).
Usage: place.py roads.pbf points.csv out.csv   (points: id,lat,lng)"""
import sys, csv, math, collections, osmium

ROWS = 18000
def tile(lat, lng): return ((int(lng * 1e6) + 180_000_000) // 10_000) * ROWS + (int(lat * 1e6) + 90_000_000) // 10_000

pts = [(r[0], float(r[1]), float(r[2])) for r in csv.reader(open(sys.argv[2])) if len(r) >= 3]
bucket = collections.defaultdict(list)
for i, (_, la, lo) in enumerate(pts):
    seen = set()
    for dy in (-0.004, 0, 0.004):
        for dx in (-0.006, 0, 0.006):
            t = tile(la + dy, lo + dx)
            if t not in seen: seen.add(t); bucket[t].append(i)
best = [(1e9, "", "", "")] * len(pts)      # any road
main = [(1e9, "", "", "")] * len(pts)      # roads bigger than residential
BIG = {"motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link", "secondary", "secondary_link", "tertiary", "tertiary_link"}

def seg_dist(la, lo, a, b, c, d):
    k = math.cos(math.radians(la)) * 111_320
    px, py = (lo - b) * k, (la - a) * 110_574; sx, sy = (d - b) * k, (c - a) * 110_574
    L = sx * sx + sy * sy
    t = 0 if L == 0 else max(0, min(1, (px * sx + py * sy) / L))
    return math.hypot(px - t * sx, py - t * sy)

class H(osmium.SimpleHandler):
    def way(self, w):
        hw = w.tags.get("highway")
        if not hw: return
        nodes = [(n.lat, n.lon) for n in w.nodes if n.location.valid()]
        label = None
        for (a, b), (c, d) in zip(nodes, nodes[1:]):
            n = max(1, int(math.hypot((c - a) * 111_000, (d - b) * 70_000) / 400) + 1)
            cand = set()
            for i in range(n + 1):
                for j in bucket.get(tile(a + (c - a) * i / n, b + (d - b) * i / n), ()): cand.add(j)
            for j in cand:
                dd = seg_dist(pts[j][1], pts[j][2], a, b, c, d)
                if dd > 400: continue
                if label is None: label = (hw, w.tags.get("ref") or w.tags.get("name") or "", w.tags.get("maxspeed") or "")
                if dd < best[j][0]: best[j] = (dd,) + label
                if hw in BIG and dd < main[j][0]: main[j] = (dd,) + label

H().apply_file(sys.argv[1], locations=True)
with open(sys.argv[3], "w", newline="") as f:
    o = csv.writer(f)
    for (pid, la, lo), b, m in zip(pts, best, main):
        o.writerow([pid, "%.1f" % b[0] if b[0] < 1e8 else "", b[1], b[2], b[3], "%.1f" % m[0] if m[0] < 1e8 else "", m[1], m[2], m[3]])
import statistics
ds = [b[0] for b in best if b[0] < 1e8]
print("points", len(pts), "with a road within 400 m", len(ds), "median m", statistics.median(ds) if ds else None, "over 35 m", sum(1 for d in ds if d > 35))
