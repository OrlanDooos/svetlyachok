"""Собирает бинарную карту города (дома + дороги) из тайлов Overpass.
usage: gen_city_bin.py tiles_dir out.bin meta.json
Формат (big-endian, DataInputStream):
  'SVC2' | int metaLen | meta(utf8 json)
  int nStr | (ushort len, utf8)*      — таблица строк (адреса и названия улиц)
  int nB  | per building: int strIdx(-1), byte flags (1 — критическая инфраструктура, 2 — номер оценён интерполяцией, 4 — адрес отметили жители, 8 — адрес из Visicom), ushort n, int x0, int y0 (дм), (short dx, short dy)*(n-1)
  int nL  | per line: byte kind, int strIdx, ushort n, int x0, int y0, (short dx, short dy)*(n-1)
"""
import json, sys, glob, math, struct, os
tiles, out, metaf = sys.argv[1:4]
meta = json.load(open(metaf))
B, L = {}, {}
for f in glob.glob(os.path.join(tiles, 'b_*.json')):
    for e in json.load(open(f)).get('elements', []):
        if e['type'] == 'way' and 'geometry' in e: B[e['id']] = e
for f in glob.glob(os.path.join(tiles, 'r_*.json')):
    try: els = json.load(open(f)).get('elements', [])
    except Exception: continue
    for e in els:
        if e['type'] == 'way' and 'geometry' in e: L[e['id']] = e
# Граница города: собираем внешние кольца из путей отношения.
bd = json.load(open(os.path.join(tiles, 'boundary.json')))['elements'][0]
def join_rings(segs):
    """Склеивает пути отношения в замкнутые кольца (по совпадающим концам)."""
    segs = [list(s) for s in segs]
    out = []
    while segs:
        ring = segs.pop(0)
        changed = True
        while changed and ring[0] != ring[-1]:
            changed = False
            for i, s in enumerate(segs):
                if s[0] == ring[-1]: ring += s[1:]
                elif s[-1] == ring[-1]: ring += s[::-1][1:]
                elif s[-1] == ring[0]: ring = s[:-1] + ring
                elif s[0] == ring[0]: ring = s[::-1][:-1] + ring
                else: continue
                segs.pop(i); changed = True; break
        out.append(ring)
    return out
rings = join_rings([(p['lon'], p['lat']) for p in m['geometry']] for m in bd['members'] if m['type'] == 'way' and m.get('role') == 'outer' and 'geometry' in m)
def inside(x, y):
    c = False
    for r in rings:
        j = len(r) - 1
        for i in range(len(r)):
            xi, yi = r[i]; xj, yj = r[j]
            if (yi > y) != (yj > y) and x < (xj - xi) * (y - yi) / (yj - yi) + xi: c = not c
            j = i
    return c
lat0 = sum(p[1] for r in rings for p in r) / sum(len(r) for r in rings)
lon0 = sum(p[0] for r in rings for p in r) / sum(len(r) for r in rings)
kx = 111320 * math.cos(math.radians(lat0)); ky = 110540
def dm(lon, lat): return int(round((lon - lon0) * kx * 10)), int(round((lat0 - lat) * ky * 10))
def simplify(pts, tol=8):  # Дуглас-Пекер, допуск в дм
    if len(pts) > 2 and pts[0] == pts[-1]:
        # Замкнутый контур: делим на две половины по самой дальней точке, чтобы не выродился.
        pts = pts[:-1]
        far = max(range(len(pts)), key=lambda i: (pts[i][0]-pts[0][0])**2 + (pts[i][1]-pts[0][1])**2)
        a = simplify(pts[:far+1], tol); b = simplify(pts[far:] + [pts[0]], tol)
        return a[:-1] + b[:-1]
    if len(pts) < 4: return pts
    def rec(a, b):
        (x1, y1), (x2, y2) = pts[a], pts[b]
        dx, dy = x2 - x1, y2 - y1; L2 = dx*dx + dy*dy or 1
        best, bi = -1, -1
        for i in range(a+1, b):
            x, y = pts[i]
            d = abs(dy*x - dx*y + x2*y1 - y2*x1) / math.sqrt(L2)
            if d > best: best, bi = d, i
        if best > tol: return rec(a, bi)[:-1] + rec(bi, b)
        return [pts[a], pts[b]]
    return rec(0, len(pts)-1)
