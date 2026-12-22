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
