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
