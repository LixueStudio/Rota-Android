// Turns the desktop line icons (src/pages/icons.js) into Android vector drawables.
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '..', '..');
const out = path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'drawable');
const src = fs.readFileSync(path.join(root, 'src', 'pages', 'icons.js'), 'utf8');
const desktop = new Function(src + '; return ICON_PATHS;')();
const extra = {
  more: '<path d="M12 5v.01"/><path d="M12 12v.01"/><path d="M12 19v.01"/>',
  share: '<circle cx="18" cy="5" r="3"/><circle cx="6" cy="12" r="3"/><circle cx="18" cy="19" r="3"/><path d="m8.6 10.500 6.800-4"/><path d="m8.600 13.500 6.800 4"/>',
  find: '<path d="M14 3H6a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h5"/><path d="M8 8h7"/><path d="M8 12h3"/><circle cx="16" cy="15.500" r="3.500"/><path d="m21 20.500-2.500-2.500"/>',
  desktop: '<rect x="3" y="4" width="18" height="12" rx="2"/><path d="M8 20h8"/><path d="M12 16v4"/>',
  textsize: '<path d="M3 18 8 6l5 12"/><path d="M4.700 14h6.600"/><path d="m14 18 3.500-8 3.500 8"/><path d="M15.200 15.500h4.600"/>',
  translate: '<path d="M3 6h10"/><path d="M8 4v2"/><path d="M11 6c-1 4-4 7-7 8.500"/><path d="M5.500 9c1 2.500 3 4.300 5.500 5.500"/><path d="m12 20 4.500-10L21 20"/><path d="M13.700 16.500h5.600"/>',
  print: '<path d="M7 8V3h10v5"/><rect x="3" y="8" width="18" height="9" rx="2"/><path d="M7 14h10v7H7z"/>',
  mic: '<rect x="9" y="3" width="6" height="11" rx="3"/><path d="M5 11a7 7 0 0 0 14 0"/><path d="M12 18v3"/>',
  check: '<path d="m5 12.500 4.500 4.500L19 7.500"/>',
  external: '<path d="M14 4h6v6"/><path d="M20 4 11 13"/><path d="M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5"/>',
  fill: '<path d="M18 18 7 7"/><path d="M7 15V7h8"/>',
  pause: '<path d="M8 5v14"/><path d="M16 5v14"/>',
  play: '<path d="M7 4.500v15l12-7.500z"/>',
  camera: '<path d="M4 7h3l2-3h6l2 3h3a1 1 0 0 1 1 1v11a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V8a1 1 0 0 1 1-1z"/><circle cx="12" cy="13" r="4"/>',
  place: '<path d="M12 21c4-4.500 7-7.800 7-11a7 7 0 0 0-14 0c0 3.200 3 6.500 7 11z"/><circle cx="12" cy="10" r="2.500"/>',
  brush: '<path d="M12 3a9 9 0 1 0 0 18c1.500 0 2-1 2-2 0-1.500-1-1.800-1-3 0-1 .8-2 2-2h2.500A3.500 3.500 0 0 0 21 10.500C21 6 17 3 12 3z"/><path d="M7.500 11v.01"/><path d="M10.500 7.500v.01"/><path d="M15 7.500v.01"/>',
  key: '<circle cx="8" cy="15.500" r="4.500"/><path d="M11.300 12.300 20 3.500"/><path d="m16 7.500 3 3"/>',
  note: '<path d="M5 3h14v12l-6 6H5z"/><path d="M13 21v-6h6"/><path d="M8.500 8h7"/><path d="M8.500 12h4"/>',
  clock: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5.500l3.500 2"/>',
  wand: '<path d="M4 20 14.500 9.500"/><path d="M17 3v5"/><path d="M14.500 5.500h5"/><path d="M19.500 12v3"/><path d="M18 13.500h3"/>',
  child: '<circle cx="12" cy="12" r="9"/><path d="M8.500 14.500c1.800 2.400 5.200 2.400 7 0"/><path d="M9 9.500v.01"/><path d="M15 9.500v.01"/>',
  eye: '<path d="M2.500 12c4-7.500 15-7.500 19 0-4 7.500-15 7.500-19 0z"/><circle cx="12" cy="12" r="3"/>',
  marker: '<path d="m9 14 8.500-10.500 3.500 3L12.500 17z"/><path d="M9 14l-2 4.500 5.500-1.500"/><path d="M4 21h16"/>',
  layers: '<path d="m12 3 9 5-9 5-9-5z"/><path d="m3 13 9 5 9-5"/>',
  tools: '<path d="M4 7h10"/><circle cx="17" cy="7" r="3"/><path d="M20 17H10"/><circle cx="7" cy="17" r="3"/>',
  cloud: '<path d="M7 18a4.500 4.500 0 0 1-.500-9 6 6 0 0 1 11.500 1.500A3.800 3.800 0 0 1 17.500 18z"/>',
  info: '<circle cx="12" cy="12" r="9"/><path d="M12 11v5"/><path d="M12 8v.01"/>',
};
const attr = (s, n) => Number((s.match(new RegExp(`\\b${n}="([^"]+)"`)) || [])[1] || 0);
function toPaths(svg) {
  const list = [];
  for (const m of svg.matchAll(/<(path|circle|rect)\b([^>]*)\/>/g)) {
    const a = m[2];
    if (m[1] === 'path') list.push(a.match(/\bd="([^"]+)"/)[1]);
    else if (m[1] === 'circle') {
      const [x, y, r] = [attr(a, 'cx'), attr(a, 'cy'), attr(a, 'r')];
      list.push(`M${x - r},${y} a${r},${r} 0 1 0 ${2 * r},0 a${r},${r} 0 1 0 ${-2 * r},0z`);
    } else {
      const [x, y, w, h, r] = ['x', 'y', 'width', 'height', 'rx'].map((n) => attr(a, n));
      list.push(`M${x + r},${y} h${w - 2 * r} a${r},${r} 0 0 1 ${r},${r} v${h - 2 * r} a${r},${r} 0 0 1 ${-r},${r} h${-(w - 2 * r)} a${r},${r} 0 0 1 ${-r},${-r} v${-(h - 2 * r)} a${r},${r} 0 0 1 ${r},${-r}z`);
    }
  }
  return list;
}
// Only the ones the app uses.
const names = ['back', 'forward', 'reload', 'close', 'home', 'plus', 'menu', 'star', 'shield', 'download', 'lock', 'warn', 'search', 'globe', 'history', 'book', 'reader', 'moon', 'settings', 'volume', 'up', 'down', 'folder', 'incognito', 'trash', 'edit', 'copy', 'sparkle', 'qr', ...Object.keys(extra)];
for (const n of names) {
  const body = toPaths(extra[n] || desktop[n])
    .map((d) => `    <path android:pathData="${d}" android:strokeColor="#fff" android:strokeWidth="${n === 'more' ? 2.8 : 1.8}" android:strokeLineCap="round" android:strokeLineJoin="round"/>`).join('\n');
  fs.writeFileSync(path.join(out, `ic_${n}.xml`), `<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">\n${body}\n</vector>\n`);
}
console.log(names.length, 'icons');
