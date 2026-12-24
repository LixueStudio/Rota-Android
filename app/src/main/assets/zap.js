// Element hider for a finger: every touch hides the part under it, until "Done" (src/main/zapper.js).
((L) => {
  if (window.__rotaZap) return;
  window.__rotaZap = true;
  const picked = [], hidden = [];
  const host = document.createElement('div');
  host.style.cssText = 'all:initial;position:fixed;inset:0;z-index:2147483647;touch-action:pan-y;user-select:none;-webkit-user-select:none';
  const root = host.attachShadow({ mode: 'closed' });
  const el = (n, css, text) => { const e = document.createElement(n); e.style.cssText = css; if (text) e.textContent = text; return e; };
  const btn = 'all:initial;font:600 14px system-ui,sans-serif;color:#fff;padding:9px 15px;border-radius:99px;';
  const bar = el('div', 'position:fixed;left:50%;top:14px;transform:translateX(-50%);display:flex;gap:8px;align-items:center;width:max-content;max-width:94vw;box-sizing:border-box;font:600 13.5px system-ui,sans-serif;color:#fff;background:rgba(20,18,30,.95);padding:8px 8px 8px 16px;border-radius:26px;box-shadow:0 6px 24px rgba(0,0,0,.4)');
  const info = el('span', 'flex:1', L.hint);
  const undo = el('button', btn + 'border:1px solid rgba(255,255,255,.35)', L.undo);
  const done = el('button', btn + 'background:#7c3aed', L.done);
  const box = el('div', 'position:fixed;display:none;border:2px solid #ef4444;background:rgba(239,68,68,.2);border-radius:4px;pointer-events:none');
  bar.append(info, undo, done);
  root.append(el('div', 'position:fixed;inset:0'), box, bar);
  document.documentElement.append(host);
  const esc = (s) => CSS.escape(s);
  const stable = (c) => c.length < 40 && !/\d{3,}|^(css|sc|jsx|svelte|emotion)-|^_|[A-Z0-9]{6,}|^is-|^has-|active|hover|open|visible/.test(c);
  const selector = (start) => {
    const parts = [];
    let e = start;
    for (let i = 0; e && e.nodeType === 1 && e !== document.documentElement && i < 6; i++) {
      if (e.id && !/\d{3,}/.test(e.id) && document.querySelectorAll('#' + esc(e.id)).length === 1) { parts.unshift('#' + esc(e.id)); break; }
      let p = e.tagName.toLowerCase();
      const cls = [...e.classList].filter(stable).slice(0, 2);
      p += cls.map((c) => '.' + esc(c)).join('');
      const up = e.parentElement;
      if (up && !cls.length) {
        const same = [...up.children].filter((c) => c.tagName === e.tagName);
        if (same.length > 1) p += ':nth-of-type(' + (same.indexOf(e) + 1) + ')';
      }
      parts.unshift(p);
      const s = parts.join(' > ');
      try { if (document.querySelectorAll(s).length === 1) return s; } catch (x) {}
      e = up;
    }
    return parts.join(' > ');
  };
  const count = () => { info.textContent = picked.length ? L.count.replace('%s', picked.length) : L.hint; };
  const under = (x, y) => {
    host.style.display = 'none';
    let e = document.elementFromPoint(x, y);
    host.style.display = '';
    // The part you touch is usually a text or picture inside the box you mean: go up while the size stays.
    while (e && e.parentElement && e.parentElement !== document.body) {
      const a = e.getBoundingClientRect(), b = e.parentElement.getBoundingClientRect();
      if (b.width * b.height > a.width * a.height * 1.35) break;
      e = e.parentElement;
    }
    return e && e !== document.body && e !== document.documentElement ? e : null;
  };
  // Listening inside the closed root: outside it the buttons can't be told apart from the page.
  root.addEventListener('click', (ev) => {
    ev.preventDefault();
    ev.stopPropagation();
    if (bar.contains(ev.target)) return;
    const e = under(ev.clientX, ev.clientY);
    if (!e) return;
    const r = e.getBoundingClientRect();
    Object.assign(box.style, { display: 'block', left: r.left + 'px', top: r.top + 'px', width: r.width + 'px', height: r.height + 'px' });
    setTimeout(() => {
      box.style.display = 'none';
      picked.push(selector(e));
      hidden.push([e, e.style.getPropertyValue('display'), e.style.getPropertyPriority('display')]);
      e.style.setProperty('display', 'none', 'important');
      count();
    }, 220);
  });
  bar.addEventListener('click', (ev) => {
    const t = ev.target;
    if (t === undo && hidden.length) { const [e, v, p] = hidden.pop(); picked.pop(); e.style.setProperty('display', v, p); count(); }
    if (t === done) { host.remove(); window.__rotaZap = false; window.__rotaZapOut = picked; }
  });
})