strings, sidx = [], {}
def S(s):
    if s is None: return -1
    if s not in sidx: sidx[s] = len(strings); strings.append(s)
    return sidx[s]
crit = {'hospital','clinic','kindergarten','school','fire_station','government','military'}
def fix_addr(st):
    for a, b in (('проспект Соборний', 'Соборний проспект'),):
        st = st.replace(a, b)
    return st
# Адресные точки OSM (адрес стоит на точке внутри здания, а не на самом контуре).
pts_addr = []
af = os.path.join(tiles, 'addr_nodes.json')
if os.path.exists(af):
    for e in json.load(open(af)).get('elements', []):
        tg = e.get('tags', {})
        if 'addr:street' not in tg or 'addr:housenumber' not in tg: continue
        lat = e.get('lat', e.get('center', {}).get('lat')); lon = e.get('lon', e.get('center', {}).get('lon'))
        if lat is None: continue
        pts_addr.append((lon, lat, fix_addr(tg['addr:street']) + ', ' + tg['addr:housenumber']))
grid = {}
for x, y, s in pts_addr: grid.setdefault((int(x * 500), int(y * 500)), []).append((x, y, s))
def poly_has(g, x, y):
    c = False; j = len(g) - 1
    for i in range(len(g)):
        xi, yi = g[i]['lon'], g[i]['lat']; xj, yj = g[j]['lon'], g[j]['lat']
        if (yi > y) != (yj > y) and x < (xj - xi) * (y - yi) / (yj - yi) + xi: c = not c
        j = i
    return c
def addr_inside(g):
    """Адрес по точкам внутри здания: только если все точки внутри дают один и тот же адрес."""
    x0 = min(p['lon'] for p in g); x1 = max(p['lon'] for p in g); y0 = min(p['lat'] for p in g); y1 = max(p['lat'] for p in g)
    found = set()
    for gx in range(int(x0 * 500), int(x1 * 500) + 1):
        for gy in range(int(y0 * 500), int(y1 * 500) + 1):
            for x, y, s in grid.get((gx, gy), ()):
                if x0 <= x <= x1 and y0 <= y <= y1 and poly_has(g, x, y): found.add(s)
    return found.pop() if len(found) == 1 else None
# associatedStreet: дом-участник с номером, но без addr:street берёт улицу из названия отношения.
assoc_street = {}
asf = os.path.join(tiles, 'assoc.json')
if os.path.exists(asf):
    for r in json.load(open(asf)).get('elements', []):
        name = r.get('tags', {}).get('name')
        if not name: continue
        for m in r.get('members', []):
            if m['type'] == 'way' and m.get('role') in ('house', 'building'):
                # Дом в двух связках с разными улицами — неоднозначно, не берём.
                assoc_street[m['ref']] = name if assoc_street.get(m['ref'], name) == name else None
from_points = from_assoc = 0
blds = []
for e in B.values():
    g = e['geometry']; cx = sum(p['lon'] for p in g)/len(g); cy = sum(p['lat'] for p in g)/len(g)
    if not inside(cx, cy): continue
    t = e.get('tags', {})
    st, hn = t.get('addr:street'), t.get('addr:housenumber')
    if hn and not st and assoc_street.get(e['id']):
        st = assoc_street[e['id']]; from_assoc += 1
    pts = simplify([dm(p['lon'], p['lat']) for p in g])
    if len(pts) < 3: continue
    addr = fix_addr(st) + ', ' + hn if st and hn else None
    if addr is None and grid:
        addr = addr_inside(g)
        if addr: from_points += 1
    blds.append((S(addr), 1 if (t.get('building') in crit or t.get('amenity') in crit) else 0, pts, e))
