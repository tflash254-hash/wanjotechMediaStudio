// Shared picture maths (resize / rotate / flip / crop) used by the on-file adjust page.
//   edit = { rot: 0|90|180|270, angle: -45..45, zoom, fx, fy, crop: {x,y,w,h} | null, ratio, view: {s,cx,cy,rv} }
(function (root) {
  'use strict';

  const RATIOS = { 'free': 0, '1:1': 1, '3:4': 3 / 4, '4:3': 4 / 3, '4:5': 4 / 5, '16:9': 16 / 9, '9:16': 9 / 16 };

  function boxOf(sw, sh, e) {
    const th = (((e ? e.rot : 0) + (e ? e.angle : 0)) * Math.PI) / 180;
    const c = Math.abs(Math.cos(th)), s = Math.abs(Math.sin(th));
    return { th, BW: sw * c + sh * s, BH: sw * s + sh * c };
  }

  function cropPx(BW, BH, e) {
    const c = e && e.crop;
    return c ? { x: c.x * BW, y: c.y * BH, w: Math.max(1, c.w * BW), h: Math.max(1, c.h * BH) } : { x: 0, y: 0, w: BW, h: BH };
  }

  // Same zoom window as inject.js: samples a smaller centred rectangle and stretches it to fill the crop.
  function zoomWindow(cr, zoom) {
    const z = zoom && zoom > 1 ? zoom : 1;
    if (z === 1) return cr;
    const w = cr.w / z, h = cr.h / z;
    return { x: cr.x + (cr.w - w) / 2, y: cr.y + (cr.h - h) / 2, w, h };
  }

  // Shape (w / h) of the final picture, or 0 when there is no crop.
  function outAspect(sw, sh, e) {
    if (!e || !e.crop) return 0;
    const b = boxOf(sw, sh, e);
    const c = cropPx(b.BW, b.BH, e);
    return c.w / c.h;
  }

  // Draw the part of `src` selected by `edit` into the rectangle (dx, dy, dw, dh).
  // With a crop the rectangle is filled by the crop; without one, `fit` decides cover / contain.
  function drawEdit(ctx, src, sw, sh, e, dx, dy, dw, dh, fit) {
    const { th, BW, BH } = boxOf(sw, sh, e);
    const cr = zoomWindow(cropPx(BW, BH, e), e && e.zoom);
    let x = dx, y = dy, w = dw, h = dh;
    if (!(e && e.crop)) {
      const sc = fit === 'contain' ? Math.min(dw / cr.w, dh / cr.h) : Math.max(dw / cr.w, dh / cr.h);
      w = cr.w * sc; h = cr.h * sc; x = dx + (dw - w) / 2; y = dy + (dh - h) / 2;
    }
    ctx.save();
    ctx.beginPath();
    ctx.rect(dx, dy, dw, dh);
    ctx.clip();
    ctx.imageSmoothingQuality = 'high';
    if (e && e.off) {                                 // free move: slide / shrink the whole picture inside the frame
      ctx.translate(dx + dw / 2 + e.off.x * dw, dy + dh / 2 + e.off.y * dh);
      ctx.scale(e.off.z, e.off.z);
      ctx.translate(-(dx + dw / 2), -(dy + dh / 2));
    }
    ctx.translate(x, y);
    ctx.scale(w / cr.w, h / cr.h);
    ctx.translate(-cr.x, -cr.y);
    ctx.translate(BW / 2, BH / 2);
    ctx.rotate(th);
    ctx.scale(e && e.fx ? -1 : 1, e && e.fy ? -1 : 1);
    ctx.drawImage(src, -sw / 2, -sh / 2);
    ctx.restore();
  }

  function snapRatio(r) {
    for (const k of Object.keys(RATIOS)) if (RATIOS[k] && Math.abs(r / RATIOS[k] - 1) < 0.03) return k;
    return null;
  }

  // ---- direct-manipulation view model ------------------------------------------------------------
  // view = { rot, angle, fx, fy, rv, s, cx, cy }
  //   rv  output shape (w/h), 0 = the picture's own shape
  //   s   size: 1 = whole picture, up to 4 = zoomed in 4x
  //   cx, cy  centre of the visible window, as a fraction of the rotated picture
  const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v));

  function layout(v, sw, sh) {
    const b = boxOf(sw, sh, v);
    const rot90 = v.rot % 180 !== 0;
    const A = v.rv > 0 ? v.rv : (rot90 ? sh / sw : sw / sh);
    let w0 = b.BW, h0 = w0 / A;
    if (h0 > b.BH) { h0 = b.BH; w0 = h0 * A; }
    const cos = Math.cos(b.th), sin = Math.sin(b.th);
    // Is the window (centre cx,cy in box pixels, size w x h) completely filled by the picture?
    const inside = (cx, cy, w, h) => {
      for (const sx of [-1, 1]) for (const sy of [-1, 1]) {
        const px = cx + sx * w / 2 - b.BW / 2, py = cy + sy * h / 2 - b.BH / 2;
        const ix = px * cos + py * sin, iy = -px * sin + py * cos;
        if (Math.abs(ix) > sw / 2 + 0.5 || Math.abs(iy) > sh / 2 + 0.5) return false;
      }
      return true;
    };
    // Largest window (as a fraction of w0 x h0) that has no empty corners when the picture is tilted.
    let lo = 0, hi = 1;
    if (inside(b.BW / 2, b.BH / 2, w0, h0)) lo = 1;
    else for (let i = 0; i < 22; i++) {
      const m = (lo + hi) / 2;
      if (inside(b.BW / 2, b.BH / 2, w0 * m, h0 * m)) lo = m; else hi = m;
    }
    return { BW: b.BW, BH: b.BH, w0, h0, f0: Math.max(0.05, lo), inside };
  }

  // Window size in box pixels for the current size `s`.
  function windowSize(L, s) {
    const k = L.f0 / clamp(s, 1, 4);
    return { w: L.w0 * k, h: L.h0 * k };
  }

  // Keep the window inside the picture; slides along an edge instead of sticking.
  function placeWindow(L, v, cxPx, cyPx) {
    const { w, h } = windowSize(L, v.s);
    const fix = (x, y) => [clamp(x, w / 2, L.BW - w / 2), clamp(y, h / 2, L.BH - h / 2)];
    const cur = fix(v.cx * L.BW, v.cy * L.BH);
    const want = fix(cxPx, cyPx);
    let out;
    if (L.inside(want[0], want[1], w, h)) out = want;
    else if (L.inside(want[0], cur[1], w, h)) out = [want[0], cur[1]];
    else if (L.inside(cur[0], want[1], w, h)) out = [cur[0], want[1]];
    else if (L.inside(cur[0], cur[1], w, h)) out = cur;
    else out = [L.BW / 2, L.BH / 2];
    v.cx = out[0] / L.BW;
    v.cy = out[1] / L.BH;
  }

  // View -> the edit object that is stored and sent to the website's camera (null = untouched picture).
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

  // Stored edit -> view (also understands edits saved by the older editor).
  function viewFromEdit(e, sw, sh) {
    const v = { rot: 0, angle: 0, fx: false, fy: false, rv: 0, s: 1, cx: 0.5, cy: 0.5, off: { x: 0, y: 0, z: 1 } };
    if (!e) return v;
    if (e.off) v.off = { x: e.off.x || 0, y: e.off.y || 0, z: e.off.z || 1 };
    v.rot = e.rot || 0; v.angle = e.angle || 0; v.fx = !!e.fx; v.fy = !!e.fy;
    if (e.view) {
      v.rv = e.view.rv || 0; v.s = clamp(e.view.s || 1, 1, 4); v.cx = e.view.cx; v.cy = e.view.cy;
      return v;
    }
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

  root.VcamEditor = { drawEdit, outAspect, boxOf, RATIOS, snapRatio, layout, windowSize, placeWindow, buildEdit, viewFromEdit };
})(window);
