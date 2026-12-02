#!/usr/bin/env bash
# Публикует APK для самообновления приложения (кнопка «Оновити»).
#   tools/publish_apk.sh svetlyachok-1.15.apk [svetlyachok-1.15-own.apk ...]
# Сборка с «-own» в имени идёт в раздел "own" (ua.svetlo.monitor.own), остальные — в "main".
# APK и v1/app/update.json кладутся в ветку apk (один коммит без истории, чтобы репозиторий не рос);
# сборщик (collector/loop.sh) копирует их в ветку data → GitHub Pages. Приложение читает update.json
# с Pages, а пока копия не доехала — с raw.githubusercontent ветки apk.
# Необязательно: SVETLO_APK_NOTE — что нового (показывается в карточке и уведомлении),
#                SVETLO_APK_MIN — версии (versionCode) ниже этой приложение назовёт устаревшими.
set -euo pipefail
[ $# -ge 1 ] || { echo "usage: $0 file.apk [...]" >&2; exit 1; }
repo="$(cd "$(dirname "$0")/.." && pwd)"
url="$(git -C "$repo" remote get-url origin)"
aapt2="$(ls -d "${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/home/user/android-sdk}}"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -1)"
[ -x "$aapt2" ] || { echo "нет aapt2 (Android SDK build-tools)" >&2; exit 1; }
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
mkdir -p "$work/v1/app"
# Берём текущую ветку apk, чтобы не потерять раздел другой сборки. Если ветка есть, а скачать не вышло — стоп.
git -C "$work" init -q -b apk
if git ls-remote --exit-code "$url" refs/heads/apk >/dev/null; then
  ok=; for i in 1 2 3; do git -C "$work" fetch -q --depth 1 "$url" apk && ok=1 && break; sleep $((i * 3)); done
  [ -n "$ok" ] || { echo "не удалось скачать ветку apk" >&2; exit 1; }
  git -C "$work" checkout -q FETCH_HEAD -- .
fi
for apk in "$@"; do
  badge="$("$aapt2" dump badging "$apk" | awk 'NR==1')"
  pkg="$(sed -n "s/.*package: name='\([^']*\)'.*/\1/p" <<<"$badge")"
  code="$(sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p" <<<"$badge")"
  name="$(sed -n "s/.*versionName='\([^']*\)'.*/\1/p" <<<"$badge")"
  case "$pkg" in ua.svetlo.monitor.own) ch=own;; ua.svetlo.monitor) ch=main;; *) echo "чужой пакет $pkg" >&2; exit 1;; esac
  cp "$apk" "$work/v1/app/svetlyachok-$ch.apk"
  CH="$ch" CODE="$code" NAME="$name" SHA="$(sha256sum "$apk" | cut -d' ' -f1)" SIZE="$(stat -c %s "$apk")" \
  python3 - "$work/v1/app/update.json" <<'PY'
import json, os, sys
p = sys.argv[1]
try: d = json.load(open(p))
except Exception: d = {}
e = d.get(os.environ["CH"], {})
e.update(code=int(os.environ["CODE"]), name=os.environ["NAME"], apk=f"svetlyachok-{os.environ['CH']}.apk",
         sha256=os.environ["SHA"], size=int(os.environ["SIZE"]))
note = os.environ.get("SVETLO_APK_NOTE")
if note is not None: e["notes"] = note
if os.environ.get("SVETLO_APK_MIN"): e["min"] = int(os.environ["SVETLO_APK_MIN"])
d[os.environ["CH"]] = e
json.dump(d, open(p, "w"), ensure_ascii=False, indent=1)
PY
  echo "$ch: $name ($code)"
done
cd "$work"
rm -rf .git && git init -q -b apk
git add -A && git -c user.name=svetlyachok-bot -c user.email=svetlyachok-bot@users.noreply.github.com commit -q -m "apk $(date -u +%FT%TZ)"
for i in 1 2 3 4; do git push -qf "$url" apk && break; sleep $((i * 5)); done
cat v1/app/update.json
