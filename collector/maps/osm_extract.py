"""Данные OSM для города из ежедневной выгрузки страны (Geofabrik) — без Overpass.

Публичные серверы Overpass бывают недоступны днями (12.2026 — трое суток), а файл страны отдаётся обычной загрузкой.
Вырезаем bbox утилитой osmium (apt: osmium-tool) и пишем те же файлы, что раньше качали из Overpass
(boundary, b_*, r_*, water, addr_nodes, assoc) — их читает gen_city_bin.py. © участники OpenStreetMap, ODbL.
"""
import json
import os
import subprocess
import urllib.request
import xml.etree.ElementTree as ET

URL = "https://download.geofabrik.de/europe/ukraine-latest.osm.pbf"
ROADS = {"primary", "secondary", "tertiary", "residential", "trunk", "unclassified", "pedestrian", "living_street"}


def download(path):
    """Файл страны (~1 ГБ). Сверяем размер: оборванную загрузку не берём."""
    req = urllib.request.Request(URL, headers={"User-Agent": "svetlyachok-maps (github.com/OrlanDooos/svetlyachok)"})
    with urllib.request.urlopen(req, timeout=120) as r, open(path, "wb") as f:
        size = int(r.headers.get("Content-Length") or 0)
        while chunk := r.read(1 << 20):
            f.write(chunk)
    got = os.path.getsize(path)
    if got < 100_000_000 or (size and got != size):
        raise RuntimeError(f"выгрузка Geofabrik неполная: {got} из {size} байт")


def cut(pbf, bbox, xml):
    """Вырезает bbox; границы и мультиполигоны (большая вода) — целиком, иначе кольца не замкнутся."""
    s, w, n, e = bbox
    subprocess.run(["osmium", "extract", "--overwrite", "-b", f"{w},{s},{e},{n}", "-s", "smart",
                    "-S", "types=multipolygon,boundary", "-o", xml, pbf], check=True)


def convert(xml, rel, bbox, tiles):
    """OSM XML → файлы в формате ответов Overpass (out geom)."""
    s, w, n, e = bbox
    nodes, ways, rels, addr = {}, {}, {}, []
    root = None
    for ev, el in ET.iterparse(xml, events=("start", "end")):
        if root is None:
            root = el
        if ev == "start" or el.tag not in ("node", "way", "relation"):
            continue
        oid, tags = int(el.get("id")), {t.get("k"): t.get("v") for t in el.findall("tag")}
        if el.tag == "node":
            p = {"lat": float(el.get("lat")), "lon": float(el.get("lon"))}
            nodes[oid] = p
            if "addr:housenumber" in tags and s <= p["lat"] <= n and w <= p["lon"] <= e:
                addr.append({"type": "node", "id": oid, **p, "tags": tags})
        elif el.tag == "way":
            ways[oid] = (tags, [int(x.get("ref")) for x in el.findall("nd")])
        else:
            rels[oid] = (tags, [{"type": m.get("type"), "ref": int(m.get("ref")), "role": m.get("role") or ""} for m in el.findall("member")])
        root.clear()

    def geom(wid):
        return [nodes[i] for i in ways[wid][1] if i in nodes] if wid in ways else []

    def in_box(g):
        return any(s <= p["lat"] <= n and w <= p["lon"] <= e for p in g)

    def with_geom(rid):
        tags, members = rels[rid]
        out = []
        for m in members:
            g = geom(m["ref"]) if m["type"] == "way" else []
            out.append({**m, "geometry": g} if g else m)
        return {"type": "relation", "id": rid, "tags": tags, "members": out}

    blds, lines, water, assoc = [], [], [], []
    for wid, (tags, _) in ways.items():
        building = "building" in tags
        line = tags.get("highway") in ROADS or tags.get("leisure") == "park" or tags.get("natural") == "water" or tags.get("waterway") == "riverbank"
        if not building and not line:
            continue
        g = geom(wid)
        if not in_box(g):
            continue
        item = {"type": "way", "id": wid, "tags": tags, "geometry": g}
        if building: blds.append(item)
        if line: lines.append(item)
    for rid, (tags, members) in rels.items():
        if tags.get("type") == "associatedStreet":
            assoc.append({"type": "relation", "id": rid, "tags": tags, "members": members})
        big = tags.get("natural") == "water" or tags.get("waterway") == "riverbank"
        numbered = "building" in tags and "addr:housenumber" in tags
        if not big and not numbered:
            continue
        item = with_geom(rid)
        pts = [p for m in item["members"] for p in m.get("geometry", ())]
        if not in_box(pts):
            continue
        if big: water.append(item)
        if numbered:
            la, lo = [p["lat"] for p in pts], [p["lon"] for p in pts]
            addr.append({"type": "relation", "id": rid, "tags": tags,
                         "center": {"lat": (min(la) + max(la)) / 2, "lon": (min(lo) + max(lo)) / 2}})
    if rel not in rels:
        raise RuntimeError(f"в выгрузке нет границы города {rel}")
    for name, items in (("boundary", [with_geom(rel)]), ("b_0", blds), ("r_0", lines), ("water", water),
                        ("addr_nodes", addr), ("assoc", assoc)):
        with open(os.path.join(tiles, f"{name}.json"), "w") as f:
            json.dump({"elements": items}, f, ensure_ascii=False)
        print(f"  {name}: {len(items)}", flush=True)


def fetch(rel, bbox, tiles):
    pbf, xml = "/tmp/ukraine.osm.pbf", os.path.join(tiles, "city.osm")
    if not os.path.exists(pbf):
        download(pbf + ".part")
        os.replace(pbf + ".part", pbf)
    cut(pbf, bbox, xml)
    convert(xml, rel, bbox, tiles)
