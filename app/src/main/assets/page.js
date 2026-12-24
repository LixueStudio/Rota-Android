// Runs at the start of every document, before the page's own scripts. The link to Rota is taken off
// the window first, so the page can neither see it nor send messages in Rota's name.
((C) => {
  'use strict';
  const B = window.__rotaKopru;
  try { delete window.__rotaKopru; } catch (e) {}
  const post = B && B.postMessage.bind(B);
  const send = (o) => { try { post && post(JSON.stringify(o)); } catch (e) {} };
  let top = false;
  try { top = window === window.top; } catch (e) {}
  const H = location.hostname;
  const off = C.off.some((h) => H === h || H.endsWith('.' + h));
  const answers = {};
  if (B) B.onmessage = (e) => { try { const m = JSON.parse(e.data); if (answers[m.t]) answers[m.t](m); } catch (x) {} };

  if (C.gpc) try { Object.defineProperty(Navigator.prototype, 'globalPrivacyControl', { get: () => true, configurable: true }); } catch (e) {}

  // Fingerprint protection (src/main/privacy.js): tiny differences that stay the same per site until Rota restarts.
  if (C.finger && !off && /^https?:$/.test(location.protocol)) try {
    let s = C.salt | 0;
    for (let i = 0; i < H.length; i++) s = Math.imul(s ^ H.charCodeAt(i), 16777619);
    s = s || 1;
    const rnd = () => { s ^= s << 13; s ^= s >>> 17; s ^= s << 5; return (s >>> 0) / 4294967296; };
    const noise = (d) => { for (let i = 0; i < d.length; i += 4 * 61) d[i] = d[i] ^ (rnd() < 0.5 ? 1 : 0); };
    const C2D = CanvasRenderingContext2D.prototype;
    const gid = C2D.getImageData;
    C2D.getImageData = function (...a) { const r = gid.apply(this, a); try { noise(r.data); } catch (e) {} return r; };
    const noisy = (canvas) => {
      const c = document.createElement('canvas');
      c.width = canvas.width; c.height = canvas.height;
      const x = c.getContext('2d');
      x.drawImage(canvas, 0, 0);
      if (c.width * c.height < 4e6) { const d = gid.call(x, 0, 0, c.width, c.height); noise(d.data); x.putImageData(d, 0, 0); }
      return c;
    };
    const HC = HTMLCanvasElement.prototype;
    const url = HC.toDataURL, blob = HC.toBlob;
    HC.toDataURL = function (...a) { try { if (this.width && this.height) return url.apply(noisy(this), a); } catch (e) {} return url.apply(this, a); };
    HC.toBlob = function (...a) { try { if (this.width && this.height) return blob.apply(noisy(this), a); } catch (e) {} return blob.apply(this, a); };
    for (const G of [window.WebGLRenderingContext, window.WebGL2RenderingContext]) if (G) {
      const gp = G.prototype.getParameter;
      G.prototype.getParameter = function (p) { return p === 0x9245 ? 'Google Inc.' : p === 0x9246 ? 'ANGLE (Generic GPU)' : gp.call(this, p); };
    }
    if (window.AudioBuffer) {
      const gcd = AudioBuffer.prototype.getChannelData, done = new WeakSet();
      AudioBuffer.prototype.getChannelData = function (...a) { const d = gcd.apply(this, a); if (!done.has(d)) { done.add(d); for (let i = 0; i < d.length; i += 97) d[i] += (rnd() - 0.5) * 1e-7; } return d; };
    }
    if (window.AnalyserNode) {
      const gff = AnalyserNode.prototype.getFloatFrequencyData;
      AnalyserNode.prototype.getFloatFrequencyData = function (r) { gff.call(this, r); for (let i = 0; i < r.length; i += 7) r[i] += (rnd() - 0.5) * 1e-4; };
    }
    Object.defineProperty(Navigator.prototype, 'hardwareConcurrency', { get: () => 4, configurable: true });
    if ('deviceMemory' in navigator) Object.defineProperty(Navigator.prototype, 'deviceMemory', { get: () => 8, configurable: true });
  } catch (e) {}

  // Live connections (WebSocket) don't pass Rota's request check: a page from the internet may not
  // open one to a device at home.
  if (C.lan && window.WebSocket) try {
    const home = (h) => {
      h = h.replace(/^\[|\]$/g, '').replace(/\.$/, '').toLowerCase();
      if (h.includes(':')) return /^(::|::1|f[cd]..:.*|fe[89ab].:.*|::ffff:.*|64:ff9b::.*)$/.test(h);
      const m = /^(\d+)\.(\d+)\.\d+\.\d+$/.exec(h);
      if (m) { const a = +m[1], b = +m[2]; return a === 10 || a === 127 || a === 0 || (a === 192 && b === 168) || (a === 172 && b > 15 && b < 32) || (a === 169 && b === 254) || (a === 100 && b > 63 && b < 128); }
      return !h.includes('.') || /(^|\.)(localhost|local|lan|internal|home\.arpa)$|^fritz\.box$/.test(h);
    };
    if (H && !home(H)) {
      const WS = window.WebSocket, U = URL, base = location.href, make = Reflect.construct;
      const safe = new Proxy(WS, { construct(t, a, n) {
        a = [...a];
        a[0] = String(a[0]);
        let h = '';
        try { h = new U(a[0], base).hostname; } catch (e) {}
        if (h && home(h)) throw new DOMException('Blocked: address on the home network', 'SecurityError');
        return make(t, a, n);
      } });
      WS.prototype.constructor = safe;
      window.WebSocket = safe;
    }
  } catch (e) {}

  // WebView doesn't pass on the file name of downloads made inside the page, and the page may drop
  // the file right after the click: both are kept.
  try {
    const keep = (a) => { if (a && a.download && a.href.startsWith('blob:')) (window.__rotaNames = window.__rotaNames || {})[a.href] = { n: a.download, b: fetch(a.href).then((r) => r.blob()).catch(() => null) }; };
    const click = HTMLAnchorElement.prototype.click;
    HTMLAnchorElement.prototype.click = function () { keep(this); return click.call(this); };
    addEventListener('click', (e) => keep(e.target && e.target.closest && e.target.closest('a')), true);
  } catch (e) {}

  if (top) (() => {

  // Phone pages ask for the phone's width; a wide layout is forced for "desktop site".
  if (C.desktop) {
    const wide = () => {
      if (!document.head) return;
      let m = document.querySelector('meta[name=viewport]');
      if (!m) { m = document.createElement('meta'); m.name = 'viewport'; document.head.append(m); }
      if (m.content !== 'width=1100') m.content = 'width=1100';
    };
    document.addEventListener('DOMContentLoaded', wide);
    addEventListener('load', wide);
  }

  // YouTube sends its ads inside the player data: they are taken out before the player reads it,
  // and an ad that still starts is skipped to its end.
  if (C.youtube && !off && /(^|\.)youtube\.com$/.test(H)) {
    const cut = (o) => {
      if (o && typeof o === 'object') {
        for (const k of ['adPlacements', 'playerAds', 'adSlots', 'adBreakHeartbeatParams']) if (k in o) delete o[k];
        if (o.playerResponse) cut(o.playerResponse);
        if (Array.isArray(o)) for (const x of o) if (x && x.playerResponse) cut(x.playerResponse);
      }
      return o;
    };
    const parse = JSON.parse;
    JSON.parse = function (...a) { return cut(parse.apply(this, a)); };
    const json = Response.prototype.json;
    Response.prototype.json = function (...a) { return json.apply(this, a).then(cut); };
    let first = cut(window.ytInitialPlayerResponse);
    try { Object.defineProperty(window, 'ytInitialPlayerResponse', { get: () => first, set: (v) => { first = cut(v); }, configurable: true }); } catch (e) {}
    setInterval(() => {
      if (document.hidden) return;
      const p = document.querySelector('.ad-showing,.ad-interrupting');
      if (!p) return;
      const v = p.querySelector('video');
      const b = document.querySelector('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button');
      if (b) b.click();
      if (v && isFinite(v.duration) && v.duration > 0 && v.currentTime < v.duration - 0.2) v.currentTime = v.duration;
    }, 400);
  }

  // Long videos: where you stopped (src/main/videopos.js).
  if (C.video && post) {
    const key = (v) => {
      const src = v.currentSrc || v.src || '';
      return (/^https?:/.test(src) ? src : location.href).split('#')[0].slice(0, 1500);
    };
    const long = (v) => v instanceof HTMLVideoElement && isFinite(v.duration) && v.duration > 180;
    const last = new WeakMap(), asked = new WeakMap(), waiting = new Map();
    const report = (v, now) => {
      if (!long(v) || (!now && Date.now() - (last.get(v) || 0) < 5000)) return;
      last.set(v, Date.now());
      if (asked.get(v) === key(v)) send({ t: 'vput', k: key(v), at: v.ended ? v.duration : v.currentTime, d: v.duration });
    };
    const time = (s) => { s = Math.round(s); const p = (n) => String(n).padStart(2, '0'); const h = Math.floor(s / 3600); return (h ? h + ':' + p(Math.floor(s / 60) % 60) : Math.floor(s / 60)) + ':' + p(s % 60); };
    answers.vpos = (m) => {
      const v = waiting.get(m.k);
      waiting.delete(m.k);
      if (!v || !v.isConnected || !(m.at > 30) || m.at > v.duration - 20 || v.currentTime > m.at - 15) return;
      const r = v.getBoundingClientRect();
      const box = document.createElement('div');
      box.style.cssText = 'all:initial;position:fixed;z-index:2147483647;left:' + Math.max(8, r.left + 12) + 'px;top:' + Math.max(8, r.top + 12) + 'px';
      const b = document.createElement('button');
      b.style.cssText = 'all:initial;font:600 14px system-ui,sans-serif;color:#fff;background:rgba(20,18,30,.92);padding:11px 16px;border-radius:99px;box-shadow:0 4px 18px rgba(0,0,0,.4)';
      b.textContent = '▶ ' + C.resume + ' · ' + time(m.at);
      b.addEventListener('click', (e) => { e.stopPropagation(); if (e.isTrusted) v.currentTime = m.at; box.remove(); });
      box.attachShadow({ mode: 'closed' }).append(b);
      document.documentElement.append(box);
      setTimeout(() => box.remove(), 9000);
    };
    const start = (e) => {
      const v = e.target;
      if (!long(v) || asked.get(v) === key(v)) return;
      asked.set(v, key(v));
      waiting.set(key(v), v);
      send({ t: 'vget', k: key(v) });
    };
    for (const n of ['play', 'playing', 'durationchange']) document.addEventListener(n, (e) => (n !== 'durationchange' || !e.target.paused) && start(e), true);
    document.addEventListener('timeupdate', (e) => report(e.target, false), true);
    document.addEventListener('pause', (e) => report(e.target, true), true);
  }

  })();

  // ------------------------------------------------------------ logins (in windows inside a page only cards count: Rota ignores the rest)
  if (!post || !(location.protocol === 'https:' || H === 'localhost' || H === '127.0.0.1')) return;
  const TEXT = new Set(['text', 'email', 'tel', '']);
  const type = (i) => (i.getAttribute('type') || '').toLowerCase();
  const seen = (e) => {
    if (!e.isConnected || !e.getClientRects().length || e.disabled) return false;
    const r = e.getBoundingClientRect();
    if (r.width < 24 || r.height < 8) return false;
    return !e.checkVisibility || e.checkVisibility({ opacityProperty: true, visibilityProperty: true });
  };
  const inputs = (root) => [...(root || document).querySelectorAll('input')];
  const passwords = (root) => inputs(root).filter((i) => i.type === 'password' && seen(i));
  // The username box is the last visible text box before the password box.
  const userOf = (pw) => inputs(pw.form).filter((i) => TEXT.has(type(i)) && seen(i) && (i.compareDocumentPosition(pw) & Node.DOCUMENT_POSITION_FOLLOWING)).pop() || null;
  const nameOf = (pw) => {
    const u = userOf(pw);
    if (u && u.value) return u.value.trim();
    // "Welcome back" pages keep the name in a hidden box.
    const h = inputs(pw.form).find((i) => /username|email/.test(i.autocomplete || '') && i.value);
    return h ? h.value.trim() : '';
  };
  const plain = (pw) => { try { return !!pw.form && new URL(pw.form.action, location.href).protocol === 'http:' && location.protocol === 'https:'; } catch (e) { return false; } };
  const fresh = (pw) => /new-password/.test(pw.autocomplete || '') || passwords(pw.form).length > 1;

  let real = 0; // when a person last touched the page
  for (const n of ['pointerdown', 'keydown', 'touchstart']) document.addEventListener(n, (e) => { if (e.isTrusted) real = Date.now(); }, true);

  let sent = '';
  const capture = (root) => {
    if (Date.now() - real > 10000) return;
    const all = passwords(root).filter((i) => i.value);
    if (!all.length) {
      // First step of a two-step login: only the name.
      const u = inputs(root).find((i) => TEXT.has(type(i)) && seen(i) && i.value && (/username|email/.test(i.autocomplete || '') || type(i) === 'email' || /user|mail|login|kullanici/i.test((i.name || '') + (i.id || ''))));
      if (u) send({ t: 'name', user: u.value.trim().slice(0, 256) });
      return;
    }
    // Changing a password: old, new, new again. The one that counts is the new one.
    const neu = all.filter((i) => /new-password/.test(i.autocomplete || ''));
    const pw = neu[0] || (all.length > 2 ? all[1] : all.length === 2 && all[0].value !== all[1].value ? all[1] : all[0]);
    const user = nameOf(all[0]);
    const k = user + '\u0000' + pw.value;
    if (k === sent || pw.value.length > 512) return;
    sent = k;
    send({ t: 'login', user: user.slice(0, 256), pw: pw.value });
  };
  document.addEventListener('submit', (e) => { if (e.isTrusted) capture(e.target); }, true);
  document.addEventListener('keydown', (e) => { if (e.isTrusted && e.key === 'Enter' && e.target instanceof HTMLInputElement) capture(e.target.form || document); }, true);
  document.addEventListener('click', (e) => {
    if (!e.isTrusted) return;
    const b = e.target instanceof Element && e.target.closest('button,input[type=submit],[role=button]');
    if (!b) return;
    const label = (b.textContent || b.value || b.getAttribute('aria-label') || '').trim();
    if (b.type === 'submit' || /giriş|oturum|log ?in|sign ?in|sign ?up|kaydol|kayıt|üye|devam|ileri|next|continue|submit|gönder|değiştir|change|update/i.test(label)) capture(b.form || document);
  }, true);

  // A login box you touched: Rota shows the saved names above the keyboard. Nothing is filled in
  // before you tap one of them there, and the page only learns about it when that happens.
  let target = null;
  const offer = (i) => {
    if (!(i instanceof HTMLInputElement)) return offerForm(i);
    if (Date.now() - real > 1500 || !seen(i)) return;
    if (cardKind(i)) return offerForm(i);
    const pw = i.type === 'password' ? i : TEXT.has(type(i)) ? passwords(i.form).find((p) => userOf(p) === i) : null;
    const alone = !pw && TEXT.has(type(i)) && /username|webauthn/.test(i.autocomplete || '');
    if (!pw && !alone) return offerForm(i);
    target = { pw, user: pw ? userOf(pw) : i };
    send({ t: 'box', fresh: !!pw && fresh(pw), plain: !!pw && plain(pw), user: target.user ? target.user.value.trim().slice(0, 256) : '' });
  };
  document.addEventListener('focusin', (e) => offer(e.target), true);
  document.addEventListener('click', (e) => { if (e.isTrusted && e.target === document.activeElement) offer(e.target); }, true);
  document.addEventListener('focusout', () => setTimeout(() => { const a = document.activeElement; if (!a || !/^(INPUT|SELECT|TEXTAREA)$/.test(a.tagName)) send({ t: 'gone' }); }, 200), true);

  const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set;
  const put = (i, v) => {
    set.call(i, v);
    i.dispatchEvent(new Event('input', { bubbles: true }));
    i.dispatchEvent(new Event('change', { bubbles: true }));
  };
  answers.fill = (m) => {
    if (!target) return;
    const { user } = target;
    const pw = target.pw && seen(target.pw) && target.pw.type === 'password' && !plain(target.pw) ? target.pw : null;
    if (user && seen(user) && m.user) put(user, m.user);
    if (pw && m.pw) put(pw, m.pw);
  };
  answers.gen = (m) => {
    if (!target || !target.pw) return;
    const all = passwords(target.pw.form);
    const old = all.length > 2 || (all.length > 1 && /current-password/.test(all[0].autocomplete || '')) ? all[0] : null;
    const was = target.pw.value;
    for (const i of all) if (i !== old && (i === target.pw || !i.value || i.value === was)) put(i, m.pw);
  };

  // ------------------------------------------------------------ cards and your details
  // Only boxes a person can see are ever counted or filled: hidden ones are a known trick to get more than you agreed to.
  const FORMS = [
    ['email', /e-?mail|e-?posta/i, /^email$/],
    ['tel', /phone|telefon|(^|[^a-z])tel([^a-z]|$)|gsm|cep|mobile/i, /^tel/],
    ['given', /first.?name|given|^ad(ı|i|[ıi]n[ıi]z)?\s*[*:]*$|^isim$|^name_first/i, /^given-name$/],
    ['family', /last.?name|surname|family|soyad/i, /^family-name$/],
    ['name', /full.?name|ad.?soyad|isim.?soyisim|your.?name|customer.?name|cust.?name|contact.?name/i, /^name$/],
    ['company', /company|firma|şirket|sirket|organization/i, /^organization$/],
    ['zip', /(^|[^a-z])zip|postal|posta.?kod/i, /^postal-code$/],
    ['district', /district|ilçe|ilce|semt/i, /^address-level2$/],
    ['city', /(^|[^a-z])city|şehir|sehir|^il$|province/i, /^address-level1$/],
    ['country', /country|ülke|ulke/i, /^country/],
    ['address', /address|adres|street|sokak|cadde/i, /^(street-address|address-line1)$/],
    ['taxno', /tax.?(no|num|id)|vergi|vkn|tckn|tc.?kimlik/i, null],
  ];
  const parts = (e) => [e.name, e.id, e.placeholder, e.getAttribute('aria-label'), e.labels && e.labels[0] && e.labels[0].textContent].filter(Boolean).map((x) => x.trim().slice(0, 120));
  const words = (e) => parts(e).join(' ');
  const auto = (e) => (e.getAttribute('autocomplete') || '').toLowerCase().trim().split(/\s+/).filter((x) => x !== 'webauthn').pop() || '';
  const usable = (e) => {
    if (!seen(e) || e.readOnly || (e instanceof HTMLInputElement && !/^(text|email|tel|search|number|month|password|)$/.test(type(e)))) return false;
    const r = e.getBoundingClientRect(), d = document.documentElement;
    return r.right + scrollX > 4 && r.bottom + scrollY > 4 && r.left + scrollX < Math.max(d.scrollWidth, innerWidth) - 4 && r.top + scrollY < Math.max(d.scrollHeight, innerHeight);
  };
  const cardKind = (e) => {
    const a = auto(e), w = words(e);
    if (/^cc-/.test(a)) return { 'cc-number': 'number', 'cc-name': 'holder', 'cc-exp': 'exp', 'cc-exp-month': 'month', 'cc-exp-year': 'year' }[a] || null;
    if (/cvc|cvv|csc|güvenlik|guvenlik|security.?code/i.test(w)) return null;
    if (/card.?(no|num)|cc.?(no|num)|kart.?(no|num)|credit.?card$|(^|[^a-z])pan([^a-z]|$)/i.test(w)) return 'number';
    if (/card.?(holder|name|owner)|name.?on.?card|kart.?(sahibi|üzerindeki|isim|ad)/i.test(w)) return 'holder';
    if (/exp|son.?kul|skt|geçerlilik/i.test(w)) return /month|(^|[^a-z])ay([^a-z]|$)|(^|[^a-z])mm([^a-z/]|$)/i.test(w) && !/y/i.test(w.replace(/expiry|expiration|ay/gi, '')) ? 'month' : /year|(^|[^a-z])y[ıi]l([^a-z]|$)/i.test(w) ? 'year' : 'exp';
    return null;
  };
  const formKind = (e) => {
    if (cardKind(e) || type(e) === 'password' || type(e) === 'search') return null;
    const a = auto(e);
    if (/^(off|on|)$/.test(a) === false) { const r = FORMS.find((x) => x[2] && x[2].test(a)); if (r) return r[0]; if (/^(username|one-time-code|current-password|new-password|cc-)/.test(a)) return null; }
    if (type(e) === 'email') return 'email';
    if (type(e) === 'tel') return 'tel';
    const w = parts(e), r = FORMS.find((x) => w.some((y) => x[1].test(y)));
    return r ? r[0] : null;
  };
  const fields = (root, kind) => [...root.querySelectorAll('input,select,textarea')].map((e) => [e, usable(e) && kind(e)]).filter((x) => x[1]);
  let spot = null; // the form Rota has made an offer for
  const offerForm = (i) => {
    if (!i.matches || !i.matches('input,select,textarea') || Date.now() - real > 1500 || !usable(i)) return;
    const root = i.form || document;
    if (cardKind(i)) {
      const l = fields(root, cardKind);
      spot = { root, card: true };
      return send({ t: 'card', kinds: [...new Set(l.map((x) => ({ number: 'number', holder: 'holder' }[x[1]] || 'expiry')))] });
    }
    if (!formKind(i) || passwords(i.form).length === 1 && userOf(passwords(i.form)[0]) === i) return;
    const kinds = [...new Set(fields(root, formKind).map((x) => x[1]))];
    if (kinds.length < 2) return;
    spot = { root, card: false, kinds };
    send({ t: 'form', kinds });
  };
  const choose = (e, v) => {
    const o = [...e.options].find((x) => v.some((y) => x.value === y || x.text.trim().toLocaleLowerCase('tr') === y.toLocaleLowerCase('tr'))) || [...e.options].find((x) => v.some((y) => y.length > 2 && x.text.toLocaleLowerCase('tr').includes(y.toLocaleLowerCase('tr'))));
    if (o) setAny(e, o.value);
  };
  const setAny = (e, v) => {
    const P = e instanceof HTMLSelectElement ? HTMLSelectElement : e instanceof HTMLTextAreaElement ? HTMLTextAreaElement : HTMLInputElement;
    Object.getOwnPropertyDescriptor(P.prototype, 'value').set.call(e, v);
    e.dispatchEvent(new Event('input', { bubbles: true }));
    e.dispatchEvent(new Event('change', { bubbles: true }));
  };
  answers.cardfill = (m) => {
    if (!spot || !spot.card || !(spot.root === document || spot.root.isConnected)) return;
    const l = fields(spot.root, cardKind), mm = m.month && String(m.month).padStart(2, '0'), yyyy = m.year && String(m.year), yy = yyyy && yyyy.slice(2);
    spot = null;
    const nums = l.filter((x) => x[1] === 'number').map((x) => x[0]);
    if (m.number) {
      if (nums.length >= 4 && nums.slice(0, 4).every((e) => e.maxLength > 0 && e.maxLength < 8)) { let at = 0; nums.forEach((e, k) => { const n = k === nums.length - 1 ? 19 : e.maxLength; setAny(e, m.number.slice(at, at + n)); at += n; }); }
      else if (nums[0]) setAny(nums[0], m.number);
    }
    for (const [e, k] of l) {
      if (k === 'holder' && m.holder) setAny(e, m.holder);
      if (!mm) continue;
      if (k === 'month') e instanceof HTMLSelectElement ? choose(e, [mm, String(m.month)]) : setAny(e, mm);
      if (k === 'year') e instanceof HTMLSelectElement ? choose(e, [yyyy, yy]) : setAny(e, e.maxLength === 2 || /(^|[^yY])[yY]{2}([^yY]|$)/.test(e.placeholder) ? yy : yyyy);
      if (k === 'exp') setAny(e, type(e) === 'month' ? yyyy + '-' + mm : e.maxLength === 4 ? mm + yy : mm + '/' + (/[yYaA]{4}/.test(e.placeholder) || e.maxLength === 7 && !/[yYaA]{2}/.test(e.placeholder) ? yyyy : yy));
    }
  };
  answers.formfill = (m) => {
    if (!spot || spot.card || !(spot.root === document || spot.root.isConnected)) return;
    const l = fields(spot.root, formKind), kinds = spot.kinds;
    spot = null;
    for (const [e, k] of l) {
      const v = m.v[k];
      if (!v || !kinds.includes(k)) continue;
      if (e instanceof HTMLSelectElement) choose(e, [v]); else if (!e.value) setAny(e, v);
    }
  };
  // ------------------------------------------------------------ text rescue (src/main/drafts.js)
  const textOf = (e) => (e.isContentEditable ? e.innerText : e.value) || '';
  const roomy = (e) => e instanceof HTMLTextAreaElement || e.isContentEditable || (e instanceof HTMLInputElement && type(e) === 'text');
  const fieldId = (e) => [e.tagName, e.name || e.id || e.getAttribute('aria-label') || e.getAttribute('placeholder') || [...document.querySelectorAll(e.tagName)].indexOf(e)].join('|').slice(0, 200);
  const hush = (e) => cardKind(e) || type(e) === 'password' || /cvc|cvv|iban|kimlik|passw|parola|şifre|sifre|otp|token/i.test(words(e)) || /^(off|one-time-code|cc-)/.test(auto(e)) && !(e instanceof HTMLTextAreaElement);
  const editor = (n) => { const e = n instanceof Element ? n : n && n.parentElement; return e && (e.closest('[contenteditable=""],[contenteditable="true"],[contenteditable="plaintext-only"]') || e); };
  let wait = 0;
  if (top) {
    document.addEventListener('input', (ev) => {
      const e = editor(ev.target);
      if (!ev.isTrusted || !e || !roomy(e) || hush(e)) return;
      clearTimeout(wait);
      wait = setTimeout(() => { const x = textOf(e); if (x.trim().length >= 20 && x.length < 15000) send({ t: 'draft', f: fieldId(e), x }); }, 1200);
    }, true);
    document.addEventListener('focusin', (ev) => {
      const e = editor(ev.target);
      if (e && Date.now() - real < 1500 && roomy(e) && !(e instanceof HTMLInputElement) && !hush(e) && !textOf(e).trim()) { rescue = e; send({ t: 'wantdraft', f: fieldId(e) }); }
    }, true);
  }
  let rescue = null;
  answers.drafttext = (m) => {
    const e = rescue;
    rescue = null;
    if (!e || !e.isConnected || fieldId(e) !== m.f || textOf(e).trim()) return;
    if (e.isContentEditable) { e.focus(); document.execCommand('insertText', false, m.x); } else setAny(e, m.x);
  };

  let sentCard = '';
  const captureCard = (root) => {
    if (Date.now() - real > 10000) return;
    const l = fields(root, cardKind), of = (k) => l.filter((x) => x[1] === k).map((x) => x[0].value.trim());
    const number = of('number').join('').replace(/\D/g, '');
    if (number.length < 12 || number.length > 19 || number === sentCard) return;
    sentCard = number;
    send({ t: 'cardnew', number, holder: (of('holder')[0] || '').slice(0, 80), exp: (of('exp')[0] || (of('month')[0] || '') + '/' + (of('year')[0] || '')).slice(0, 9) });
  };
  document.addEventListener('submit', (e) => { if (e.isTrusted) captureCard(e.target); }, true);
  document.addEventListener('click', (e) => {
    const b = e.isTrusted && e.target instanceof Element && e.target.closest('button,input[type=submit],[role=button]');
    if (b && (b.type === 'submit' || /öde|pay|satın|sipariş|onay|tamam|complete|order|buy|kaydet|save|ekle|add/i.test((b.textContent || b.value || '').trim()))) captureCard(b.form || document);
  }, true);
})
