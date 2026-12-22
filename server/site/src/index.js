// Страница «Світлячка» для скачивания: https://svitlyachok.svetlyachok.workers.dev
//   /              — страница (public/), отдаётся без запуска кода.
//   /download?s=x  — свежий основной APK из ветки apk (tools/publish_apk.sh), s — откуда пришёл человек.
//   /version.json  — версия и размер для подписи под кнопкой.
// Скачивания считаем в D1 (своя база svitlyachok-site: день, источник, количество); ни IP, ни cookie не храним.

const APK = "https://raw.githubusercontent.com/OrlanDooos/svetlyachok/apk/v1/app/";
const MAX_DAY = 3000;           // дальше не считаем: дневной лимит записей D1 общий на весь аккаунт, вместе с сервером приложения

export const source = s => /^[a-z0-9-]{1,20}$/.test(s || "") ? s : "site";
export const kyivDay = (t = Date.now()) => new Intl.DateTimeFormat("en-CA", { timeZone: "Europe/Kyiv" }).format(new Date(t));

async function release() {
  const r = await fetch(APK + "update.json", { cf: { cacheTtl: 120 } });
  if (!r.ok) throw new Error("update.json " + r.status);
  const m = (await r.json()).main;
  if (!/^[a-z0-9.-]+\.apk$/.test(m?.apk) || !/^[0-9a-z.-]+$/.test(m.name) || !(m.size > 0)) throw new Error("bad update.json");
  return m;
}

export async function count(env, src, day = kyivDay()) {
  const { n } = await env.DB.prepare("SELECT COALESCE(SUM(n), 0) AS n FROM downloads WHERE day=?1").bind(day).first();
  if (n >= MAX_DAY) return;
  await env.DB.prepare("INSERT INTO downloads (day, src, n) VALUES (?1, ?2, 1) ON CONFLICT (day, src) DO UPDATE SET n=n+1").bind(day, src).run();
}

async function download(req, env, ctx, url) {
  const m = await release();
  const key = new Request(`${url.origin}/apk/${m.sha256}`);
  let res = await caches.default.match(key);
  if (!res) {
    // Адрес с хешем: иначе сразу после релиза GitHub ещё 5 минут может отдавать прошлый файл.
    const r = await fetch(`${APK}${m.apk}?${m.sha256}`);
    if (!r.ok) throw new Error("apk " + r.status);
    const body = await r.arrayBuffer();
    if (body.byteLength !== m.size) throw new Error("apk size " + body.byteLength);
    res = new Response(body, { headers: { "content-type": "application/vnd.android.package-archive", "content-length": String(m.size), "cache-control": "public, max-age=86400" } });
    ctx.waitUntil(caches.default.put(key, res.clone()));
  }
  if (req.method === "GET" && !req.headers.has("range"))
    ctx.waitUntil(count(env, source(url.searchParams.get("s"))).catch(e => console.log("count", String(e))));
  const h = new Headers(res.headers);
  h.set("content-disposition", `attachment; filename="svitlyachok-${m.name}.apk"`);
  h.set("cache-control", "no-store");
  return new Response(req.method === "HEAD" ? null : res.body, { status: res.status, headers: h });
}

export default {
  async fetch(req, env, ctx) {
    const url = new URL(req.url);
    if (req.method !== "GET" && req.method !== "HEAD") return new Response("method", { status: 405 });
    try {
      if (url.pathname === "/download") return await download(req, env, ctx, url);
      if (url.pathname === "/version.json") {
        const { name, size } = await release();
        return Response.json({ name, size }, { headers: { "cache-control": "public, max-age=300" } });
      }
    } catch (e) {
      console.log("error", String(e));
      return new Response("Зараз не вдалося завантажити файл. Спробуйте ще раз за кілька хвилин.", { status: 502, headers: { "content-type": "text/plain; charset=utf-8", "cache-control": "no-store" } });
    }
    return new Response("Сторінку не знайдено", { status: 404, headers: { "content-type": "text/plain; charset=utf-8" } });
  },
};
