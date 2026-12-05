// Direct resize / rotate on the loaded file. The picture shown here IS the file the browser camera uses:
// every change is sent to the app straight away (no editor, no Save).
(() => {
  'use strict';
  const $ = (id) => document.getElementById(id);
  const E = window.VcamEditor;
  const cv = $('cv'), ctx = cv.getContext('2d'), screen = $('screen');
  const ui = { box: $('adjust'), size: $('size'), sizeV: $('sizeV'), angle: $('angle'), angleV: $('angleV'), ratios: $('ratios'), info: $('info') };
  const native = () => (typeof VcamNative !== 'undefined' ? VcamNative : null);

  let opts = { mirror: false, fit: 'cover' };
  let adj = null, raf = 0, writeTimer = 0, token = 0;

  function stop() { cancelAnimationFrame(raf); if (adj && adj.media && adj.media.pause) adj.media.pause(); adj = null; }

  function draw() {
    if (!adj) return;
    if (adj.sw) {
      const box = screen.getBoundingClientRect(), dpr = window.devicePixelRatio || 1;
      const W = Math.max(2, Math.round(box.width * dpr)), H = Math.max(2, Math.round(box.height * dpr));
      if (cv.width !== W || cv.height !== H) { cv.width = W; cv.height = H; }
      ctx.fillStyle = '#000'; ctx.fillRect(0, 0, W, H);
      const asp = E.outAspect(adj.sw, adj.sh, adj.edit);
      let w = W, h = H;
      if (asp) { if (W / H > asp) w = H * asp; else h = W / asp; }
      adj.shown = { w: w / dpr, h: h / dpr };
      E.drawEdit(ctx, adj.media, adj.sw, adj.sh, adj.edit, (W - w) / 2, (H - h) / 2, w, h, opts.fit);
    }
    if (adj.type === 'video') raf = requestAnimationFrame(draw);
  }
  const redraw = () => { if (adj && adj.type !== 'video') draw(); };

  function relayout() {
    adj.L = E.layout(adj.v, adj.sw, adj.sh);
    adj.edit = E.buildEdit(adj.v, adj.L);
  }

  function emit(final) {
    clearTimeout(writeTimer);
    const send = () => { if (adj && native()) native().onEdit(adj.id, adj.edit ? JSON.stringify(adj.edit) : ''); };
    if (final) send(); else writeTimer = setTimeout(send, 70);
  }

  function change(fn, final) {
    if (!adj || !adj.v) return;
    fn(adj.v); relayout(); redraw(); sync(); emit(final);
  }

  function sync() {
    const on = !!(adj && adj.v);
    ui.box.classList.toggle('off', !on);
    $('empty').style.display = on || (adj && !adj.sw) ? 'none' : 'flex';
    if (!on) { ui.info.textContent = ''; return; }
    const v = adj.v;
    ui.size.value = Math.round(v.s * 100); ui.sizeV.textContent = Math.round(v.s * 100) + '%';
    ui.angle.value = v.angle; ui.angleV.textContent = (+v.angle).toFixed(1).replace(/\.0$/, '') + '°';
    const key = v.rv ? (E.snapRatio(v.rv) || 'site') : 'free';
    ui.ratios.querySelectorAll('button').forEach((b) => b.classList.toggle('on', b.dataset.r === key));
    ui.info.textContent = adj.edit ? 'Adjusted' : 'Original';
  }

  function show(item) {
    const t = ++token;
    stop();
    if (!item) { screen.querySelector('#empty').style.display = 'flex'; ctx.clearRect(0, 0, cv.width, cv.height); sync(); return; }
    const isVideo = item.type === 'video';
    const media = isVideo ? document.createElement('video') : new Image();
    const a = { id: item.id, type: item.type, media, sw: 0, sh: 0, v: null, L: null, edit: item.edit || null, shown: null };
    adj = a;
    const start = () => {
      if (t !== token) return;
      a.sw = media.videoWidth || media.naturalWidth; a.sh = media.videoHeight || media.naturalHeight;
      if (!a.sw || !a.sh) return;
      a.v = E.viewFromEdit(a.edit, a.sw, a.sh);
      relayout(); draw(); sync();
    };
    if (isVideo) {
      media.muted = true; media.loop = true; media.playsInline = true;
      media.onloadeddata = () => { media.play().catch(() => {}); start(); };
    } else media.onload = start;
    media.src = item.url;
    sync();
  }

  function options(o) { opts = Object.assign(opts, o); screen.classList.toggle('mirror', !!opts.mirror); redraw(); }

  // buttons and sliders
  $('rotR').onclick = () => change((v) => { v.rot = (v.rot + 90) % 360; const x = v.cx; v.cx = 1 - v.cy; v.cy = x; }, true);
  $('rotL').onclick = () => change((v) => { v.rot = (v.rot + 270) % 360; const x = v.cx; v.cx = v.cy; v.cy = 1 - x; }, true);
  $('flipH').onclick = () => change((v) => { v.fx = !v.fx; }, true);
  $('flipV').onclick = () => change((v) => { v.fy = !v.fy; }, true);
  $('reset').onclick = () => change((v) => { v.rot = 0; v.angle = 0; v.fx = false; v.fy = false; v.rv = 0; v.s = 1; v.cx = 0.5; v.cy = 0.5; }, true);
  ui.size.oninput = () => change((v) => { v.s = +ui.size.value / 100; });
  ui.size.onchange = () => emit(true);
  ui.angle.oninput = () => change((v) => { v.angle = +ui.angle.value; });
  ui.angle.onchange = () => emit(true);
  ui.angle.ondblclick = () => change((v) => { v.angle = 0; }, true);
  ui.ratios.onclick = (e) => {
    const b = e.target.closest('button'); if (!b) return;
    change((v) => { v.rv = b.dataset.r === 'free' ? 0 : (E.RATIOS[b.dataset.r] || 0); v.cx = 0.5; v.cy = 0.5; }, true);
  };

  // touch / mouse: one pointer moves the picture, two pointers pinch to resize, wheel resizes
  const ptrs = new Map();
  let start = null;
  const dist = () => { const p = [...ptrs.values()]; return Math.hypot(p[0].x - p[1].x, p[0].y - p[1].y); };
  screen.addEventListener('pointerdown', (e) => {
    if (!adj || !adj.v) return;
    screen.setPointerCapture(e.pointerId);
    ptrs.set(e.pointerId, { x: e.clientX, y: e.clientY });
    start = { x: e.clientX, y: e.clientY, cx: adj.v.cx, cy: adj.v.cy, d: ptrs.size === 2 ? dist() : 0, s: adj.v.s };
    e.preventDefault();
  });
  screen.addEventListener('pointermove', (e) => {
    if (!ptrs.has(e.pointerId) || !adj || !adj.v || !adj.shown) return;
    ptrs.set(e.pointerId, { x: e.clientX, y: e.clientY });
    if (ptrs.size >= 2) {
      if (!start.d) { start.d = dist(); start.s = adj.v.s; return; }
      change((v) => { v.s = Math.min(4, Math.max(1, start.s * dist() / start.d)); });
      return;
    }
    if (start.d) { start = { x: e.clientX, y: e.clientY, cx: adj.v.cx, cy: adj.v.cy, d: 0, s: adj.v.s }; return; }
    const L = adj.L, win = E.windowSize(L, adj.v.s), k = adj.shown.w / win.w, sign = opts.mirror ? -1 : 1;
    change((v) => E.placeWindow(L, v, start.cx * L.BW - (sign * (e.clientX - start.x)) / k, start.cy * L.BH - (e.clientY - start.y) / k));
  });
  const up = (e) => {
    if (!ptrs.delete(e.pointerId)) return;
    if (adj && adj.v) {
      const rem = [...ptrs.values()][0];
      start = { x: rem ? rem.x : 0, y: rem ? rem.y : 0, cx: adj.v.cx, cy: adj.v.cy, d: 0, s: adj.v.s };
      emit(true);
    }
  };
  screen.addEventListener('pointerup', up);
  screen.addEventListener('pointercancel', up);
  screen.addEventListener('wheel', (e) => {
    if (!adj || !adj.v) return;
    e.preventDefault();
    change((v) => { v.s = Math.min(4, Math.max(1, v.s * Math.exp(-e.deltaY * 0.0015))); });
  }, { passive: false });

  window.preview = { show, options };
  window.addEventListener('load', () => { if (native()) native().previewReady(); });
})();
