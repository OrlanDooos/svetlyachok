#!/usr/bin/env bash
# Собирает графики каждую минуту в течение LOOP_SECONDS: сразу кладёт их на сервер Cloudflare
# (приложение видит их через ~20 с), а в ветку data публикует при изменении или раз в 10 минут.
# Расписание GitHub (cron) часто срабатывает с опозданием на часы, поэтому один запуск
# работает почти 6 часов, а в конце запускает себя снова.
set -u
end=$(( $(date +%s) + ${LOOP_SECONDS:-20400} ))
publish() {
  # Карты домов собирает отдельная еженедельная задача (maps.yml) в ветку maps — добавляем их в data.
  if git fetch -q --depth 1 origin maps 2>/dev/null; then
    rm -rf collector/out/v1/maps && mkdir -p collector/out/v1/maps
    git --work-tree=collector/out checkout origin/maps -- v1/maps 2>/dev/null && git reset -q
  fi
  # Самообновление приложения: APK и update.json публикует tools/publish_apk.sh в ветку apk.
  if git fetch -q --depth 1 origin apk 2>/dev/null; then
    rm -rf collector/out/v1/app && mkdir -p collector/out/v1/app
    git --work-tree=collector/out checkout origin/apk -- v1/app 2>/dev/null && git reset -q
  fi
  ( cd collector/out
    rm -rf .git && git init -q -b data
    git config user.name "svetlyachok-bot"
    git config user.email "svetlyachok-bot@users.noreply.github.com"
    touch .nojekyll
    git add -A && git commit -qm "data $(date -u +%FT%TZ)"
    for i in 1 2 3; do git push -qf "https://x-access-token:${GITHUB_TOKEN}@github.com/${GITHUB_REPOSITORY}" data && break; sleep 10; done )
}
while :; do
  started=$(date +%s)
  # Берём свежий код сборщика из main: исправления начинают работать сразу, не дожидаясь нового запуска.
  git fetch -q --depth 1 origin main 2>/dev/null && git checkout -q FETCH_HEAD -- collector/collect.py collector/addresses.py collector/faults.py collector/upload.py collector/watchdog.py collector/addr_baseline 2>/dev/null && git reset -q
  before=$(cat collector/out/v1/*.json 2>/dev/null | grep -o '"hash":"[0-9a-f]*"' | sort | md5sum)
  python3 collector/collect.py || echo "сборщик завершился с ошибкой"
  python3 collector/upload.py collector/out || echo "не удалось загрузить на сервер"
  after=$(cat collector/out/v1/*.json 2>/dev/null | grep -o '"hash":"[0-9a-f]*"' | sort | md5sum)
  if [ "$before" != "$after" ] || [ $(( started - ${last_pub:-0} )) -ge 600 ]; then
    publish && last_pub=$started || echo "не удалось опубликовать"
  fi
  python3 collector/watchdog.py collector/out || echo "сторож завершился с ошибкой"
  next=$(( started + ${INTERVAL:-60} ))
  [ "$next" -ge "$end" ] && break
  sleep $(( next - $(date +%s) > 0 ? next - $(date +%s) : 0 ))
done
