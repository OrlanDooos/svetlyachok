-- Одна отметка на установку приложения и адрес (повторная отметка заменяет прежнюю).
CREATE TABLE IF NOT EXISTS pins (
  install TEXT NOT NULL,
  region  TEXT NOT NULL,
  address TEXT NOT NULL,
  lon     REAL NOT NULL,
  lat     REAL NOT NULL,
  ip_hash TEXT NOT NULL,
  app     TEXT,
  created INTEGER NOT NULL,
  PRIMARY KEY (install, region, address)
);
CREATE INDEX IF NOT EXISTS pins_region ON pins(region, address);
CREATE INDEX IF NOT EXISTS pins_install_day ON pins(install, created);
CREATE INDEX IF NOT EXISTS pins_ip_day ON pins(ip_hash, created);

-- Свежие графики от сборщика (GitHub Actions): приложение читает их отсюда без задержки CDN.
CREATE TABLE IF NOT EXISTS files (
  path    TEXT PRIMARY KEY,
  body    TEXT NOT NULL,
  updated INTEGER NOT NULL
);

-- Личный Telegram-бот: владелец, webhook, состояние тревог.
CREATE TABLE IF NOT EXISTS kv (
  k TEXT PRIMARY KEY,
  v TEXT NOT NULL
);

-- Отзывы из приложения (копия того, что ушло в Telegram; sent=0 — бот ещё не был настроен).
CREATE TABLE IF NOT EXISTS feedback (
  id      INTEGER PRIMARY KEY AUTOINCREMENT,
  install TEXT NOT NULL,
  ip_hash TEXT NOT NULL,
  text    TEXT NOT NULL,
  contact TEXT,
  app     TEXT,
  region  TEXT,
  device  TEXT,
  created INTEGER NOT NULL,
  sent    INTEGER NOT NULL DEFAULT 0,
  -- с 1.12: тема, что видел пользователь (JSON), id сообщения в Telegram, ответы владельца (JSON [{t, at}]).
  kind    TEXT,
  ctx     TEXT,
  tg_msg  INTEGER,
  reply   TEXT,
  replied INTEGER,
  parent  INTEGER
);
-- Миграция существующей базы: migrations/2026-12-feedback-replies.sql
CREATE INDEX IF NOT EXISTS feedback_tg ON feedback(tg_msg);
CREATE INDEX IF NOT EXISTS feedback_install_day ON feedback(install, created);
CREATE INDEX IF NOT EXISTS feedback_ip_day ON feedback(ip_hash, created);

-- Своя база адресов домов: дом = id контура в OSM. source: visicom (© Візіком, хранить только для работы
-- приложения, третьим лицам не передавать), osm, pin… Пустой address — источник адреса не знает.
CREATE TABLE IF NOT EXISTS addresses (
  region  TEXT NOT NULL,
  way     INTEGER NOT NULL,
  address TEXT NOT NULL,
  source  TEXT NOT NULL,
  updated INTEGER NOT NULL,
  PRIMARY KEY (region, way)
);

-- Карты домов (бинарные файлы по частям, D1 не хранит строки больше ~1 МБ).
CREATE TABLE IF NOT EXISTS blobs (
  path TEXT NOT NULL,
  part INTEGER NOT NULL,
  data BLOB NOT NULL,
  PRIMARY KEY (path, part)
);

-- Дома без адреса, которые сервер ещё не спросил у Visicom: частями по 250 домов, items = [[way, ring, prio], ...]
-- в порядке prio (0 — жилые, 1 — прочие, 2 — мелкие постройки). Одна строка на часть: бесплатный D1 — 100 тыс. записей в сутки.
CREATE TABLE IF NOT EXISTS addr_qchunk (
  region TEXT NOT NULL,
  n      INTEGER NOT NULL,
  items  TEXT NOT NULL,
  PRIMARY KEY (region, n)
);

-- Адреса, найденные в Visicom: одна строка на область и день, items = {way id: адрес или ""}.
CREATE TABLE IF NOT EXISTS addr_found (
  region TEXT NOT NULL,
  day    TEXT NOT NULL,
  items  TEXT NOT NULL,
  PRIMARY KEY (region, day)
);

-- Анонимный подсчёт пользователей (stats.js): одна строка на установку. Дни — по Киеву, "YYYY-MM-DD".
-- day — последний день, когда приложение работало (в том числе фоном), fg_day — когда его открывали.
CREATE TABLE IF NOT EXISTS installs (
  install TEXT PRIMARY KEY,
  first   TEXT NOT NULL,
  day     TEXT NOT NULL,
  fg_day  TEXT,
  app     TEXT,
  build   TEXT,
  region  TEXT
) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS installs_first ON installs(first);

-- Итог дня: {d1, f1, new1, total}.
CREATE TABLE IF NOT EXISTS stats_day (
  day TEXT PRIMARY KEY,
  v   TEXT NOT NULL
) WITHOUT ROWID;

-- «Обзор» Visicom (visicom.js cover): клетки ≈300×330 м, которые ещё не спрошены, частями по 100 клеток [[cx, cy], …].
CREATE TABLE IF NOT EXISTS addr_cover (
  region TEXT NOT NULL,
  n      INTEGER NOT NULL,
  cells  TEXT NOT NULL,
  PRIMARY KEY (region, n)
);

-- Найденное обзором: одна строка на запуск cron, items = {"cx,cy": [[адрес, x, y, рамка x0, y0, x1, y1], …]}.
-- © Візіком: только для работы приложения, в git и третьим лицам не передаём.
CREATE TABLE IF NOT EXISTS addr_points (
  region TEXT NOT NULL,
  k      TEXT NOT NULL,
  items  TEXT NOT NULL,
  PRIMARY KEY (region, k)
);

-- «Світло за фактом» (src/home.js): телефон-датчик. key_hash — sha256 ключа датчика, code — код для близких,
-- power/since — есть ли свет и с какого времени, seen — последняя отметка, lost — уже сообщили, что датчик молчит,
-- log — последние изменения [[power, время]], chats — чаты Telegram, куда писать ["id"].
CREATE TABLE IF NOT EXISTS homes (
  id       TEXT PRIMARY KEY,
  key_hash TEXT NOT NULL,
  code     TEXT NOT NULL UNIQUE,
  name     TEXT NOT NULL,
  lang     TEXT NOT NULL,
  power    INTEGER NOT NULL,
  since    INTEGER NOT NULL,
  seen     INTEGER NOT NULL,
  lost     INTEGER NOT NULL DEFAULT 0,
  log      TEXT NOT NULL DEFAULT '[]',
  chats    TEXT NOT NULL DEFAULT '[]',
  ip_hash  TEXT NOT NULL,
  created  INTEGER NOT NULL
) WITHOUT ROWID;
