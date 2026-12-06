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
  if (window.__wjVcam) return;
  Object.defineProperty(window, '__wjVcam', { value: true });

  const NAME = 'Watec VCamPro';
  const labelOf = (facing) => NAME + (facing === 'environment' ? ' (back)' : ' (front)');
  const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v));
  const even = (v) => Math.round(v / 2) * 2;

  // ---- state, read from the app --------------------------------------------------------------------
  const S = { enabled: false, mirror: false, fit: 'cover', loop: true, item: null, edit: null, nonce: 0 };
  let lastRev = -1;
  function cleanEdit(e) {
    if (!e || typeof e !== 'object') return null;
    const n = (v, d) => (typeof v === 'number' && isFinite(v) ? v : d);
    const out = {
      rot: (((Math.round(n(e.rot, 0) / 90) * 90) % 360) + 360) % 360,
      angle: clamp(n(e.angle, 0), -45, 45), zoom: clamp(n(e.zoom, 1), 1, 4),
      fx: !!e.fx, fy: !!e.fy, crop: null
    };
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
    let d;
    try { d = JSON.parse(VcamNative.state()); } catch (_) { return; }
    S.enabled = !!d.enabled;
    S.mirror = !!d.mirror;
    S.fit = d.fit === 'contain' ? 'contain' : 'cover';
    S.loop = d.loop !== false;
    S.edit = cleanEdit(d.edit);
    const nonce = d.nonce || 0;
    const force = nonce !== S.nonce;                       // "Refresh" in the app: reload the file
    S.nonce = nonce;
    setItem(d.enabled && d.item ? d.item : null, force);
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
  function load(item) {
    const token = ++loadToken;
    const commit = (next) => {
      if (token !== loadToken) { dispose(next); return; }
      const old = source; source = next; dispose(old);   // keep the old picture until the new one is ready
      everShown = true;
    };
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

  // Watchdog: if the picture ever goes missing, or a video stalls, bring it back by itself.
  setInterval(() => {
    if (!S.enabled || !currentItem) return;
    if (!source || !srcSize()) {
      if (source && source.kind === 'video' && !source.el.error) return;     // still buffering
      if (retries < 20) { retries++; load(currentItem); }
    } else if (source.kind === 'video' && source.el.paused) {
      source.el.play().catch(() => {});
    }
  }, 1500);
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden && source && source.kind === 'video') source.el.play().catch(() => {});
  });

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
  const ours = new WeakSet();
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

  function aspectFor(req) {
    const info = srcSize();
    if (info && S.edit && S.edit.crop) {
      const b = boxOf(info.sw, info.sh, S.edit);
      const c = cropPx(b.BW, b.BH, S.edit);
      return c.w / c.h;
    }
    if (siteRatio) return siteRatio;
    return req.ratio || req.w / req.h;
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
    ctx.imageSmoothingQuality = 'high';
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
  const deviceId = (facing) => hash64('watec-vcampro|' + facing + '|' + location.origin);
  const groupId = (facing) => hash64('watec-vcampro-group|' + facing + '|' + location.origin);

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
    return { w: clamp(even(w), 160, 3840), h: clamp(even(h), 120, 2160), fps, ratio };
  }
  const capabilities = (d, facing) => ({
    aspectRatio: { min: 0.001, max: 10 }, deviceId: deviceId(facing), facingMode: [facing],
    frameRate: { min: 1, max: 60 }, groupId: groupId(facing), height: { min: 1, max: d.h }, width: { min: 1, max: d.w }
  });
  function decorate(track, d, fps, facing) {
    ours.add(track);
    Object.defineProperty(track, 'label', { get: () => labelOf(facing), configurable: true });
    track.getSettings = () => ({
      aspectRatio: d.w / d.h, deviceId: deviceId(facing), facingMode: facing, frameRate: fps,
      groupId: groupId(facing), height: d.h, resizeMode: 'none', width: d.w
    });
    track.getCapabilities = () => capabilities(d, facing);
  }

  function createVirtualStream(vc) {
    const req = pickSize(vc);
    const facing = facingFrom(vc);
    const dims = { w: req.w, h: req.h };
    const canvas = document.createElement('canvas');
    canvas.width = dims.w; canvas.height = dims.h;
    const ctx = canvas.getContext('2d', { alpha: false });
    let tick = 0;
    const frame = (force) => {
      // A still photo only needs a refresh about 15 times a second; videos run at the requested rate.
      if (!force && source && source.kind !== 'video' && (tick++ % Math.max(1, Math.round(req.fps / 15))) !== 0) return;
      const asp = clamp(aspectFor(req), 0.25, 4);
      const h = req.h, w = clamp(even(h * asp), 160, 3840);
      if (w !== canvas.width || h !== canvas.height) { canvas.width = w; canvas.height = h; }
      dims.w = canvas.width; dims.h = canvas.height;
      paint(ctx, canvas.width, canvas.height);
    };
    frame(true);
    const stream = canvas.captureStream(req.fps);
    const track = stream.getVideoTracks()[0];
    decorate(track, dims, req.fps, facing);
    const timer = setInterval(frame, Math.round(1000 / req.fps));
    const sensor = setInterval(senseSite, 500);
    if (req.ratio && !siteRatio) { try { VcamNative.siteBox(req.ratio * 100, 100); } catch (_) { /* ignore */ } }
    let finished = false;
    const finish = () => { if (finished) return; finished = true; clearInterval(timer); clearInterval(sensor); };
    const origStop = track.stop;
    track.stop = function () { origStop.call(track); finish(); };
    track.addEventListener('ended', finish);
    const origClone = track.clone;
    track.clone = function () { const c = origClone.call(track); decorate(c, dims, req.fps, facing); return c; };
    return stream;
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

  readState();
  setInterval(readState, 300);
})();
