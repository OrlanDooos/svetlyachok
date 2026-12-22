#!/bin/bash
# ВРЕМЕННО: проверка сборки карты из выгрузки страны (ничего не публикует).
set -x
sudo apt-get install -y -q osmium-tool >/dev/null
git fetch -q --depth 1 origin maps && mkdir -p old && git --work-tree=old checkout origin/maps -- . && git reset -q
cat old/v1/maps/index.json
time python3 collector/maps/build_maps.py /tmp/new
cat /tmp/new/*.json
python3 - <<'P'
import json,glob
for f in sorted(glob.glob('/tmp/tiles_*/*.json')):
    d=json.load(open(f)); print(f, len(d.get('elements',d)))
P
