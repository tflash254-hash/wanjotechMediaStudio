// Direct resize / rotate on the loaded file. The picture shown here IS the file the browser camera uses:
// every change is sent to the app straight away (no editor, no Save).
(() => {
  'use strict';
  const $ = (id) => document.getElementById(id);
  const E = window.VcamEditor;
  const cv = $('cv'), ctx = cv.getContext('2d'), screen = $('screen');
  const ui = { box: $('adjust'), size: $('size'), sizeV: $('sizeV'), angle: $('angle'), angleV: $('angleV'), ratios: $('ratios'), info: $('info') };
  const native = () => (typeof VcamNative !== 'undefined' ? VcamNative : null);

  const compact = /compact/.test(location.search);
  if (compact) document.body.classList.add('compact');
  const clampN = (v, lo, hi) => Math.min(hi, Math.max(lo, v));
  let opts = { mirror: false, fit: 'cover', frame: 0 };
  let adj = null, raf = 0, writeTimer = 0, token = 0;
  // Keep the selected local preview across Activity/WebView pause and resume.
  let lastItem = null;
  const PREVIEW_KEY = 'watec.preview.lastItem.v1';
  function rememberItem(item) {
    lastItem = item || null;
    try {
      if (item) sessionStorage.setItem(PREVIEW_KEY, JSON.stringify(item));
      else sessionStorage.removeItem(PREVIEW_KEY);
    } catch (_) { /* storage may be unavailable */ }
  }
  function recalledItem() {
    if (lastItem) return lastItem;
    try {
      const raw = sessionStorage.getItem(PREVIEW_KEY);
      if (raw) lastItem = JSON.parse(raw);
    } catch (_) { /* ignore invalid or unavailable storage */ }
    return lastItem;
  }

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
    if (opts.frame) adj.v.rv = opts.frame;          // match the website's camera frame exactly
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
    ui.ratios.classList.toggle('locked', !!opts.frame);
    ui.info.textContent = adj.edit ? 'Adjusted' : 'Original';
  }

  function show(item) {
    rememberItem(item);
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
      media.muted = true; media.loop = true; media.playsInline = true; media.preload = 'auto';
      media.onloadeddata = () => { start(); media.play().catch(() => {}); };
      media.oncanplay = () => { if (t === token && !a.sw) start(); };
      media.onerror = () => { if (t === token) { a.sw = 0; a.sh = 0; sync(); } };
    } else { media.onload = start; media.onerror = () => { if (t === token) sync(); }; }
    media.src = item.url;
    sync();
  }

  function options(o) { opts = Object.assign(opts, o); screen.classList.toggle('mirror', !!opts.mirror); redraw(); }

  // Make the picture exactly the shape of the website's camera box (0 = free shape).
  function frame(r) {
    r = +r || 0;
    if (Math.abs(r - opts.frame) < 0.005) return;
    opts.frame = r;
    if (!adj || !adj.v) return;
    if (r) { adj.v.rv = r; adj.v.cx = 0.5; adj.v.cy = 0.5; } else adj.v.rv = 0;
    relayout(); redraw(); sync();
  }

  // Add a rotation in degrees: whole turns go to 90-degree steps, the rest to the fine angle (-45..45).
  function addAngle(v, deg) {
    const t = v.rot + v.angle + deg, r = Math.round(t / 90) * 90;
    v.rot = ((r % 360) + 360) % 360;
    v.angle = Math.round((t - r) * 10) / 10;
  }

  // Touch gestures from over the website (done natively): move as a fraction of the screen, scale, twist.
  function gesture(fx, fy, scale, angle) {
    if (!adj || !adj.v) return;
    if ((scale && scale !== 1) || angle) change((v) => { if (scale) v.s = clampN(v.s * scale, 1, 4); if (angle) addAngle(v, angle); });
    if (fx || fy) {
      const L = adj.L, win = E.windowSize(L, adj.v.s), sign = opts.mirror ? -1 : 1;
      change((v) => E.placeWindow(L, v, v.cx * L.BW - sign * fx * win.w, v.cy * L.BH - fy * win.h));
    }
  }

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
    if (opts.frame) return;
    change((v) => { v.rv = b.dataset.r === 'free' ? 0 : (E.RATIOS[b.dataset.r] || 0); v.cx = 0.5; v.cy = 0.5; }, true);
  };

  $('mL').onclick = () => $('rotL').onclick();
  $('mR').onclick = () => $('rotR').onclick();
  $('mReset').onclick = () => $('reset').onclick();

  // touch / mouse: one pointer moves the picture, two pointers pinch to resize, wheel resizes
  const ptrs = new Map();
  let start = null;
  const dist = () => { const p = [...ptrs.values()]; return Math.hypot(p[0].x - p[1].x, p[0].y - p[1].y); };
  const ang = () => { const p = [...ptrs.values()]; return Math.atan2(p[1].y - p[0].y, p[1].x - p[0].x); };
  screen.addEventListener('pointerdown', (e) => {
    if (!adj || !adj.v || e.target.closest('#mini')) return;
    screen.setPointerCapture(e.pointerId);
    ptrs.set(e.pointerId, { x: e.clientX, y: e.clientY });
    start = { x: e.clientX, y: e.clientY, cx: adj.v.cx, cy: adj.v.cy, d: ptrs.size === 2 ? dist() : 0, s: adj.v.s, a: ptrs.size === 2 ? ang() : 0 };
    e.preventDefault();
  });
  screen.addEventListener('pointermove', (e) => {
    if (!ptrs.has(e.pointerId) || !adj || !adj.v || !adj.shown) return;
    ptrs.set(e.pointerId, { x: e.clientX, y: e.clientY });
    if (ptrs.size >= 2) {
      if (!start.d) { start.d = dist(); start.s = adj.v.s; start.a = ang(); return; }
      let da = ((ang() - start.a) * 180) / Math.PI;
      if (da > 180) da -= 360; if (da < -180) da += 360;
      start.a = ang();
      change((v) => { v.s = Math.min(4, Math.max(1, start.s * dist() / start.d)); if (Math.abs(da) > 0.2) addAngle(v, da); });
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

  // Buttons of the floating box in the browser call these.
  const press = (id) => () => { const b = $(id); if (b && b.onclick) b.onclick(); };
  window.preview = {
    show, options, frame, gesture,
    rotate: (dir) => (dir > 0 ? press('rotR') : press('rotL'))(),
    flip: (axis) => (axis === 'y' ? press('flipV') : press('flipH'))(),
    reset: press('reset'),
    zoom: (f) => change((v) => { v.s = clampN(v.s * f, 1, 4); }, true)
  };
  // Redraw whenever the picture area changes size (the floating box is created hidden and resized later).
  if (window.ResizeObserver) new ResizeObserver(() => { if (adj) redraw(); }).observe(screen);
  window.addEventListener('resize', () => { if (adj) redraw(); });

  // Android may pause the WebView or its media decoder when Home/Back is used.
  // Re-open the same selected item and repaint when this preview becomes active again.
  let resumeTimer = 0;
  function resumePreview() {
    clearTimeout(resumeTimer);
    resumeTimer = setTimeout(() => {
      const item = recalledItem();
      if (!item) return;
      if (!adj || !adj.media || (adj.type === 'video' && (adj.media.ended || adj.media.error || !adj.sw))) {
        show(item);
        return;
      }
      if (adj.type === 'video') {
        if (adj.media.readyState < 2) { show(item); return; }
        adj.media.play().catch(() => { show(item); });
      }
      requestAnimationFrame(() => { if (adj) draw(); });
    }, 120);
  }
  window.addEventListener('pageshow', resumePreview);
  window.addEventListener('focus', resumePreview);
  document.addEventListener('visibilitychange', () => { if (!document.hidden) resumePreview(); });
  window.addEventListener('load', () => {
    if (native()) native().previewReady();
    // Allow the native bridge a moment to send its current selection first.
    setTimeout(() => { if (!adj && recalledItem()) resumePreview(); }, 350);
  });
})();
