((segments, id, names) => {
  window.__rotaSkip = { id, segments };
  if (window.__rotaSkipTimer) return;
  window.__rotaSkipTimer = setInterval(() => {
    const st = window.__rotaSkip, v = document.querySelector('video');
    if (!v || v.paused || new URLSearchParams(location.search).get('v') !== st.id) return;
    const s = st.segments.find((x) => v.currentTime >= x.from && v.currentTime < x.to - 0.3);
    if (!s) return;
    v.currentTime = s.to;
    const n = document.createElement('div');
    n.textContent = '⏭ ' + names.skipped.replace('%s', names[s.cat] || s.cat);
    n.style.cssText = 'position:fixed;left:50%;bottom:90px;transform:translateX(-50%);z-index:2147483647;background:rgba(20,18,30,.9);color:#fff;font:600 14px system-ui;padding:8px 14px;border-radius:99px;pointer-events:none';
    document.documentElement.appendChild(n);
    setTimeout(() => n.remove(), 1800);
  }, 500);
})
