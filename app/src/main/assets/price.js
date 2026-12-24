// What a product page says about its own price (src/main/pagetools.js): JSON-LD, Open Graph, microdata.
// The page's text comes along when a watched page is compared with the last look.
((withText) => {
  const num = (v) => {
    let s = String(v).replace(/[^\d.,]/g, '');
    const c = s.lastIndexOf(','), d = s.lastIndexOf('.');
    if (c >= 0 && d >= 0) s = c > d ? s.replace(/\./g, '').replace(',', '.') : s.replace(/,/g, '');
    else if (/^\d{1,3}([.,]\d{3})+$/.test(s)) s = s.replace(/[.,]/g, '');
    else s = s.replace(',', '.');
    return parseFloat(s);
  };
  const pick = (o, deep) => {
    if (!o || typeof o !== 'object' || deep > 4) return null;
    if (Array.isArray(o)) { for (const x of o.slice(0, 60)) { const r = pick(x, deep + 1); if (r) return r; } return null; }
    if (o['@graph']) return pick(o['@graph'], deep + 1);
    if (/Product/i.test([].concat(o['@type'] || []).join(','))) {
      const offer = [].concat(o.offers || o.hasVariant && ([].concat(o.hasVariant)[0] || {}).offers || [])[0] || {};
      const p = num(offer.price || offer.lowPrice || ([].concat(offer.priceSpecification || [])[0] || {}).price || '');
      if (p > 0) return { price: p, currency: String(offer.priceCurrency || ([].concat(offer.priceSpecification || [])[0] || {}).priceCurrency || ''), title: String(o.name || document.title) };
    }
    return pick(o.mainEntity, deep + 1);
  };
  const find = () => {
    for (const s of document.querySelectorAll('script[type="application/ld+json"]')) {
      try { const r = pick(JSON.parse(s.textContent), 0); if (r) return r; } catch (e) {}
    }
    const meta = (p) => { const e = document.querySelector(`meta[property="${p}"],meta[itemprop="${p}"],meta[name="${p}"]`); return e ? e.content : ''; };
    const p = num(meta('product:price:amount') || meta('og:price:amount') || meta('price') || '');
    return p > 0 ? { price: p, currency: meta('product:price:currency') || meta('og:price:currency') || meta('priceCurrency') || '', title: document.title } : null;
  };
  const out = find() || {};
  const c = document.querySelector('link[rel=canonical]');
  out.canonical = c ? c.href : '';
  if (withText) { out.text = (document.body ? document.body.innerText : '').slice(0, 80000); out.name = document.title; }
  return out;
})
