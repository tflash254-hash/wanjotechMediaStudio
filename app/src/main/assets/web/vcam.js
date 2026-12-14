// Watec VCamPro: virtual camera for the in-app browser.
// Injected into every page (and frame) opened in the app's browser before the page's own scripts run.
// It replaces navigator.mediaDevices.getUserMedia() for video with a <canvas> that draws the loaded
// photo / video (with the resize / rotate adjustments), exposed as an ordinary camera video track.
// The cameras are openly named "Watec VCamPro (front)" and "Watec VCamPro (back)".
// The real microphone is still used for audio.
(() => {
  'use strict';
  if (typeof VcamNative === 'undefined') return;                       // not the Watec browser
  if (typeof MediaDevices === 'undefined' || !navigator.mediaDevices) return; // insecure (http) page: no camera API
  try { if (VcamNative.plain && VcamNative.plain()) return; } catch (_) { /* older app */ }   // plain browsing: leave the page completely alone
  if (window.__wjVcam) return;
  Object.defineProperty(window, '__wjVcam', { value: true });

  const NAME = 'Watec VCamPro';
  let P = (() => {
    if (window.__WJ_PROFILE && typeof window.__WJ_PROFILE === 'object') return window.__WJ_PROFILE;
    try { if (VcamNative.profileJson) return JSON.parse(VcamNative.profileJson()); } catch (_) {}
    return {};
  })();
  let P_FACING = P.facing || 'environment';
  let P_W = P.pixelWidth || 4032;
  let P_H = P.pixelHeight || 3024;
  let P_FPS = Math.min(P.fpsMax || 30, 30);
  function syncProfile() {
    try {
      if (VcamNative.profileJson) {
        const next = JSON.parse(VcamNative.profileJson());
        if (next && typeof next === 'object') {
          P = next;
          P_FACING = P.facing || 'environment';
          P_W = P.pixelWidth || 4032;
          P_H = P.pixelHeight || 3024;
          P_FPS = Math.min(P.fpsMax || 30, 30);
        }
      }
    } catch (_) {}
    if (P.brand) {
      try {
        Object.defineProperty(navigator, 'userAgentData', {
          configurable: true,
          get: () => ({ brands: [{ brand: P.brand, version: '131' }], platform: P.brand === 'apple' ? 'iOS' : 'Android', mobile: true })
        });
      } catch (_) {}
    }
  }
  syncProfile();
  const labelOf = (facing) => {
    if (P.label && facing === P_FACING) return P.label;
    return facing === 'environment' ? 'camera2 0, facing back' : 'camera2 1, facing front';
  };
  const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v));
  const even = (v) => Math.round(v / 2) * 2;

  // ---- state, read from the app --------------------------------------------------------------------
  const S = { enabled: false, mirror: false, fit: 'cover', loop: true, item: null, edit: null, nonce: 0,
    box: { show: true, level: 1 }, pin: false, touch: false, site: 0, match: true };
  // Pages are left completely untouched until the site asks for the camera (or the preview is pinned with the eye
  // button). Only then are timers, listeners and the floating preview started.
  const starters = [];
  let active = false, usedCam = false;
  function activate() {
    if (active) return;
    active = true; lastRev = -1;
    starters.forEach((f) => { try { f(); } catch (_) { /* ignore */ } });
  }
  let localUntil = 0;                                    // while the user is adjusting here, ignore the app's older copy of the edit
  let lastRev = -1;
  function cleanEdit(e) {
    if (!e || typeof e !== 'object') return null;
    const n = (v, d) => (typeof v === 'number' && isFinite(v) ? v : d);
    const out = {
      rot: (((Math.round(n(e.rot, 0) / 90) * 90) % 360) + 360) % 360,
      angle: clamp(n(e.angle, 0), -45, 45), zoom: clamp(n(e.zoom, 1), 1, 4),
      fx: !!e.fx, fy: !!e.fy, crop: null
    };
    if (e.view && typeof e.view === 'object') out.view = e.view;
    if (e.off && typeof e.off === 'object') out.off = { x: clamp(n(e.off.x, 0), -2, 2), y: clamp(n(e.off.y, 0), -2, 2), z: clamp(n(e.off.z, 1), 0.2, 4) };
    if (e.crop && typeof e.crop === 'object') {
      const x = clamp(n(e.crop.x, 0), 0, 0.99), y = clamp(n(e.crop.y, 0), 0, 0.99);
      out.crop = { x, y, w: clamp(n(e.crop.w, 1), 0.01, 1 - x), h: clamp(n(e.crop.h, 1), 0.01, 1 - y) };
    }
    return out;
  }
  // Cheap check first: the app bumps a counter whenever anything changes, so the JSON is only
  // fetched and parsed when it really changed.
  function readState() {
    let rev;
    try { rev = VcamNative.rev(); } catch (_) { return; }
    if (rev === lastRev) return;
    lastRev = rev;
    syncProfile();
    let d;
    try { d = JSON.parse(VcamNative.state()); } catch (_) { return; }
    S.enabled = !!d.enabled;
    S.mirror = !!d.mirror;
    S.fit = d.fit === 'contain' ? 'contain' : 'cover';
    S.loop = d.loop !== false;
    if (Date.now() >= localUntil) S.edit = cleanEdit(d.edit);
    S.box = { show: !d.box || d.box.show !== false, level: clamp((d.box && d.box.level) | 0, 0, 2) };
    S.touch = !!d.touch;
    S.pin = !!d.pin;
    S.site = +d.site > 0 ? +d.site : 0;
    S.match = d.match !== false;
    const nonce = d.nonce || 0;
    const force = nonce !== S.nonce;                       // "Refresh" in the app: reload the file
    S.nonce = nonce;
    if (active) { setItem(d.enabled && d.item ? d.item : null, force); syncUI(); }
  }

  // ---- current photo / video -------------------------------------------------------------------------
  let source = null;   // { kind: 'image' | 'bitmap' | 'video', el }
  let currentId = null;
  let currentItem = null;
  let loadToken = 0;
  let retries = 0;
  let everShown = false;

  function dispose(src) {
    if (!src) return;
    if (src.kind === 'video') {
      try { src.el.pause(); src.el.removeAttribute('src'); src.el.load(); } catch (_) { /* ignore */ }
    } else if (src.kind === 'bitmap') {
      try { src.el.close(); } catch (_) { /* ignore */ }
    }
  }
  function setItem(item, force) {
    if (!item) { loadToken++; dispose(source); source = null; currentId = null; currentItem = null; return; }
    if (item.id === currentId && !force) { if (source && source.kind === 'video') source.el.loop = S.loop; return; }
    currentId = item.id;
    currentItem = item;
    retries = 0;
    load(item);
  }
  const bust = (url, token) => (/^https?:/.test(url) ? url + '?r=' + token : url);
  let srcVer = 0;
  const paintSig = (extra) => srcVer + '|' + currentId + '|' + (S.edit ? JSON.stringify(S.edit) : '') + '|' + S.mirror + S.fit + '|' + (extra || '');
  function load(item) {
    const token = ++loadToken;
    const commit = (next) => {
      if (token !== loadToken) { dispose(next); return; }
      const old = source; source = next; dispose(old);   // keep the old picture until the new one is ready
      everShown = true; srcVer++;
    };
    // Many sites (Facebook, Instagram, TikTok, WhatsApp...) forbid loading pictures from other addresses, which
    // left the preview and the camera black. The file is therefore handed over directly by the app when possible.
    let bytes = null;
    const fromApp = () => {
      if (bytes) return bytes;
      try {
        const b64 = VcamNative.media(item.id);
        if (!b64) return null;
        const bin = atob(b64), u8 = new Uint8Array(bin.length);
        for (let i = 0; i < bin.length; i++) u8[i] = bin.charCodeAt(i);
        bytes = u8;
      } catch (_) { bytes = null; }
      return bytes;
    };
    if (item.type !== 'video' && typeof createImageBitmap === 'function') {
      const u8 = fromApp();
      if (u8) {
        createImageBitmap(new Blob([u8])).then(async (bmp0) => {
          let bmp = bmp0;
          const big = Math.max(bmp0.width, bmp0.height);
          if (big > 2400) {
            try { bmp = await createImageBitmap(bmp0, { resizeWidth: Math.round(bmp0.width * 2400 / big), resizeHeight: Math.round(bmp0.height * 2400 / big), resizeQuality: 'high' }); bmp0.close(); } catch (_) { bmp = bmp0; }
          }
          commit({ kind: 'bitmap', el: bmp });
        }).catch(() => loadByAddress(item, token, commit));
        return;
      }
    }
    if (item.type === 'video') {
      const u8 = fromApp();
      if (u8) {
        const v = document.createElement('video');
        v.muted = true; v.playsInline = true; v.loop = S.loop; v.preload = 'auto';
        v.onloadeddata = () => { v.play().catch(() => {}); commit({ kind: 'video', el: v }); };
        v.onerror = () => loadByAddress(item, token, commit);        // the page may forbid blob videos: use the address
        v.src = URL.createObjectURL(new Blob([u8], { type: 'video/mp4' }));
        return;
      }
    }
    loadByAddress(item, token, commit);
  }
  function loadByAddress(item, token, commit) {
    if (item.type === 'video') {
      const v = document.createElement('video');
      v.crossOrigin = 'anonymous';
      v.muted = true; v.playsInline = true; v.loop = S.loop; v.preload = 'auto';
      v.onloadeddata = () => { v.play().catch(() => {}); commit({ kind: 'video', el: v }); };
      v.onerror = () => { if (token === loadToken) setTimeout(() => retry(item, token), 800); };
      v.src = bust(item.url, token);
    } else {
      const img = new Image();
      img.crossOrigin = 'anonymous';
      img.decoding = 'async';
      img.onload = async () => {
        const big = Math.max(img.naturalWidth, img.naturalHeight);
        if (big > 2400 && typeof createImageBitmap === 'function') {      // big photos: shrink once, draw fast forever
          try {
            const k = 2400 / big;
            const bmp = await createImageBitmap(img, { resizeWidth: Math.round(img.naturalWidth * k), resizeHeight: Math.round(img.naturalHeight * k), resizeQuality: 'high' });
            commit({ kind: 'bitmap', el: bmp });
            return;
          } catch (_) { /* fall back to the full-size image */ }
        }
        commit({ kind: 'image', el: img });
      };
      img.onerror = () => { if (token === loadToken) setTimeout(() => retry(item, token), 800); };
      img.src = bust(item.url, token);
    }
  }
  function retry(item, token) {
    if (token !== loadToken || retries >= 6) return;
    retries++;
    load(item);
  }

  function srcSize() {
    const el = source && source.el;
    if (!el) return null;
    let sw, sh, ok;
    if (source.kind === 'video') { ok = el.readyState >= 2; sw = el.videoWidth; sh = el.videoHeight; }
    else if (source.kind === 'bitmap') { ok = true; sw = el.width; sh = el.height; }
    else { ok = el.complete && el.naturalWidth > 0; sw = el.naturalWidth; sh = el.naturalHeight; }
    return ok && sw && sh ? { sw, sh } : null;
  }

  // ---- self-repair: notice a black picture that should not be black, and rebuild it ----------------------
  const HEAL = { canvas: 0, video: 0, swap: 0 };
  let pctx = null;
  function luma(el) {
    try {
      if (!pctx) { const probe = document.createElement('canvas'); probe.width = 8; probe.height = 8; pctx = probe.getContext('2d', { willReadFrequently: true }); }
      pctx.drawImage(el, 0, 0, 8, 8);
      const d = pctx.getImageData(0, 0, 8, 8).data;
      let t = 0;
      for (let i = 0; i < d.length; i += 4) t += d[i] + d[i + 1] + d[i + 2];
      return t / 192;
    } catch (_) { return -1; }
  }
  let sbAt = 0, sbVal = false;
  const sourceBright = () => {
    const now = Date.now();
    if (now - sbAt > 3000) { sbAt = now; sbVal = !!(source && srcSize() && luma(source.el) > 10); }
    return sbVal;
  };
  // A canvas that shows black although the file is bright: give it a fresh drawing surface.
  function healCanvas(cv, redraw) {
    const l = luma(cv);
    if (l >= 0 && l < 2 && (sbAt = 0, sourceBright())) {
      HEAL.canvas++;
      const w = cv.width, h = cv.height;
      cv.width = 1; cv.width = w; cv.height = h;
      redraw();
      return true;
    }
    return false;
  }

  // Watchdog: if the picture ever goes missing, or a site's camera video stalls, bring it back by itself.
  const framers = new Set();
  const streamMake = new WeakMap();   // stream -> function that builds an identical fresh one       // every running camera stream's frame function
  const pausedBefore = new WeakSet();
  const seen = new WeakMap();
  const ourVideos = () => {
    const out = [];
    document.querySelectorAll('video').forEach((v) => {
      const so = v.srcObject;
      if (so && so.getVideoTracks && so.getVideoTracks().some((t) => ours.has(t) && t.readyState === 'live')) out.push(v);
    });
    return out;
  };
  function wakeVideos(resume) {
    ourVideos().forEach((v) => {
      if (resume && v.paused && !v.ended && !pausedBefore.has(v)) v.play().catch(() => {});
      const rec = seen.get(v) || { t: -1, n: 0 };
      if (!document.hidden && !v.paused && v.currentTime === rec.t) rec.n++; else rec.n = 0;
      rec.t = v.currentTime;
      seen.set(v, rec);
      // The site's video shows black although our picture is bright: re-attach, then swap in a fresh stream.
      if (!document.hidden && v.videoWidth > 0 && !v.paused && sourceBright()) {
        const vl = luma(v);
        if (vl >= 0 && vl < 2) rec.b = (rec.b || 0) + 1; else rec.b = 0;
      } else rec.b = 0;
      if (rec.b === 2 || rec.b === 4) {
        const so0 = v.srcObject;
        HEAL.video++;
        try {
          if (rec.b === 4 && streamMake.has(so0)) { HEAL.swap++; v.srcObject = streamMake.get(so0)(); }
          else { v.srcObject = null; v.srcObject = so0; }
          v.play().catch(() => {});
        } catch (_) { /* ignore */ }
      }
      if (rec.n >= 2) {                               // playing but not moving: re-attach the stream
        rec.n = 0;
        const so = v.srcObject;
        try { v.srcObject = null; v.srcObject = so; v.play().catch(() => {}); } catch (_) { /* ignore */ }
      }
    });
  }
  // Redraw everything now and restart anything that stopped while the page was hidden.
  function kick() {
    if (!active) return;
    lastRev = -1; readState();
    if (S.enabled && currentItem) { retries = 0; load(currentItem); }   // fetch the file again: the old picture may have been dropped
    if (source && source.kind === 'video') source.el.play().catch(() => {});
    framers.forEach((f) => { try { f(true); } catch (_) { /* ignore */ } });
    wakeVideos(true);
    syncUI();
  }
  Object.defineProperty(window, '__wjKick', { value: kick, enumerable: false });
  starters.push(() => setInterval(() => {
    if (!S.enabled || !currentItem) return;
    if (!source || !srcSize()) {
      if (source && source.kind === 'video' && !source.el.error) return;     // still buffering
      if (retries < 20) { retries++; load(currentItem); }
    } else if (source.kind === 'video' && source.el.paused) {
      source.el.play().catch(() => {});
    }
    wakeVideos(false);
  }, 1000));
  starters.push(() => {
    document.addEventListener('visibilitychange', () => {
      if (document.hidden) ourVideos().forEach((v) => { if (v.paused) pausedBefore.add(v); });
      else kick();
    });
    window.addEventListener('pageshow', kick);
    window.addEventListener('focus', kick);
  });

  const ours = new WeakSet();
  // ---- edit maths (same as the app's preview) --------------------------------------------------------
  function boxOf(sw, sh, e) {
    const th = (((e ? e.rot : 0) + (e ? e.angle : 0)) * Math.PI) / 180;
    const c = Math.abs(Math.cos(th)), s = Math.abs(Math.sin(th));
    return { th, BW: sw * c + sh * s, BH: sw * s + sh * c };
  }
  function cropPx(BW, BH, e) {
    const c = e && e.crop;
    return c ? { x: c.x * BW, y: c.y * BH, w: Math.max(1, c.w * BW), h: Math.max(1, c.h * BH) } : { x: 0, y: 0, w: BW, h: BH };
  }
  function zoomWindow(cr, zoom) {
    const z = zoom && zoom > 1 ? zoom : 1;
    if (z === 1) return cr;
    const w = cr.w / z, h = cr.h / z;
    return { x: cr.x + (cr.w - w) / 2, y: cr.y + (cr.h - h) / 2, w, h };
  }

  // The box the site shows the camera in. It is reported to the app so the floating preview box can
  // take exactly the same shape, and a square box gets a square picture.
  let siteRatio = 0;
  let reported = 0;
  function senseSite() {
    let best = null;
    document.querySelectorAll('video').forEach((v) => {
      const so = v.srcObject;
      if (!so || !so.getVideoTracks || !so.getVideoTracks().some((t) => ours.has(t))) return;
      const r = v.getBoundingClientRect();
      if (r.width < 48 || r.height < 48) return;
      if (!best || r.width * r.height > best.width * best.height) best = r;
    });
    if (best) {
      siteRatio = Math.round((best.width / best.height) * 100) / 100;
      if (Math.abs(siteRatio - reported) > 0.01) {
        reported = siteRatio;
        try { VcamNative.siteBox(best.width, best.height); } catch (_) { /* older app */ }
      }
    }
  }

  function drawPlaceholder(ctx, W, H) {
    const g = ctx.createLinearGradient(0, 0, W, H);
    g.addColorStop(0, '#1b2030'); g.addColorStop(1, '#0c0e14');
    ctx.fillStyle = g; ctx.fillRect(0, 0, W, H);
    ctx.fillStyle = '#8b93a7'; ctx.textAlign = 'center'; ctx.textBaseline = 'middle';
    ctx.font = '600 ' + Math.round(Math.min(H, W) * 0.06) + 'px system-ui, sans-serif';
    ctx.fillText(NAME, W / 2, H / 2 - H * 0.03);
    ctx.font = Math.round(Math.min(H, W) * 0.035) + 'px system-ui, sans-serif';
    ctx.fillText('Load a photo or video in the app', W / 2, H / 2 + H * 0.05);
  }

  // Shape of the website's camera box (0 = unknown or matching switched off).
  const frameRatio = () => (S.match ? (siteRatio || S.site || 0) : 0);

  function aspectFor(req) {
    const info = srcSize();
    if (info && S.edit && S.edit.crop) {
      const b = boxOf(info.sw, info.sh, S.edit);
      const c = cropPx(b.BW, b.BH, S.edit);
      return c.w / c.h;
    }
    return frameRatio() || req.ratio || req.w / req.h;
  }

  function paint(ctx, W, H) {
    const info = srcSize();
    if (!info) {
      // While a file is loading (or reloading) keep the last frame instead of flashing anything else.
      if (!currentItem) drawPlaceholder(ctx, W, H);
      else if (!everShown) { ctx.fillStyle = '#000'; ctx.fillRect(0, 0, W, H); }
      return;
    }
    ctx.fillStyle = '#000'; ctx.fillRect(0, 0, W, H);
    const e = S.edit, { sw, sh } = info;
    const { th, BW, BH } = boxOf(sw, sh, e);
    const cr = zoomWindow(cropPx(BW, BH, e), e && e.zoom);
    let dx = 0, dy = 0, dw = W, dh = H;
    if (!(e && e.crop)) {
      const scale = S.fit === 'contain' ? Math.min(W / cr.w, H / cr.h) : Math.max(W / cr.w, H / cr.h);
      dw = cr.w * scale; dh = cr.h * scale; dx = (W - dw) / 2; dy = (H - dh) / 2;
    }
    ctx.save();
    ctx.imageSmoothingQuality = 'low';
    if (e && e.off) {                                     // free move: slide / shrink the whole picture inside the frame
      ctx.translate(W / 2 + e.off.x * W, H / 2 + e.off.y * H);
      ctx.scale(e.off.z, e.off.z);
      ctx.translate(-W / 2, -H / 2);
    }
    if (S.mirror) { ctx.translate(W, 0); ctx.scale(-1, 1); }
    ctx.translate(dx, dy);
    ctx.scale(dw / cr.w, dh / cr.h);
    ctx.translate(-cr.x, -cr.y);
    ctx.translate(BW / 2, BH / 2);
    ctx.rotate(th);
    ctx.scale(e && e.fx ? -1 : 1, e && e.fy ? -1 : 1);
    ctx.drawImage(source.el, -sw / 2, -sh / 2);
    ctx.restore();
  }

  // ---- the virtual camera streams (front and back) ----------------------------------------------------
  function hash64(str) {
    let out = '';
    for (let r = 0; r < 8; r++) {
      let h = 0x811c9dc5 ^ (r * 0x9e3779b1);
      for (let i = 0; i < str.length; i++) { h ^= str.charCodeAt(i); h = Math.imul(h, 0x01000193); }
      h ^= h >>> 15; h = Math.imul(h, 0x85ebca6b); h ^= h >>> 13;
      out += (h >>> 0).toString(16).padStart(8, '0');
    }
    return out;
  }
  const deviceId = (facing) => (P.deviceId && facing === P_FACING)
    ? P.deviceId
    : hash64('watec-vcampro|' + facing + '|' + location.origin);
  const groupId = (facing) => (P.groupId && facing === P_FACING)
    ? P.groupId
    : hash64('watec-vcampro-group|' + facing + '|' + location.origin);

  function numOf(c) {
    if (typeof c === 'number') return c;
    if (c && typeof c === 'object') for (const k of ['exact', 'ideal', 'max', 'min']) if (typeof c[k] === 'number') return c[k];
    return undefined;
  }
  function strOf(c) {
    if (typeof c === 'string') return c;
    if (Array.isArray(c)) return strOf(c[0]);
    if (c && typeof c === 'object') return strOf(c.exact !== undefined ? c.exact : c.ideal);
    return undefined;
  }
  // Which camera did the page ask for? A chosen camera id wins, then facingMode. Default: front.
  function facingFrom(vc) {
    if (vc && typeof vc === 'object') {
      const id = strOf(vc.deviceId);
      if (id === deviceId('environment')) return 'environment';
      if (id === deviceId('user')) return 'user';
      const f = strOf(vc.facingMode);
      if (f === 'environment') return 'environment';
    }
    return 'user';
  }
  function pickSize(vc) {
    let w = 1280, h = 720, fps = 30, ratio = 0;
    if (vc && typeof vc === 'object') {
      const cw = numOf(vc.width), ch = numOf(vc.height), cf = numOf(vc.frameRate), ca = numOf(vc.aspectRatio);
      if (cw && ch) { w = cw; h = ch; }
      else if (cw) { w = cw; h = Math.round(cw * 9 / 16); }
      else if (ch) { h = ch; w = Math.round(ch * 16 / 9); }
      if (ca && ca > 0.1 && ca < 10) { ratio = ca; if (!cw) w = Math.round(h * ca); }
      if (cf) fps = clamp(Math.round(cf), 5, 60);
    }
    return { w: clamp(even(w), 160, 1920), h: clamp(even(h), 120, 1080), fps: Math.min(fps, 30), ratio };
  }
  const capabilities = (d, facing) => ({
    aspectRatio: { min: 0.001, max: 10 },
    deviceId: deviceId(facing),
    groupId: groupId(facing),
    facingMode: [facing],
    width: { min: 640, max: Math.max(d.w, P_W), step: 16 },
    height: { min: 480, max: Math.max(d.h, P_H), step: 16 },
    frameRate: { min: 1, max: Math.max(30, P_FPS), step: 1 },
    resizeMode: ['none', 'crop-and-scale'],
    focusMode: ['continuous', 'single-shot', 'manual'],
    whiteBalanceMode: ['continuous', 'manual'],
    exposureMode: ['continuous', 'manual'],
    zoom: { min: 1, max: P.maxDigitalZoom || 8, step: 0.1 },
    torch: P.flash ? [true, false] : [false]
  });
  function decorate(track, d, fps, facing) {
    ours.add(track);
    let curFps = fps, curZoom = 1;
    Object.defineProperty(track, 'label', { get: () => labelOf(facing), configurable: true });
    track.getSettings = () => ({
      aspectRatio: d.w / d.h, deviceId: deviceId(facing), facingMode: facing, frameRate: curFps,
      groupId: groupId(facing), height: d.h, resizeMode: 'none', width: d.w,
      whiteBalanceMode: 'continuous', exposureMode: 'continuous', focusMode: 'continuous', zoom: curZoom
    });
    track.getCapabilities = () => capabilities(d, facing);
    track.getConstraints = () => ({ deviceId: { exact: deviceId(facing) } });
    track.applyConstraints = (c) => {
      if (c && c.frameRate) curFps = (c.frameRate.exact || c.frameRate.ideal || curFps);
      if (c && c.zoom) curZoom = (c.zoom.exact || c.zoom.ideal || curZoom);
      return Promise.resolve();
    };
  }

  function createVirtualStream(vc) {
    const req = pickSize(vc);
    const facing = facingFrom(vc);
    const dims = { w: req.w, h: req.h };
    const canvas = document.createElement('canvas');
    canvas.width = dims.w; canvas.height = dims.h;
    const ctx = canvas.getContext('2d', { alpha: false, willReadFrequently: true });
    let tick = 0, track = null, manual = false, lastSig = '';
    const frame = (force) => {
      // A still photo is only redrawn when something changed (this keeps photo capture fast);
      // it still sends about 10 frames a second. Videos run at the requested rate.
      const still = source && source.kind !== 'video';
      if (!force && still && (tick++ % Math.max(1, Math.round(req.fps / 10))) !== 0) return;
      const asp = clamp(aspectFor(req), 0.25, 4);
      const h = req.h, w = clamp(even(h * asp), 160, 1920);
      if (w !== canvas.width || h !== canvas.height) { canvas.width = w; canvas.height = h; lastSig = ''; }
      dims.w = canvas.width; dims.h = canvas.height;
      const sig = paintSig(w + 'x' + h);
      if (force || !still || sig !== lastSig) { paint(ctx, canvas.width, canvas.height); lastSig = sig; }
      // Frames are pushed by hand, so the picture keeps flowing even when the screen is not repainting.
      if (manual && track) { try { track.requestFrame(); } catch (_) { /* ignore */ } }
    };
    frame(true);
    const stream = canvas.captureStream(0);
    track = stream.getVideoTracks()[0];
    manual = typeof track.requestFrame === 'function';
    if (!manual) { track.stop(); }
    const stream2 = manual ? stream : canvas.captureStream(req.fps);
    if (!manual) track = stream2.getVideoTracks()[0];
    if (manual) track.requestFrame();
    decorate(track, dims, req.fps, facing);
    framers.add(frame);
    const timer = setInterval(frame, Math.round(1000 / req.fps));
    let sn = 0;
    const sensor = setInterval(() => { senseSite(); if (++sn % 8 === 0) healCanvas(canvas, () => { lastSig = ''; frame(true); }); }, 500);
    if (req.ratio && !siteRatio) { try { VcamNative.siteBox(req.ratio * 100, 100); } catch (_) { /* ignore */ } }
    let finished = false;
    const finish = () => { if (finished) return; finished = true; clearInterval(timer); clearInterval(sensor); framers.delete(frame); };
    const origStop = track.stop;
    track.stop = function () { origStop.call(track); finish(); };
    track.addEventListener('ended', finish);
    const origClone = track.clone;
    track.clone = function () { const c = origClone.call(track); decorate(c, dims, req.fps, facing); return c; };
    streamMake.set(stream2, () => createVirtualStream(vc));
    return stream2;
  }

  // ---- overriding the browser APIs -------------------------------------------------------------------
  const proto = MediaDevices.prototype;
  const origGUM = proto.getUserMedia;
  const origEnumerate = proto.enumerateDevices;

  function ready() {
    return !S.enabled || !currentId || (source && srcSize() && true);
  }
  function wait(cond, ms) {
    return new Promise((resolve) => {
      const t0 = Date.now();
      const tick = () => { readState(); if (cond() || Date.now() - t0 > ms) resolve(); else setTimeout(tick, 40); };
      tick();
    });
  }

  async function getUserMedia(constraints) {
    readState();
    if (!constraints || !constraints.video || !S.enabled) return origGUM.call(this, constraints);
    usedCam = true; activate(); syncUI();
    await wait(ready, 6000);
    let audioTracks = [];
    if (constraints.audio) {                       // the virtual camera has no sound: use the real microphone
      const a = await origGUM.call(this, { audio: constraints.audio });
      audioTracks = a.getAudioTracks();
    }
    const video = createVirtualStream(constraints.video);
    return new MediaStream([...video.getVideoTracks(), ...audioTracks]);
  }

  function fakeDevice(facing) {
    const base = typeof InputDeviceInfo !== 'undefined' ? InputDeviceInfo.prototype : MediaDeviceInfo.prototype;
    const dev = Object.create(base);
    const id = deviceId(facing), gid = groupId(facing), label = labelOf(facing);
    const own = (value) => ({ value, enumerable: true });
    Object.defineProperties(dev, {
      deviceId: own(id), kind: own('videoinput'), label: own(label), groupId: own(gid),
      toJSON: { value: () => ({ deviceId: id, kind: 'videoinput', label, groupId: gid }) },
      getCapabilities: { value: () => capabilities({ w: 1280, h: 720 }, facing) }
    });
    return dev;
  }
  async function enumerateDevices() {
    const list = await origEnumerate.call(this);
    readState();
    if (!S.enabled) return list;
    // The virtual cameras are the only cameras: one acting as front, one as back.
    return list.filter((d) => d.kind !== 'videoinput').concat([fakeDevice('user'), fakeDevice('environment')]);
  }

  const define = (obj, name, fn) =>
    Object.defineProperty(obj, name, { value: fn, writable: true, configurable: true, enumerable: true });
  Object.defineProperty(getUserMedia, 'name', { value: 'getUserMedia' });
  Object.defineProperty(enumerateDevices, 'name', { value: 'enumerateDevices' });
  define(proto, 'getUserMedia', getUserMedia);
  define(proto, 'enumerateDevices', enumerateDevices);

  const legacy = function (constraints, ok, fail) { navigator.mediaDevices.getUserMedia(constraints).then(ok, fail); };
  ['getUserMedia', 'webkitGetUserMedia', 'mozGetUserMedia'].forEach((n) => {
    if (n in Navigator.prototype) define(Navigator.prototype, n, legacy);
  });

  if (proto.getSupportedConstraints) {
    const realSC = proto.getSupportedConstraints;
    define(proto, 'getSupportedConstraints', function () {
      return Object.assign(realSC.call(this), {
        deviceId: true, groupId: true, facingMode: true, zoom: true, torch: true
      });
    });
  }

  if (navigator.permissions && navigator.permissions.query) {
    const realQ = navigator.permissions.query.bind(navigator.permissions);
    navigator.permissions.query = (d) => {
      readState();
      if (S.enabled && d && d.name === 'camera') {
        return Promise.resolve({ state: 'granted', name: 'camera', onchange: null });
      }
      return realQ(d);
    };
  }

  window.__wjGrabStill = function (w, h, cb) {
    try {
      const cv = document.createElement('canvas');
      cv.width = w || P_W;
      cv.height = h || P_H;
      const c = cv.getContext('2d', { alpha: false });
      paint(c, cv.width, cv.height);
      const url = cv.toDataURL('image/jpeg', 0.92);
      cb(url.split(',')[1] || '');
    } catch (_) {
      cb('');
    }
  };

  if (window.ImageCapture) {
    const RealIC = window.ImageCapture;
    window.ImageCapture = class extends RealIC {
      async takePhoto() {
        readState();
        if (!S.enabled) return super.takePhoto();
        await wait(ready, 6000);
        const b64 = await new Promise((res) => window.__wjGrabStill(P_W, P_H, res));
        if (!b64) throw new Error('capture failed');
        const forged = (VcamNative.forgeExif ? VcamNative.forgeExif(b64) : b64);
        const bin = atob(forged);
        const buf = new Uint8Array(bin.length);
        for (let i = 0; i < bin.length; i++) buf[i] = bin.charCodeAt(i);
        return new Blob([buf], { type: 'image/jpeg' });
      }
      getPhotoCapabilities() {
        if (!S.enabled) return super.getPhotoCapabilities();
        return Promise.resolve({
          imageWidth: { max: P_W, min: 640, step: 16 },
          imageHeight: { max: P_H, min: 480, step: 16 },
          fillLightMode: P.flash ? ['auto', 'off', 'flash'] : ['off'],
          redEyeReduction: 'never'
        });
      }
    };
  }

  // ---- picture maths for adjusting on the page (same as the app's home preview) -------------------------
  const RATIOS = { '1:1': 1, '3:4': 3 / 4, '4:3': 4 / 3, '4:5': 4 / 5, '16:9': 16 / 9, '9:16': 9 / 16 };
  function layout(v, sw, sh) {
    const b = boxOf(sw, sh, v);
    const rot90 = v.rot % 180 !== 0;
    const A = v.rv > 0 ? v.rv : (rot90 ? sh / sw : sw / sh);
    let w0 = b.BW, h0 = w0 / A;
    if (h0 > b.BH) { h0 = b.BH; w0 = h0 * A; }
    const cos = Math.cos(b.th), sin = Math.sin(b.th);
    const inside = (cx, cy, w, h) => {
      for (const sx of [-1, 1]) for (const sy of [-1, 1]) {
        const px = cx + sx * w / 2 - b.BW / 2, py = cy + sy * h / 2 - b.BH / 2;
        const ix = px * cos + py * sin, iy = -px * sin + py * cos;
        if (Math.abs(ix) > sw / 2 + 0.5 || Math.abs(iy) > sh / 2 + 0.5) return false;
      }
      return true;
    };
    let lo = 0, hi = 1;
    if (inside(b.BW / 2, b.BH / 2, w0, h0)) lo = 1;
    else for (let i = 0; i < 22; i++) { const m = (lo + hi) / 2; if (inside(b.BW / 2, b.BH / 2, w0 * m, h0 * m)) lo = m; else hi = m; }
    return { BW: b.BW, BH: b.BH, w0, h0, f0: Math.max(0.05, lo), inside };
  }
  function windowSize(L, s) { const k = L.f0 / clamp(s, 1, 4); return { w: L.w0 * k, h: L.h0 * k }; }
  function placeWindow(L, v, cxPx, cyPx) {
    const { w, h } = windowSize(L, v.s);
    const fix = (x, y) => [clamp(x, w / 2, L.BW - w / 2), clamp(y, h / 2, L.BH - h / 2)];
    const cur = fix(v.cx * L.BW, v.cy * L.BH), want = fix(cxPx, cyPx);
    let out;
    if (L.inside(want[0], want[1], w, h)) out = want;
    else if (L.inside(want[0], cur[1], w, h)) out = [want[0], cur[1]];
    else if (L.inside(cur[0], want[1], w, h)) out = [cur[0], want[1]];
    else if (L.inside(cur[0], cur[1], w, h)) out = cur;
    else out = [L.BW / 2, L.BH / 2];
    v.cx = out[0] / L.BW; v.cy = out[1] / L.BH;
  }
  function snapRatio(r) { for (const k of Object.keys(RATIOS)) if (Math.abs(r / RATIOS[k] - 1) < 0.03) return k; return null; }
  function buildEdit(v, L) {
    placeWindow(L, v, v.cx * L.BW, v.cy * L.BH);
    const { w, h } = windowSize(L, v.s);
    const r4 = (n) => Math.round(n * 10000) / 10000;
    const crop = { x: (v.cx * L.BW - w / 2) / L.BW, y: (v.cy * L.BH - h / 2) / L.BH, w: w / L.BW, h: h / L.BH };
    const full = crop.x < 0.002 && crop.y < 0.002 && crop.w > 0.998 && crop.h > 0.998;
    const off = v.off || { x: 0, y: 0, z: 1 };
    const moved = Math.abs(off.x) > 0.001 || Math.abs(off.y) > 0.001 || Math.abs(off.z - 1) > 0.001;
    const plain = v.rot === 0 && Math.abs(v.angle) < 0.05 && !v.fx && !v.fy && v.s <= 1.001 && !v.rv && !moved;
    if (full && plain) return null;
    return {
      rot: v.rot, angle: Math.round(v.angle * 10) / 10, zoom: 1, fx: !!v.fx, fy: !!v.fy,
      crop: full ? null : { x: r4(crop.x), y: r4(crop.y), w: r4(crop.w), h: r4(crop.h) },
      ratio: v.rv ? (snapRatio(v.rv) || 'site') : 'free',
      view: { s: Math.round(v.s * 1000) / 1000, cx: r4(v.cx), cy: r4(v.cy), rv: v.rv ? r4(v.rv) : 0 },
      off: moved ? { x: r4(off.x), y: r4(off.y), z: r4(off.z) } : undefined
    };
  }
  function viewFromEdit(e, sw, sh) {
    const v = { rot: 0, angle: 0, fx: false, fy: false, rv: 0, s: 1, cx: 0.5, cy: 0.5, off: { x: 0, y: 0, z: 1 } };
    if (!e) return v;
    if (e.off) v.off = { x: e.off.x || 0, y: e.off.y || 0, z: e.off.z || 1 };
    v.rot = e.rot || 0; v.angle = e.angle || 0; v.fx = !!e.fx; v.fy = !!e.fy;
    if (e.view) { v.rv = e.view.rv || 0; v.s = clamp(e.view.s || 1, 1, 4); v.cx = e.view.cx; v.cy = e.view.cy; return v; }
    const L0 = layout(v, sw, sh);
    if (e.crop) {
      v.cx = e.crop.x + e.crop.w / 2; v.cy = e.crop.y + e.crop.h / 2;
      const asp = (e.crop.w * L0.BW) / (e.crop.h * L0.BH);
      const own = v.rot % 180 ? sh / sw : sw / sh;
      v.rv = Math.abs(asp / own - 1) < 0.02 ? 0 : asp;
      const L = layout(v, sw, sh);
      v.s = clamp(L.f0 * L.w0 / (e.crop.w * L.BW) * (e.zoom || 1), 1, 4);
    } else v.s = clamp(e.zoom || 1, 1, 4);
    return v;
  }

  // ---- adjusting the picture: used by the floating preview and by touch-adjust ------------------------
  let view = null, viewKey = '', emitT = 0, FREE = true;
  function vstate() {
    const info = srcSize();
    if (!info || !currentId) return null;
    const key = currentId + '|' + JSON.stringify(S.edit);
    if (!view || key !== viewKey) { view = viewFromEdit(S.edit, info.sw, info.sh); viewKey = key; }
    return { v: view, info, L: layout(view, info.sw, info.sh) };
  }
  function emit(final) {
    clearTimeout(emitT);
    const id = currentId, json = S.edit ? JSON.stringify(S.edit) : '';
    const send = () => { try { VcamNative.onEdit(id, json); } catch (_) { /* older app */ } };
    if (final) send(); else emitT = setTimeout(send, 70);
  }
  function change(fn, final) {
    const o = vstate();
    if (!o) return;
    fn(o.v, o.L);
    const fr = frameRatio();
    if (fr) o.v.rv = fr;                                   // the picture is always the shape of the site's camera box
    S.edit = cleanEdit(buildEdit(o.v, layout(o.v, o.info.sw, o.info.sh)));
    viewKey = currentId + '|' + JSON.stringify(S.edit);
    localUntil = Date.now() + 700;
    drawStage();
    emit(final);
  }
  function addAngle(v, deg) {
    const t = v.rot + v.angle + deg, r = Math.round(t / 90) * 90;
    v.rot = ((r % 360) + 360) % 360;
    v.angle = Math.round((t - r) * 10) / 10;
  }
  const acts = {
    rotR: () => change((v) => { v.rot = (v.rot + 90) % 360; const x = v.cx; v.cx = 1 - v.cy; v.cy = x; }, true),
    rotL: () => change((v) => { v.rot = (v.rot + 270) % 360; const x = v.cx; v.cx = v.cy; v.cy = 1 - x; }, true),
    flipH: () => change((v) => { v.fx = !v.fx; }, true),
    flipV: () => change((v) => { v.fy = !v.fy; }, true),
    zoomIn: () => change((v) => { if (FREE) v.off.z = clamp(v.off.z * 1.15, 0.2, 4); else v.s = clamp(v.s * 1.2, 1, 4); }, true),
    zoomOut: () => change((v) => { if (FREE) v.off.z = clamp(v.off.z / 1.15, 0.2, 4); else v.s = clamp(v.s / 1.2, 1, 4); }, true),
    free: () => { FREE = !FREE; drawStage(true); },
    reset: () => {                                        // back to the original, untouched picture
      if (!currentId) return;
      S.edit = null; view = null; viewKey = '';
      localUntil = Date.now() + 700;
      emit(true); drawStage();
    },
    mirror: () => { S.mirror = !S.mirror; try { VcamNative.setMirror(S.mirror); } catch (_) { /* older app */ } drawStage(); },
    refresh: () => { try { VcamNative.refreshFeed(); } catch (_) { /* older app */ } },
    close: () => { S.box.show = false; syncUI(); try { VcamNative.hideBox(); } catch (_) { /* older app */ } },
    size: () => { S.box.level = (S.box.level + 1) % 3; syncUI(); try { VcamNative.setBoxLevel(S.box.level); } catch (_) { /* older app */ } }
  };
  // Move (fractions of the visible width / height), scale and twist.
  function gesture(fx, fy, scale, angle) {
    if (FREE) {                                           // move freely in any direction, shrink or enlarge
      change((v) => {
        v.off.x = clamp(v.off.x + fx, -2, 2); v.off.y = clamp(v.off.y + fy, -2, 2);
        if (scale && scale !== 1) v.off.z = clamp(v.off.z * scale, 0.2, 4);
        if (angle) addAngle(v, angle);
      });
      return;
    }
    if ((scale && scale !== 1) || angle) change((v) => { if (scale) v.s = clamp(v.s * scale, 1, 4); if (angle) addAngle(v, angle); });
    if (fx || fy) {
      const sign = S.mirror ? -1 : 1;
      change((v, L) => { const win = windowSize(L, v.s); placeWindow(L, v, v.cx * L.BW - sign * fx * win.w, v.cy * L.BH - fy * win.h); });
    }
  }

  // ---- floating preview + touch layer (drawn inside the page, in a shadow root) ----------------------
  const inTop = (() => { try { return window.top === window; } catch (_) { return false; } })();
  const UI = { host: null, box: null, hd: null, title: null, sizeBtn: null, stage: null, sctx: null, tools: null, touch: null,
    n: 0, mirrorBtn: null, freeBtn: null, lastSig: '', lastAt: 0, x: 12, y: 12, sw: 0, sh: 0, visible: false, u: 1 };
  const CSS = [
    '*{box-sizing:border-box;font-family:system-ui,-apple-system,sans-serif;-webkit-tap-highlight-color:transparent}',
    '.touch{position:fixed;left:0;top:0;right:0;bottom:0;display:none;touch-action:none;pointer-events:auto;background:rgba(128,96,255,.08);border:2px solid #8060ff}',
    '.box{position:fixed;left:0;top:0;display:none;pointer-events:auto;background:#191d2d;border:1px solid #8060ff;border-radius:12px;overflow:hidden;color:#fff;font-size:12px;box-shadow:0 6px 24px rgba(0,0,0,.55);transform-origin:0 0}',
    '.hd{display:flex;align-items:center;gap:2px;padding:2px 3px 2px 9px;min-height:36px;touch-action:none}',
    '.t{flex:1 1 0;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:11px}',
    'button{flex:0 0 auto;border:0;border-radius:8px;background:#262c44;color:#fff;font-size:12px;line-height:1;padding:8px 10px;min-width:34px;margin:0}',
    'button.on{background:#8060ff}',
    '.hd button{background:transparent;font-size:16px;padding:7px 8px}',
    '.stage{display:block;margin:0 auto;touch-action:none;background:#000}',
    '.tools{display:flex;flex-wrap:wrap;gap:4px;padding:5px}'
  ].join('\n');
  function mk(tag, cls, text) {
    const n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text) n.textContent = text;
    return n;
  }
  // Arrow buttons: tap to nudge, hold to keep moving.
  function holdBtn(label, dx, dy) {
    const b = mk('button', '', label);
    let t = 0;
    const step = () => change((v) => { v.off.x = clamp(v.off.x + dx, -2, 2); v.off.y = clamp(v.off.y + dy, -2, 2); });
    const stop = () => { if (t) { clearInterval(t); t = 0; emit(true); } };
    b.addEventListener('pointerdown', (e) => { e.preventDefault(); e.stopPropagation(); step(); clearInterval(t); t = setInterval(step, 70); });
    ['pointerup', 'pointercancel', 'pointerleave'].forEach((n) => b.addEventListener(n, stop));
    return b;
  }
  function btn(label, fn, cls) {
    const b = mk('button', cls || '', label);
    b.addEventListener('click', (e) => { e.stopPropagation(); fn(); });
    return b;
  }
  function buildUI() {
    const host = document.createElement('div');
    host.style.cssText = 'position:fixed;left:0;top:0;width:0;height:0;z-index:2147483647;pointer-events:none;display:block';
    const root = host.attachShadow({ mode: 'open' });
    try { const sh = new CSSStyleSheet(); sh.replaceSync(CSS); root.adoptedStyleSheets = [sh]; }
    catch (_) { const st = document.createElement('style'); st.textContent = CSS; root.appendChild(st); }
    UI.touch = mk('div', 'touch');
    UI.box = mk('div', 'box');
    UI.hd = mk('div', 'hd');
    UI.title = mk('span', 't', 'Preview');
    UI.sizeBtn = btn('M', acts.size);
    UI.hd.append(UI.title, btn('↻', acts.refresh), UI.sizeBtn, btn('✕', acts.close));
    UI.stage = mk('canvas', 'stage');
    UI.sctx = UI.stage.getContext('2d', { alpha: false, willReadFrequently: true });
    UI.tools = mk('div', 'tools');
    UI.mirrorBtn = btn('Mirror', acts.mirror);
    UI.freeBtn = btn('Move free', acts.free);
    UI.tools.append(
      btn('↺ 90', acts.rotL), btn('↻ 90', acts.rotR), btn('Flip ⇆', acts.flipH), btn('Flip ⇅', acts.flipV),
      holdBtn('\u25C0', -0.012, 0), holdBtn('\u25B2', 0, -0.012), holdBtn('\u25BC', 0, 0.012), holdBtn('\u25B6', 0.012, 0),
      btn('Zoom +', acts.zoomIn), btn('Zoom −', acts.zoomOut), UI.mirrorBtn, UI.freeBtn, btn('Reset', acts.reset, 'on')
    );
    UI.box.append(UI.hd, UI.stage, UI.tools);
    root.append(UI.touch, UI.box);
    UI.host = host;
    wireDrag();
    wireStage();
    wireTouch();
  }
  function wireDrag() {
    let drag = null;
    UI.hd.addEventListener('pointerdown', (e) => {
      if (e.target.closest('button')) return;
      UI.hd.setPointerCapture(e.pointerId);
      drag = { x: e.clientX, y: e.clientY, bx: UI.x, by: UI.y };
      e.preventDefault();
    });
    UI.hd.addEventListener('pointermove', (e) => {
      if (!drag) return;
      UI.x = drag.bx + (e.clientX - drag.x) * UI.u; UI.y = drag.by + (e.clientY - drag.y) * UI.u;
      place();
    });
    const end = () => { drag = null; };
    UI.hd.addEventListener('pointerup', end);
    UI.hd.addEventListener('pointercancel', end);
  }
  function wireStage() {
    const ptrs = new Map();
    let st = null;
    const pts = () => [...ptrs.values()];
    const dist = () => { const p = pts(); return Math.hypot(p[0].x - p[1].x, p[0].y - p[1].y); };
    const ang = () => { const p = pts(); return Math.atan2(p[1].y - p[0].y, p[1].x - p[0].x); };
    const begin = (e) => {
      const o = vstate();
      const p = pts()[0] || { x: e.clientX, y: e.clientY };
      st = { x: p.x, y: p.y, ox: o ? o.v.off.x : 0, oy: o ? o.v.off.y : 0, oz: o ? o.v.off.z : 1, cx: o ? o.v.cx : 0.5, cy: o ? o.v.cy : 0.5, d: ptrs.size > 1 ? dist() : 0, s: o ? o.v.s : 1, a: ptrs.size > 1 ? ang() : 0 };
    };
    UI.stage.addEventListener('pointerdown', (e) => {
      if (!vstate()) return;
      UI.stage.setPointerCapture(e.pointerId);
      ptrs.set(e.pointerId, { x: e.clientX, y: e.clientY });
      begin(e);
      e.preventDefault();
    });
    UI.stage.addEventListener('pointermove', (e) => {
      if (!ptrs.has(e.pointerId) || !st) return;
      ptrs.set(e.pointerId, { x: e.clientX, y: e.clientY });
      if (ptrs.size >= 2) {
        if (!st.d) { begin(e); return; }
        let da = ((ang() - st.a) * 180) / Math.PI;
        if (da > 180) da -= 360; if (da < -180) da += 360;
        st.a = ang();
        const k = dist() / st.d, s0 = st.s;
        const z0 = st.oz;
        change((v) => { if (FREE) v.off.z = clamp(z0 * k, 0.2, 4); else v.s = clamp(s0 * k, 1, 4); if (Math.abs(da) > 0.2) addAngle(v, da); });
        return;
      }
      if (st.d) { begin(e); return; }
      const sign = S.mirror ? -1 : 1, stx = st;
      const dx = (e.clientX - stx.x) * UI.u, dy = (e.clientY - stx.y) * UI.u;
      if (FREE) { change((v) => { v.off.x = clamp(stx.ox + dx / UI.sw, -2, 2); v.off.y = clamp(stx.oy + dy / UI.sh, -2, 2); }); return; }
      change((v, L) => {
        const win = windowSize(L, v.s), k = UI.sw / win.w;
        placeWindow(L, v, stx.cx * L.BW - (sign * dx) / k, stx.cy * L.BH - dy / k);
      });
    });
    const up = (e) => {
      if (!ptrs.delete(e.pointerId)) return;
      begin(e);
      emit(true);
    };
    UI.stage.addEventListener('pointerup', up);
    UI.stage.addEventListener('pointercancel', up);
    UI.stage.addEventListener('wheel', (e) => { e.preventDefault(); change((v) => { v.s = clamp(v.s * Math.exp(-e.deltaY * 0.0015), 1, 4); }); }, { passive: false });
  }
  function wireTouch() {
    const ptrs = new Map();
    let prev = null;
    const vw = () => (window.visualViewport ? window.visualViewport.width : window.innerWidth) || 1;
    const vh = () => (window.visualViewport ? window.visualViewport.height : window.innerHeight) || 1;
    const snap = () => {
      const p = [...ptrs.values()];
      if (!p.length) return null;
      const cx = p.reduce((a, b) => a + b.x, 0) / p.length, cy = p.reduce((a, b) => a + b.y, 0) / p.length;
      return p.length > 1
        ? { cx, cy, d: Math.hypot(p[0].x - p[1].x, p[0].y - p[1].y), a: Math.atan2(p[1].y - p[0].y, p[1].x - p[0].x), n: p.length }
        : { cx, cy, d: 0, a: 0, n: 1 };
    };
    UI.touch.addEventListener('pointerdown', (e) => {
      UI.touch.setPointerCapture(e.pointerId);
      ptrs.set(e.pointerId, { x: e.clientX, y: e.clientY });
      prev = snap();
      e.preventDefault();
    });
    UI.touch.addEventListener('pointermove', (e) => {
      if (!ptrs.has(e.pointerId)) return;
      ptrs.set(e.pointerId, { x: e.clientX, y: e.clientY });
      const now = snap();
      if (prev && now && prev.n === now.n) {
        let da = 0, sc = 1;
        if (now.n > 1 && prev.d > 0) {
          sc = now.d / prev.d;
          da = ((now.a - prev.a) * 180) / Math.PI;
          if (da > 180) da -= 360; if (da < -180) da += 360;
        }
        gesture((now.cx - prev.cx) / vw(), (now.cy - prev.cy) / vh(), sc, da);
      }
      prev = now;
    });
    const up = (e) => { if (ptrs.delete(e.pointerId)) { prev = snap(); emit(true); } };
    UI.touch.addEventListener('pointerup', up);
    UI.touch.addEventListener('pointercancel', up);
  }

  // Device pixels per page pixel: pages without a phone layout are scaled down and pinch-zoom scales them,
  // so everything is sized in real screen pixels and the box looks the same on every page.
  function unit() {
    const vv = window.visualViewport;
    const w = (vv && vv.width) || window.innerWidth || 1;
    const sw = (screen && screen.width) || w;
    return clamp(sw / w, 0.2, 6);
  }
  function stageAspect() {
    const info = srcSize();
    if (info && S.edit && S.edit.crop) {
      const b = boxOf(info.sw, info.sh, S.edit), c = cropPx(b.BW, b.BH, S.edit);
      return c.w / c.h;
    }
    const fr = frameRatio();
    if (fr) return fr;
    if (info) return S.edit && S.edit.rot % 180 ? info.sh / info.sw : info.sw / info.sh;
    return 16 / 9;
  }
  function place() {
    if (!UI.visible) return;
    const vv = window.visualViewport, u = UI.u;
    const VW = ((vv && vv.width) || window.innerWidth) * u, VH = ((vv && vv.height) || window.innerHeight) * u;
    const bw = UI.box.offsetWidth, bh = UI.box.offsetHeight;
    UI.x = clamp(UI.x, 0, Math.max(0, VW - bw)); UI.y = clamp(UI.y, 0, Math.max(0, VH - bh));
    const ox = vv ? vv.offsetLeft : 0, oy = vv ? vv.offsetTop : 0;
    UI.box.style.transform = 'translate(' + (ox + UI.x / u) + 'px,' + (oy + UI.y / u) + 'px) scale(' + (1 / u) + ')';
  }
  function drawStage(force) {
    if (!UI.visible) return;
    // Photos only need redrawing when something changed; videos keep animating.
    if (force !== true && source && source.kind !== 'video') {
      const sig = paintSig(S.box.level + '|' + innerWidth + '|' + innerHeight + '|' + FREE + '|' + (window.visualViewport ? window.visualViewport.scale : 1));
      if (sig === UI.lastSig && Date.now() - UI.lastAt < 700) return;
      UI.lastSig = sig; UI.lastAt = Date.now();
    }
    UI.u = unit();
    const u = UI.u, vv = window.visualViewport;
    const VW = ((vv && vv.width) || window.innerWidth) * u, VH = ((vv && vv.height) || window.innerHeight) * u;
    const asp = clamp(stageAspect(), 0.25, 4);
    let sw = Math.min([170, 230, 310][S.box.level], VW - 16), sh = sw / asp;
    const maxH = VH * 0.42;
    if (sh > maxH) { sh = maxH; sw = sh * asp; }
    sw = Math.max(40, Math.round(sw)); sh = Math.max(40, Math.round(sh));
    UI.sw = sw; UI.sh = sh;
    const dpr = Math.min(2, window.devicePixelRatio || 1) * Math.min(1, u) ;
    const W = Math.max(2, Math.round(sw * Math.max(1, dpr))), H = Math.max(2, Math.round(sh * Math.max(1, dpr)));
    if (UI.stage.width !== W || UI.stage.height !== H) { UI.stage.width = W; UI.stage.height = H; }
    UI.stage.style.width = sw + 'px'; UI.stage.style.height = sh + 'px';
    UI.box.style.width = Math.max(sw, Math.min(160, VW - 16)) + 'px';
    paint(UI.sctx, W, H);
    if (++UI.n % 10 === 0) healCanvas(UI.stage, () => paint(UI.sctx, UI.stage.width, UI.stage.height));
    UI.title.textContent = (frameRatio() ? 'Site frame' : 'Preview') + (HEAL.canvas + HEAL.video ? ' \u00B7 fixed ' + (HEAL.canvas + HEAL.video) : '');
    UI.sizeBtn.textContent = ['S', 'M', 'L'][S.box.level];
    UI.mirrorBtn.className = S.mirror ? 'on' : '';
    UI.freeBtn.className = FREE ? 'on' : '';
    place();
  }
  function syncUI() {
    if (!inTop || !document.documentElement) return;
    const wantBox = S.enabled && !!currentItem && S.box.show && (S.pin || usedCam);
    const wantTouch = S.enabled && !!currentItem && S.touch;
    if (!UI.host) { if (!wantBox && !wantTouch) return; buildUI(); }
    if (!UI.host.isConnected) document.documentElement.appendChild(UI.host);
    UI.visible = wantBox;
    UI.box.style.display = wantBox ? 'block' : 'none';
    UI.touch.style.display = wantTouch ? 'block' : 'none';
    if (wantBox) drawStage();
  }
  starters.push(() => {
    setInterval(() => { if (UI.visible) drawStage(); else if (UI.host && !UI.host.isConnected) syncUI(); }, 100);
    if (window.visualViewport) { window.visualViewport.addEventListener('resize', place); window.visualViewport.addEventListener('scroll', place); }
    window.addEventListener('resize', syncUI);
    setInterval(readState, 300);
    readState(); syncUI();
  });
  // The app calls this when the eye / hand buttons are used, so the preview can appear on the current page.
  Object.defineProperty(window, '__wjPoke', { value: () => { activate(); lastRev = -1; readState(); syncUI(); }, enumerable: false });
  try { readState(); if (S.enabled && S.pin) activate(); } catch (_) { /* ignore */ }
})();