# Адреса из Visicom (© Візіком; collector/maps/visicom_fill.py) — только для домов без адреса в OSM. Флаг 8.
visicom = 0
vf = os.path.join(tiles, 'visicom.json')
vc = {}
if os.path.exists(vf):
    vc = json.load(open(vf))
    for i, (si, fl, pts, e) in enumerate(blds):
        a = vc.get(str(e['id']))
        if si < 0 and a:
            blds[i] = (S(a), fl | 8, pts, e); visicom += 1
# Улицы, записанные в OSM/Visicom иначе, чем в списках облэнерго («Лахтинська» / «Лахтінська»): берём название
# из списков, если это подтверждают номера домов (collector/maps/street_match.py). Иначе дом не найдётся в списках.
renamed = 0
zf0 = os.path.join(tiles, 'zoe.json')
if os.path.exists(zf0):
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    from street_match import renames
    z0 = json.load(open(zf0))
    zs0 = {k: {h for hs in v['q'].values() for h in hs.split('|')} for k, v in z0.get('streets', {}).items()}
    R = renames([strings[si] for si, fl, pts, e in blds if si >= 0], zs0, z0.get('aliases', {}),
                {k: v.get('n', k) for k, v in z0.get('streets', {}).items()})
    for i, (si, fl, pts, e) in enumerate(blds):
        if si < 0: continue
        st, _, hn = strings[si].rpartition(',')
        k = R.get(st.strip())
        if k:
            blds[i] = (S(z0['streets'][k].get('n', k) + ',' + hn), fl, pts, e); renamed += 1
    print(len(R), 'streets renamed to oblenergo names,', renamed, 'buildings')
# Отметки жителей (подтверждённые 2+ установками): адрес дома, в котором стоит точка.
# Пустой адрес заполняем всегда, адрес из OSM меняем, только если отметок 3 и больше.
crowd = 0
pf = os.path.join(tiles, 'pins.json')
if os.path.exists(pf):
    try: houses = json.load(open(pf)).get('houses', [])
    except Exception: houses = []
    bgrid = {}
    for i, (si, fl, pts, e) in enumerate(blds):
        g = e['geometry']
        for gx in range(int(min(p['lon'] for p in g) * 500), int(max(p['lon'] for p in g) * 500) + 1):
            for gy in range(int(min(p['lat'] for p in g) * 500), int(max(p['lat'] for p in g) * 500) + 1):
                bgrid.setdefault((gx, gy), []).append(i)
    claimed = {}
    for h in houses:
        hit = [i for i in bgrid.get((int(h['lon'] * 500), int(h['lat'] * 500)), []) if poly_has(blds[i][3]['geometry'], h['lon'], h['lat'])]
        if len(hit) != 1: continue
        i = hit[0]
        if i in claimed and claimed[i][1] >= h['n']:
            if claimed[i][1] == h['n']: claimed[i] = (None, h['n'])  # два адреса поровну на один дом — неоднозначно
            continue
        claimed[i] = (h['address'], h['n'])
    for i, (a, n) in claimed.items():
        si, fl, pts, e = blds[i]
        if a is None or (si >= 0 and n < 3): continue
        blds[i] = (S(a), fl | 4, pts, e); crowd += 1

