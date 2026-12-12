"""Every UK speed camera OpenStreetMap holds, and the map pieces (Waze's 0.01 degree squares) each class of road runs through.
Usage: osm.py filtered.pbf outdir"""
import sys, json, math, collections, osmium

ROWS = 18000
def tile(lat, lng):
    return ((int(lng * 1e6) + 180_000_000) // 10_000) * ROWS + (int(lat * 1e6) + 90_000_000) // 10_000

ROAD = {"motorway": "m", "motorway_link": "m", "trunk": "t", "trunk_link": "t", "primary": "p", "primary_link": "p",
        "secondary": "s", "secondary_link": "s", "tertiary": "y", "tertiary_link": "y", "unclassified": "u", "residential": "r"}

class H(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.cams = []; self.rels = []; self.tiles = collections.defaultdict(set); self.km = collections.Counter()
    def node(self, n):
        if n.tags.get("highway") == "speed_camera":
            self.cams.append({"id": n.id, "lat": n.location.lat, "lng": n.location.lon, "tags": dict((k, v) for k, v in n.tags)})
    def way(self, w):
        c = ROAD.get(w.tags.get("highway", ""))
        if not c: return
        pts = [(n.lat, n.lon) for n in w.nodes if n.location.valid()]
        ts = self.tiles[c]
        for (a, b), (c2, d) in zip(pts, pts[1:]):
            dist = math.hypot((c2 - a) * 111_000, (d - b) * 111_000 * math.cos(math.radians(a)))
            self.km[c] += dist / 1000
            n = max(1, int(dist / 150) + 1)
            for i in range(n + 1):
                la = a + (c2 - a) * i / n; lo = b + (d - b) * i / n
                for dy in (0.0005, -0.0005):
                    for dx in (0.0008, -0.0008):
                        ts.add(tile(la + dy, lo + dx))
    def relation(self, r):
        t = dict((k, v) for k, v in r.tags)
        if t.get("type") != "enforcement": return
        self.rels.append({"id": r.id, "tags": t, "members": [[m.type, m.ref, m.role] for m in r.members]})

class Want(osmium.SimpleHandler):
    def __init__(self): super().__init__(); self.ids = set()
    def relation(self, r):
        if r.tags.get("type") == "enforcement":
            for m in r.members:
                if m.type == "n": self.ids.add(m.ref)

class Nodes(osmium.SimpleHandler):
    def __init__(self, ids): super().__init__(); self.ids = ids; self.at = {}
    def node(self, n):
        if n.id in self.ids: self.at[n.id] = [n.location.lat, n.location.lon, dict((k, v) for k, v in n.tags)]

src, out = sys.argv[1], sys.argv[2]
w = Want(); w.apply_file(src)
nn = Nodes(w.ids); nn.apply_file(src)
h = H(); h.apply_file(src, locations=True)
for r in h.rels:
    r["nodes"] = {str(m[1]): nn.at.get(m[1]) for m in r["members"] if m[0] == "n"}
json.dump(h.cams, open(out + "/osm_cameras.json", "w"))
json.dump(h.rels, open(out + "/osm_enforcement.json", "w"))
print("OSM speed camera nodes:", len(h.cams), " enforcement relations:", len(h.rels),
      collections.Counter(r["tags"].get("enforcement") for r in h.rels).most_common())
acc = set()
for c in "mtpsyur":
    acc |= h.tiles[c]
    print("road class", c, "km", int(h.km[c]), "tiles", len(h.tiles[c]), "running total", len(acc))
    open(out + "/tiles_" + c + ".txt", "w").write("\n".join(map(str, sorted(h.tiles[c]))))
camt = set()
for c in h.cams:
    for dy in (0.0015, 0, -0.0015):
        for dx in (0.0023, 0, -0.0023): camt.add(tile(c["lat"] + dy, c["lng"] + dx))
for r in h.rels:
    for v in r["nodes"].values():
        if v: camt.add(tile(v[0], v[1]))
open(out + "/tiles_cams.txt", "w").write("\n".join(map(str, sorted(camt))))
print("tiles near OSM cameras:", len(camt))
