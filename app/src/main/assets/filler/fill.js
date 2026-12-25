// Connectable autofill: spots name / email / phone / address boxes, tells the app when one is focused,
// and fills the surrounding form with "My info" when the app says so. Nothing leaves the phone.
(() => {
  const SKIP_TYPES = new Set(["hidden", "password", "checkbox", "radio", "submit", "button", "file", "image",
    "reset", "range", "color", "date", "datetime-local", "month", "week", "time", "search", "url"]);

  const AC = {
    "name": "full", "given-name": "first", "family-name": "last", "email": "email",
    "tel": "phone", "tel-national": "phone", "street-address": "street", "address-line1": "street",
    "address-line2": "apt", "address-level2": "city", "address-level1": "state", "postal-code": "zip",
    "country": "country", "country-name": "country", "organization": "org",
  };

  // Checked in order; first match wins.
  const RULES = [
    ["zip", /zip|postal|post.?code|postcode/],
    ["email", /e.?mail/],
    ["phone", /phone|mobile|cell|\btel\b|telephone/],
    ["first", /first.?name|fname|given|forename|\bfirst\b/],
    ["last", /last.?name|lname|surname|family|\blast\b/],
    ["apt", /address.?(line)?.?2|addr.?2|\bapt\b|apartment|suite|\bunit\b/],
    ["city", /city|town|locality/],
    ["state", /\bstate\b|province|region/],
    ["country", /country/],
    ["org", /company|organi[sz]ation|business.?name|employer/],
    ["street", /address.?(line)?.?1|addr.?1|street|address/],
    ["full", /full.?name|your.?name|^name$|\bname\b/],
  ];
  const NOT = /captcha|search|coupon|promo|card|cvv|cvc|expir|password|user.?name|login|otp|(verification|security|access|gift|discount) ?code|nick|pet|child|middle/;

  const STATES = { AL:"Alabama",AK:"Alaska",AZ:"Arizona",AR:"Arkansas",CA:"California",CO:"Colorado",CT:"Connecticut",
    DE:"Delaware",DC:"District of Columbia",FL:"Florida",GA:"Georgia",HI:"Hawaii",ID:"Idaho",IL:"Illinois",IN:"Indiana",
    IA:"Iowa",KS:"Kansas",KY:"Kentucky",LA:"Louisiana",ME:"Maine",MD:"Maryland",MA:"Massachusetts",MI:"Michigan",
    MN:"Minnesota",MS:"Mississippi",MO:"Missouri",MT:"Montana",NE:"Nebraska",NV:"Nevada",NH:"New Hampshire",
    NJ:"New Jersey",NM:"New Mexico",NY:"New York",NC:"North Carolina",ND:"North Dakota",OH:"Ohio",OK:"Oklahoma",
    OR:"Oregon",PA:"Pennsylvania",RI:"Rhode Island",SC:"South Carolina",SD:"South Dakota",TN:"Tennessee",TX:"Texas",
    UT:"Utah",VT:"Vermont",VA:"Virginia",WA:"Washington",WV:"West Virginia",WI:"Wisconsin",WY:"Wyoming",PR:"Puerto Rico" };

  function describe(el) {
    const bits = [el.name, el.id, el.getAttribute("placeholder"), el.getAttribute("aria-label")];
    try { if (el.labels) for (const l of el.labels) bits.push(l.textContent); } catch (_) {}
    const lb = el.getAttribute("aria-labelledby");
    if (lb) for (const id of lb.split(/\s+/)) { const n = document.getElementById(id); if (n) bits.push(n.textContent); }
    return bits.filter(Boolean).join(" ").toLowerCase().replace(/[_\-]+/g, " ").slice(0, 300);
  }

  function kindOf(el) {
    if (!el || !(el instanceof HTMLInputElement || el instanceof HTMLTextAreaElement || el instanceof HTMLSelectElement)) return null;
    if (el.disabled || el.readOnly) return null;
    const type = (el.type || "").toLowerCase();
    if (el instanceof HTMLInputElement && SKIP_TYPES.has(type)) return null;
    const ac = (el.getAttribute("autocomplete") || "").toLowerCase().split(/\s+/);
    if (ac.some(t => t.startsWith("cc-") || t === "one-time-code" || t.endsWith("password"))) return null;
    for (const t of ac) if (AC[t]) return AC[t];
    // sign-in / sign-up boxes next to a password are your password manager's job (Google Password Manager),
    // so My info stays out of the way there
    if (el.form && el.form.querySelector('input[type="password"]')) return null;
    if (ac.includes("username") || ac.includes("webauthn")) return null;
    if (type === "email") return "email";
    if (type === "tel") return "phone";
    const d = describe(el);
    if (!d || NOT.test(d)) return null;
    for (const [k, re] of RULES) if (re.test(d)) return k;
    return null;
  }

  // Only fill boxes you can actually see. Sites can hide extra boxes (off-screen, see-through, clipped,
  // or inside an invisible parent) to quietly collect your address or phone along with an email.
  function visible(el) {
    if (el === document.activeElement) return true;
    const r = el.getBoundingClientRect();
    if (r.width < 4 || r.height < 4) return false;
    const pageW = Math.max(document.documentElement.scrollWidth, innerWidth);
    const pageH = Math.max(document.documentElement.scrollHeight, innerHeight);
    const x = r.left + scrollX, y = r.top + scrollY;
    if (x + r.width <= 0 || y + r.height <= 0 || x >= pageW || y >= pageH) return false;
    if (el.checkVisibility && !el.checkVisibility({ checkOpacity: true, checkVisibilityCSS: true, opacityProperty: true, visibilityProperty: true })) return false;
    for (let n = el; n && n.nodeType === 1; n = n.parentElement) {
      const s = getComputedStyle(n);
      if (s.display === "none" || s.visibility === "hidden" || s.visibility === "collapse") return false;
      if (parseFloat(s.opacity) < 0.1) return false;
      if (s.clipPath && s.clipPath !== "none" && /inset\(\s*(50%|100%)|circle\(\s*0/.test(s.clipPath)) return false;
      if (s.clip && /rect\(\s*0(px)?,\s*0(px)?,\s*0(px)?,\s*0(px)?\s*\)|rect\(\s*0(px)?\s+0(px)?\s+0(px)?\s+0(px)?\s*\)/.test(s.clip)) return false;
    }
    if (parseFloat(getComputedStyle(el).fontSize) < 4) return false;
    return true;
  }

  function valueFor(kind, p, el) {
    let v = p[kind] || "";
    if (kind === "street" && el instanceof HTMLTextAreaElement && p.apt) v = p.street + "\n" + p.apt;
    if (kind === "phone" && v) {
      const digits = v.replace(/\D/g, "");
      const max = el.maxLength > 0 ? el.maxLength : 99;
      if (max <= 10 || el.getAttribute("pattern")) v = digits.slice(-10);
    }
    if (kind === "zip" && el.maxLength === 5) v = v.slice(0, 5);
    if (kind === "state" && v && el instanceof HTMLInputElement && el.maxLength > 2 && v.length === 2 && STATES[v.toUpperCase()]) {
      // leave the short form unless the box clearly wants the long one
      if (/full|name/.test(describe(el))) v = STATES[v.toUpperCase()];
    }
    return v;
  }

  function pickOption(sel, kind, v) {
    const want = [v.toLowerCase()];
    if (kind === "state") {
      const up = v.toUpperCase();
      if (STATES[up]) want.push(STATES[up].toLowerCase());
      for (const [ab, name] of Object.entries(STATES)) if (name.toLowerCase() === v.toLowerCase()) want.push(ab.toLowerCase());
    }
    if (kind === "country" && /^(us|usa|united states)$/i.test(v)) want.push("us", "usa", "united states", "united states of america");
    for (const o of sel.options) {
      const a = (o.value || "").trim().toLowerCase(), b = (o.textContent || "").trim().toLowerCase();
      if (want.includes(a) || want.includes(b)) return o;
    }
    return null;
  }

  function set(el, kind, v) {
    if (!v) return false;
    if (el instanceof HTMLSelectElement) {
      const o = pickOption(el, kind, v);
      if (!o || o.selected) return false;
      el.value = o.value;
    } else {
      el.value = v;
    }
    el.dispatchEvent(new Event("input", { bubbles: true }));
    el.dispatchEvent(new Event("change", { bubbles: true }));
    return true;
  }

  function fill(from, p) {
    const scope = (from && from.form) || document;
    const boxes = [...scope.querySelectorAll("input, select, textarea")];
    const seen = { full: false };
    const hasFirst = boxes.some(b => kindOf(b) === "first");
    let n = 0;
    for (const el of boxes) {
      let k = kindOf(el);
      if (!k || !visible(el)) continue;
      if (k === "full" && hasFirst) continue; // "name" next to first/last is usually something else
      const empty = el instanceof HTMLSelectElement ? el.selectedIndex <= 0 : !el.value;
      if (!empty && el !== from) continue;
      if (set(el, k, valueFor(k, p, el))) n++;
    }
    return n;
  }

  let port = null;
  let last = null;

  function connect() {
    if (port) return port;
    try {
      port = browser.runtime.connectNative("connectable");
      port.onMessage.addListener(m => {
        if (m && m.t === "fill") {
          const from = last && last.isConnected ? last : null;
          port.postMessage({ t: "filled", n: fill(from, m.p || {}) });
        }
      });
      port.onDisconnect.addListener(() => { port = null; });
    } catch (_) { port = null; }
    return port;
  }

  document.addEventListener("focusin", e => {
    const k = kindOf(e.target);
    if (!k) return;
    last = e.target;
    const p = connect();
    if (p) p.postMessage({ t: "focus", k });
  }, true);

  document.addEventListener("focusout", e => {
    if (e.target === last && port) port.postMessage({ t: "blur" });
  }, true);

  // Which icon this site uses, so tabs and shortcuts can show it (not in Privacy mode),
  // and the colour at the top of the page, so the strip behind the clock can match it.
  try {
    if (window === window.top && /^https?:$/.test(location.protocol)) {
      const hidden = browser.extension && browser.extension.inIncognitoContext;
      const icons = hidden || location.protocol !== "https:" ? [] :
        [...document.querySelectorAll('link[rel~="icon" i], link[rel^="apple-touch-icon" i]')].slice(0, 12)
          .map(l => ({ href: l.href, rel: l.rel.toLowerCase(), sizes: l.getAttribute("sizes") || "", type: l.type || "" }));
      const hex = css => { const c = document.createElement("canvas").getContext("2d"); c.fillStyle = "#010203"; c.fillStyle = css; return c.fillStyle === "#010203" ? "" : c.fillStyle; };
      const topColor = () => {
        const metas = [...document.querySelectorAll('meta[name="theme-color" i]')].filter(m => !m.media || matchMedia(m.media).matches);
        if (metas.length && metas[0].content) { const h = hex(metas[0].content); if (/^#[0-9a-f]{6}$/.test(h)) return h; }
        for (let el = document.elementFromPoint(innerWidth / 2, 2) || document.body; el; el = el.parentElement) {
          const h = hex(getComputedStyle(el).backgroundColor);
          if (/^#[0-9a-f]{6}$/.test(h)) return h;
        }
        return "";
      };
      let sent = null;
      const tell = () => { const color = topColor(); if (color !== sent) { sent = color; browser.runtime.sendNativeMessage("connectable", { t: "page", icons, color }).catch(() => {}); } };
      tell(); setTimeout(tell, 1500);
    }
  } catch (_) {}
})();