# Оценка номеров домов без адреса по соседям на той же улице (collector/maps/interpolate.py).
# Только если есть официальный список адресов: номер должен в нём быть. В файле — флаг 2.
interp = {}
zf = os.path.join(tiles, 'zoe.json')
if os.path.exists(zf):
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    from interpolate import interpolate
    z = json.load(open(zf))
    zoe = {}
    for k, v in z.get('streets', {}).items():
        zoe[k] = {h for hs in v['q'].values() for h in hs.split('|')}
    for k, v in z.get('aliases', {}).items():
        zoe.setdefault(k, set()).update(zoe.get(v, set()))
    def mpt(lon, lat): return ((lon - lon0) * kx, (lat0 - lat) * ky)
    cand = []
    for i, (si, fl, pts, e) in enumerate(blds):
        t = dict(e.get('tags', {}))
        if si >= 0 and 'addr:street' not in t:  # адрес из связки или точки внутри — тоже опора
            st_, hn_ = strings[si].rsplit(', ', 1); t['addr:street'] = st_; t['addr:housenumber'] = hn_
        g = [mpt(p['lon'], p['lat']) for p in e['geometry']]
        area = abs(sum(x1 * y2 - x2 * y1 for (x1, y1), (x2, y2) in zip(g, g[1:] + g[:1]))) / 2
        cand.append((i, (sum(x for x, _ in g) / len(g), sum(y for _, y in g) / len(g)), area, t if si >= 0 or 'addr:housenumber' in t else {k: v for k, v in t.items() if not k.startswith('addr:')}))
    roads = [(e['tags']['name'], [mpt(p['lon'], p['lat']) for p in e['geometry']]) for e in L.values()
             if e.get('tags', {}).get('highway') and e['tags'].get('name')]
    interp = interpolate(cand, roads, zoe)
    for i, (street, n) in interp.items():
        si, fl, pts, e = blds[i]
        blds[i] = (S(fix_addr(street) + ', ' + n), fl | 2, pts, e)
# Дома из официальных списков облэнерго, которых нет в OpenStreetMap: точка и рамка адреса из «обзора» Visicom
# (points.json, © Візіком, только на свой сервер). Рисуем их квадратом по рамке (флаг 16 — только для нас, в приложении
# такой дом выглядит как обычный). Берём только точное совпадение «улица + номер» со списком; адрес, который уже есть
# на карте у дома с адресом из OSM/Visicom/жителей, не дублируем. Номер, оценённый интерполяцией, уступает точке Visicom.
markers = to_bld = interp_dropped = 0
cover_cells = {}
ptf = os.path.join(tiles, 'points.json')
if os.path.exists(ptf) and os.path.exists(zf0):
    sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))
    from addresses import street_keys, norm_house, expand
    vp = json.load(open(ptf))
    cover_cells = set(vp)
    zst, zal = z0.get('streets', {}), z0.get('aliases', {})
    zexp = {k: {h for hs in v['q'].values() for t in hs.split('|') for h in expand(t)} for k, v in zst.items()}
    def zkey(street, R_):
        k = R_.get(street.strip())
        if k: return k
        return next((k for k in (zal.get(k, k) for k in street_keys(street)) if k in zexp), None)
    raw = {}
    for items in vp.values():
        for a, cx, cy, x0, y0, x1, y1 in items:
            raw.setdefault(a, (cx, cy, x0, y0, x1, y1))
    R2 = renames(list(raw) + [strings[si] for si, fl, pts, e in blds if si >= 0], zs0, zal, {k: v.get('n', k) for k, v in zst.items()})
    P = {}
    for a, g in raw.items():
        st, _, h = a.rpartition(',')
        k = zkey(st, R2)
        if not k or norm_house(h) not in zexp[k]: continue
        P.setdefault((k, norm_house(h)), (zst[k].get('n', k) + ', ' + h.strip(), g))
    def bkey(si):
        st, _, h = strings[si].rpartition(',')
        k = zkey(st, R2)
        return (k, norm_house(h)) if k else None
    have = {bkey(si) for si, fl, pts, e in blds if si >= 0 and not fl & 2}
    for i, (si, fl, pts, e) in enumerate(blds):
        if si >= 0 and fl & 2:
            k = bkey(si)
            if k in have:   # такой номер уже есть у дома с настоящим адресом — оценка ошиблась
                blds[i] = (-1, fl & ~2, pts, e); interp_dropped += 1; continue
            if k in P:
                cx, cy = P[k][1][:2]; g = e['geometry']; pad = 0.0003
                if not (min(p['lon'] for p in g) - pad <= cx <= max(p['lon'] for p in g) + pad and
                        min(p['lat'] for p in g) - pad <= cy <= max(p['lat'] for p in g) + pad):
                    blds[i] = (-1, fl & ~2, pts, e); interp_dropped += 1   # Visicom знает дом в другом месте
                else:
                    have.add(k)
    bg = {}
    for i, (si, fl, pts, e) in enumerate(blds):
        g = e['geometry']
        for gx in range(int(min(p['lon'] for p in g) * 500), int(max(p['lon'] for p in g) * 500) + 1):
            for gy in range(int(min(p['lat'] for p in g) * 500), int(max(p['lat'] for p in g) * 500) + 1):
                bg.setdefault((gx, gy), []).append(i)
    inside_b = {}
    for k, (name, g) in P.items():
        if k in have: continue
        hit = [i for i in bg.get((int(g[0] * 500), int(g[1] * 500)), []) if poly_has(blds[i][3]['geometry'], g[0], g[1])]
        inside_b[k] = hit
    per_b = {}
    for k, hit in inside_b.items():
        for i in hit: per_b[i] = per_b.get(i, 0) + 1
    for k, hit in inside_b.items():
        name, (cx, cy, x0, y0, x1, y1) = P[k]
        if hit:
            i = hit[0]
            si, fl, pts, e = blds[i]
            if len(hit) == 1 and si < 0 and per_b[i] == 1:   # точка ровно в одном доме без адреса, и она там одна
                blds[i] = (S(name), fl | 8, pts, e); to_bld += 1
            continue
        w, h = (x1 - x0) * kx, (y1 - y0) * ky
        if not (3 <= min(w, h) and max(w, h) <= 35):   # рамка участка, а не дома — квадрат 12 м вокруг точки
            dx, dy = 6 / kx, 6 / ky; x0, y0, x1, y1 = cx - dx, cy - dy, cx + dx, cy + dy
        blds.append((S(name), 8 | 16, [dm(x0, y1), dm(x1, y1), dm(x1, y0), dm(x0, y0)], None)); markers += 1
    print(len(P), 'oblenergo addresses in Visicom overview;', markers, 'drawn as squares,', to_bld, 'given to unaddressed buildings,',
          interp_dropped, 'interpolated numbers dropped')
