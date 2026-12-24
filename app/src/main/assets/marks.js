((texts) => {
  if (!window.CSS || !CSS.highlights) return 0;
  if (!window.__rotaHl) try { const s = new CSSStyleSheet(); s.replaceSync('::highlight(rota-hl){background-color:#fde047;color:#111}'); document.adoptedStyleSheets = [...document.adoptedStyleSheets, s]; window.__rotaHl = 1; } catch (e) {}
  CSS.highlights.delete('rota-hl');
  const nodes = [];
  let full = '';
  const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
  while (walker.nextNode()) {
    const n = walker.currentNode;
    if (n.parentElement && /^(SCRIPT|STYLE|NOSCRIPT)$/.test(n.parentElement.tagName)) continue;
    nodes.push([n, full.length]);
    full += n.nodeValue;
  }
  const norm = (s) => s.replace(/\s+/g, ' ');
  const flat = norm(full);
  // Map positions in the whitespace-collapsed text back to the original.
  const map = [];
  for (let i = 0, j = 0; i < full.length; i++) {
    if (/\s/.test(full[i]) && i > 0 && /\s/.test(full[i - 1])) continue;
    map[j++] = i;
  }
  const at = (pos) => {
    for (let k = nodes.length - 1; k >= 0; k--) if (nodes[k][1] <= pos) return [nodes[k][0], pos - nodes[k][1]];
    return null;
  };
  const hl = CSS.highlights.get('rota-hl') || new Highlight();
  let found = 0;
  for (const t of texts) {
    const i = flat.indexOf(norm(t));
    if (i < 0) continue;
    const a = at(map[i]);
    const b = at(map[i + norm(t).length - 1] + 1);
    if (!a || !b) continue;
    try {
      const r = document.createRange();
      r.setStart(a[0], Math.min(a[1], a[0].nodeValue.length));
      r.setEnd(b[0], Math.min(b[1], b[0].nodeValue.length));
      hl.add(r);
      found++;
    } catch (e_) {
      // page changed
    }
  }
  CSS.highlights.set('rota-hl', hl);
  return found;
})
