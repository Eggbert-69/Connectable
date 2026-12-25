// Keeps you signed in. Many sites use a sign-in cookie that's only meant to last until the browser closes.
// Phones close apps in the background all the time, and the engine forgets those cookies when that happens,
// so this gives them an end date instead. Signing out still works: a cookie the site removes stays removed.
// Privacy mode's cookies are never seen here. Nothing leaves the phone.
(() => {
  const DAYS = 90;
  const REST = 1500;
  const waiting = new Map();

  const keyOf = c => [c.storeId, c.domain, c.path, c.name, JSON.stringify(c.partitionKey || null), c.firstPartyDomain || ""].join("\n");

  // The cookie as it is right now, or undefined if the site has removed it since
  async function fresh(c) {
    const q = { name: c.name, domain: c.domain.replace(/^\./, ""), storeId: c.storeId, firstPartyDomain: c.firstPartyDomain || null };
    q.partitionKey = c.partitionKey || {};
    const all = await browser.cookies.getAll(q);
    return all.find(x => keyOf(x) === keyOf(c));
  }

  async function keep(c) {
    const now = await fresh(c);
    if (!now || !now.session) return;
    const d = {
      url: (now.secure ? "https://" : "http://") + now.domain.replace(/^\./, "") + now.path,
      name: now.name, value: now.value, path: now.path, secure: now.secure, httpOnly: now.httpOnly, storeId: now.storeId,
      expirationDate: Math.floor(Date.now() / 1000) + DAYS * 86400,
    };
    if (!now.hostOnly) d.domain = now.domain;
    if (now.sameSite) d.sameSite = now.sameSite;
    if (now.partitionKey) d.partitionKey = now.partitionKey;
    if (now.firstPartyDomain) d.firstPartyDomain = now.firstPartyDomain;
    await browser.cookies.set(d);
  }

  // Waits for a site to finish changing a cookie, so an older value never lands on top of a newer one
  function soon(c) {
    if (!c.session || c.storeId === "firefox-private") return;
    const k = keyOf(c);
    clearTimeout(waiting.get(k));
    waiting.set(k, setTimeout(() => { waiting.delete(k); keep(c).catch(() => {}); }, REST));
  }

  browser.cookies.onChanged.addListener(({ removed, cookie }) => {
    if (removed) { const k = keyOf(cookie); clearTimeout(waiting.get(k)); waiting.delete(k); } else soon(cookie);
  });
  browser.cookies.getAll({ partitionKey: {}, firstPartyDomain: null }).then(all => all.forEach(soon)).catch(() => {});
})();