# Клетки «обзора», которые сервер ещё не спрашивал (COVER_OUT): сначала с домами без адреса, потом прочие внутри города.
if os.environ.get('COVER_OUT'):
    CX, CY = 0.004, 0.003
    cnt = {}
    for si, fl, pts, e in blds:
        if e is None: continue
        g = e['geometry']; c = (math.floor(sum(p['lon'] for p in g) / len(g) / CX), math.floor(sum(p['lat'] for p in g) / len(g) / CY))
        cnt[c] = cnt.get(c, 0) + (10 if si < 0 else 1)
    xs = [x for r in rings for x, _ in r]; ys = [y for r in rings for _, y in r]
    for cx in range(math.floor(min(xs) / CX), math.floor(max(xs) / CX) + 1):
        for cy in range(math.floor(min(ys) / CY), math.floor(max(ys) / CY) + 1):
            if (cx, cy) not in cnt and inside((cx + 0.5) * CX, (cy + 0.5) * CY): cnt[(cx, cy)] = 0
    todo = sorted((c for c in cnt if f'{c[0]},{c[1]}' not in cover_cells), key=lambda c: (-cnt[c], c))
    json.dump([list(c) for c in todo], open(os.environ['COVER_OUT'], 'w'))
    print(len(todo), 'overview cells to ask,', len(cover_cells), 'done')
# Очередь для своей базы адресов (сервер спрашивает Visicom, server/pins/src/visicom.js), если задан QUEUE_OUT.
# prio 0 — без адреса и без оценки по соседям (их первыми), 1 — номер только оценён, 2 — гаражи, сараи и мелочь.
NONRES = {'garage', 'garages', 'shed', 'industrial', 'warehouse', 'commercial', 'retail', 'service', 'roof', 'hut',
          'kiosk', 'greenhouse', 'barn', 'transformer_tower', 'construction', 'ruins', 'carport', 'storage_tank'}
