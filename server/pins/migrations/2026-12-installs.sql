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