if os.environ.get('QUEUE_OUT'):
    queue = []
    for si, fl, pts, e in blds:
        if si >= 0 and not fl & 2: continue
        if str(e['id']) in vc: continue   # Visicom уже отвечал (в т. ч. «не знаю» — пустая строка): не спрашиваем снова
        g = e['geometry'][:-1] if e['geometry'][0] == e['geometry'][-1] else e['geometry']
        if len(g) < 3: continue
        m = [((p['lon'] - lon0) * kx, (p['lat'] - lat0) * ky) for p in g]
        area = abs(sum(x1 * y2 - x2 * y1 for (x1, y1), (x2, y2) in zip(m, m[1:] + m[:1]))) / 2
        small = area < 40 or e.get('tags', {}).get('building') in NONRES
        queue.append({'way': e['id'], 'prio': 2 if small else (1 if fl & 2 else 0),
                      'ring': [[round(p['lon'], 7), round(p['lat'], 7)] for p in g]})
    json.dump(queue, open(os.environ['QUEUE_OUT'], 'w'), separators=(',', ':'))
    print(len(queue), 'in address queue:', {k: sum(1 for q in queue if q['prio'] == k) for k in (0, 1, 2)})
blds = [(si, fl, pts) for si, fl, pts, e in blds]
lines = []
KIND = {'trunk':0,'primary':0,'secondary':1,'tertiary':2,'residential':3,'unclassified':3,'living_street':3,'pedestrian':4,'park':5,'water':6}
for e in L.values():
    t = e.get('tags', {})
    k = t.get('highway') or ('park' if t.get('leisure') == 'park' else 'water')
    if k not in KIND: continue
    g = e['geometry']
    if not any(inside(p['lon'], p['lat']) for p in g[::max(1, len(g)//4)]): continue
    pts = simplify([dm(p['lon'], p['lat']) for p in g], 15)
    if len(pts) >= 2: lines.append((KIND[k], S(t.get('name')), pts))
# Большая вода из мультиполигонов (water.json): Днепр, водохранилища, каналы. Внешние кольца обрезаем по bbox карты,
# острова (inner) вшиваем в контур своего внешнего кольца «мостиком» туда-обратно с обратным обходом:
# при заливке по правилу non-zero они остаются дырами, и старым версиям приложения ничего менять не нужно.
def clip(ring, x0, y0, x1, y1):
    """Сазерленд-Ходжман по прямоугольнику; ring — список (x, y) без повтора первой точки."""
    def cut(pts, inside_, cross):
        res = []
        for i, cur in enumerate(pts):
            prev = pts[i - 1]
            if inside_(cur):
                if not inside_(prev): res.append(cross(prev, cur))
                res.append(cur)
            elif inside_(prev): res.append(cross(prev, cur))
        return res
    def at_x(x): return lambda a, b: (x, a[1] + (b[1] - a[1]) * (x - a[0]) / (b[0] - a[0]))
    def at_y(y): return lambda a, b: (a[0] + (b[0] - a[0]) * (y - a[1]) / (b[1] - a[1]), y)
    for ins, cr in ((lambda p: p[0] >= x0, at_x(x0)), (lambda p: p[0] <= x1, at_x(x1)),
                    (lambda p: p[1] >= y0, at_y(y0)), (lambda p: p[1] <= y1, at_y(y1))):
        ring = cut(ring, ins, cr)
        if not ring: break
    return [(int(round(x)), int(round(y))) for x, y in ring]
def area2(r): return sum(x1 * y2 - x2 * y1 for (x1, y1), (x2, y2) in zip(r, r[1:] + r[:1]))
def in_ring(pt, r):
    x, y = pt; c = False; j = len(r) - 1
    for i in range(len(r)):
        (xi, yi), (xj, yj) = r[i], r[j]
        if (yi > y) != (yj > y) and x < (xj - xi) * (y - yi) / (yj - yi) + xi: c = not c
        j = i
    return c
wf = os.path.join(tiles, 'water.json')
water_polys = 0
if os.path.exists(wf):
    xs = [x for r in rings for x, _ in r]; ys = [y for r in rings for _, y in r]
    pad = 0.01
    bx0, by0 = dm(min(xs) - pad, max(ys) + pad); bx1, by1 = dm(max(xs) + pad, min(ys) - pad)
    for rel in json.load(open(wf)).get('elements', []):
        if rel.get('type') != 'relation': continue
        def ring_set(role):
            out = []
            for r in join_rings([(p['lon'], p['lat']) for p in m['geometry']] for m in rel['members']
                                if m['type'] == 'way' and m.get('role', 'outer') == role and m.get('geometry')):
                if len(r) < 4 or r[0] != r[-1]: continue  # незамкнутое кольцо (часть вне выгрузки) пропускаем
                r = clip([dm(lon, lat) for lon, lat in r[:-1]], bx0, by0, bx1, by1)
                if len(r) >= 3 and abs(area2(r)) > 2 * 400 * 100:  # меньше 400 м² не рисуем
                    out.append(r)
            return out
        outers = ring_set('outer')
        if not outers: continue
        inners = ring_set('inner')
        for o in outers:
            if area2(o) < 0: o.reverse()
            own = [r for r in inners if in_ring(r[0], o)]
            pts = simplify(o + [o[0]], 15) if len(o) > 3 else o
            for r in own:
                if area2(r) > 0: r.reverse()
                r = simplify(r + [r[0]], 15) if len(r) > 3 else r
                if len(r) < 3: continue
                # мостик от ближайшей вершины внешнего контура к острову и обратно
                k = min(range(len(pts)), key=lambda i: (pts[i][0] - r[0][0]) ** 2 + (pts[i][1] - r[0][1]) ** 2)
                pts = pts[:k + 1] + r + [r[0]] + pts[k:]
            if len(pts) >= 3:
                lines.append((KIND['water'], S(rel.get('tags', {}).get('name')), pts)); water_polys += 1
print(water_polys, 'water polygons from relations')
meta.update({'origin': [lat0, lon0], 'buildings': len(blds), 'lines': len(lines)})
with open(out, 'wb') as f:
    m = json.dumps(meta, ensure_ascii=False).encode()
    f.write(b'SVC2'); f.write(struct.pack('>i', len(m))); f.write(m)
    f.write(struct.pack('>i', len(strings)))
    for s in strings:
        b = s.encode(); f.write(struct.pack('>H', len(b))); f.write(b)
    def pts_out(pts):
        # Шаг между точками хранится в short (±3,2 км в дм): длинные отрезки делим, чтобы не обрезать.
        dense = [pts[0]]
        for (a, b), (c, d) in zip(pts, pts[1:]):
            n = int(max(abs(c - a), abs(d - b)) // 32000) + 1
            dense += [(a + (c - a) * i // n, b + (d - b) * i // n) for i in range(1, n)] + [(c, d)]
        pts = dense[:65535]
        f.write(struct.pack('>H', len(pts))); f.write(struct.pack('>ii', *pts[0]))
        for (a, b), (c, d) in zip(pts, pts[1:]):
            f.write(struct.pack('>hh', max(-32768, min(32767, c - a)), max(-32768, min(32767, d - b))))
    f.write(struct.pack('>i', len(blds)))
    for si, fl, pts in blds:
        f.write(struct.pack('>ib', si, fl)); pts_out(pts)
    f.write(struct.pack('>i', len(lines)))
    for k, si, pts in lines:
        f.write(struct.pack('>bi', k, si)); pts_out(pts)
print(from_points, 'addresses from points;', from_assoc, 'from associatedStreet;', len(interp), 'interpolated;', crowd, 'from residents;', visicom, 'from Visicom;', len(blds), 'buildings', sum(1 for b in blds if b[0] >= 0), 'with address', len(lines), 'lines', len(rings), 'rings', os.path.getsize(out), 'bytes')
