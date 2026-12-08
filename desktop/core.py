"""Watec VCamPro (desktop): loading media and drawing it as camera frames. No UI code here."""
import json
import os
import uuid

import cv2
import numpy as np

VIDEO_EXT = {".mp4", ".mov", ".mkv", ".avi", ".webm", ".m4v"}


def default_view():
    return {"rot": 0, "fx": False, "fy": False, "s": 1.0, "cx": 0.5, "cy": 0.5}


class Item:
    def __init__(self, path, view=None, ident=None):
        self.id = ident or uuid.uuid4().hex
        self.path = path
        self.is_video = os.path.splitext(path)[1].lower() in VIDEO_EXT
        self.view = view or default_view()
        self._image = None
        self._cap = None
        self._last = None

    # ---- source frames ----
    def _open(self):
        if self.is_video:
            if self._cap is None:
                self._cap = cv2.VideoCapture(self.path)
        elif self._image is None:
            data = np.fromfile(self.path, dtype=np.uint8)
            img = cv2.imdecode(data, cv2.IMREAD_COLOR)
            if img is not None:
                h, w = img.shape[:2]
                big = max(w, h)
                if big > 2400:                      # shrink big photos once so drawing stays fast
                    k = 2400 / big
                    img = cv2.resize(img, (int(w * k), int(h * k)), interpolation=cv2.INTER_AREA)
                self._image = cv2.cvtColor(img, cv2.COLOR_BGR2RGB)

    def frame(self, loop=True):
        """Current source picture (RGB) or None. Videos advance by one frame per call."""
        self._open()
        if not self.is_video:
            return self._image
        if self._cap is None or not self._cap.isOpened():
            return self._last
        ok, fr = self._cap.read()
        if not ok:
            if loop:
                self._cap.set(cv2.CAP_PROP_POS_FRAMES, 0)
                ok, fr = self._cap.read()
            if not ok:
                return self._last
        self._last = cv2.cvtColor(fr, cv2.COLOR_BGR2RGB)
        return self._last

    def video_fps(self):
        self._open()
        fps = self._cap.get(cv2.CAP_PROP_FPS) if self._cap is not None else 0
        return fps if fps and fps > 1 else 30.0

    def close(self):
        if self._cap is not None:
            self._cap.release()
            self._cap = None
        self._image = None

    def to_json(self):
        return {"id": self.id, "path": self.path, "view": self.view}


def _prepare(src, view):
    img = src
    r = (view.get("rot", 0) // 90) % 4
    if r:
        img = np.rot90(img, -r)                  # clockwise turns
    if view.get("fx"):
        img = img[:, ::-1]
    if view.get("fy"):
        img = img[::-1, :]
    return np.ascontiguousarray(img)


def window_size(iw, ih, aspect, fit, s):
    """Size (w, h) of the part of the picture that fills the frame, in picture pixels."""
    if fit == "cover":
        w0 = min(iw, ih * aspect)
    else:                                         # whole picture visible: window may be larger than the picture
        w0 = max(iw, ih * aspect)
    h0 = w0 / aspect
    s = max(1.0, min(4.0, s))
    return w0 / s, h0 / s


def render(src, view, out_w, out_h, fit="cover", mirror=False):
    """Draw `src` (RGB array) with the view settings into an out_w x out_h RGB frame."""
    out = np.zeros((out_h, out_w, 3), dtype=np.uint8)
    if src is None:
        return out
    img = _prepare(src, view)
    ih, iw = img.shape[:2]
    ww, wh = window_size(iw, ih, out_w / out_h, fit, view.get("s", 1.0))
    cx, cy = view.get("cx", 0.5) * iw, view.get("cy", 0.5) * ih
    # keep the window inside the picture where it is smaller than the picture
    cx = iw / 2 if ww >= iw else min(max(cx, ww / 2), iw - ww / 2)
    cy = ih / 2 if wh >= ih else min(max(cy, wh / 2), ih - wh / 2)
    x0, y0 = cx - ww / 2, cy - wh / 2
    sc = out_w / ww
    m = np.float32([[sc, 0, -x0 * sc], [0, sc, -y0 * sc]])
    interp = cv2.INTER_AREA if sc < 1 else cv2.INTER_LINEAR
    out = cv2.warpAffine(img, m, (out_w, out_h), flags=interp, borderMode=cv2.BORDER_CONSTANT, borderValue=(0, 0, 0))
    if mirror:
        out = out[:, ::-1]
    return np.ascontiguousarray(out)


def pan(view, src, dx_frac, dy_frac, out_aspect, fit="cover", mirror=False):
    """Move the picture by a fraction of the frame (finger/mouse drag)."""
    if src is None:
        return
    img_h, img_w = _prepare(src, view).shape[:2]
    ww, wh = window_size(img_w, img_h, out_aspect, fit, view.get("s", 1.0))
    sign = -1 if mirror else 1
    view["cx"] = min(1.0, max(0.0, view["cx"] - sign * dx_frac * ww / img_w))
    view["cy"] = min(1.0, max(0.0, view["cy"] - dy_frac * wh / img_h))


def turn(view, clockwise=True):
    view["rot"] = (view["rot"] + (90 if clockwise else 270)) % 360
    cx, cy = view["cx"], view["cy"]
    view["cx"], view["cy"] = (1 - cy, cx) if clockwise else (cy, 1 - cx)


def zoom(view, factor):
    view["s"] = min(4.0, max(1.0, view["s"] * factor))


class Library:
    """The loaded media and the camera options, saved between runs."""

    def __init__(self, path):
        self.path = path
        self.items = []
        self.index = 0
        self.mirror = False
        self.fit = "cover"
        self.loop = True
        self.size = "1280x720"
        self._load()

    def current(self):
        return self.items[self.index] if self.items else None

    def add(self, paths):
        have = {i.path for i in self.items}
        fresh = [Item(p) for p in paths if p not in have and os.path.isfile(p)]
        if fresh:
            self.index = len(self.items)
            self.items += fresh
            self.save()

    def remove(self, ident):
        for n, it in enumerate(self.items):
            if it.id == ident:
                it.close()
                del self.items[n]
                if n < self.index:
                    self.index -= 1
                break
        self.index = min(self.index, max(0, len(self.items) - 1))
        self.save()

    def select(self, i):
        if self.items:
            self.index = i % len(self.items)
            self.save()

    def save(self):
        try:
            os.makedirs(os.path.dirname(self.path), exist_ok=True)
            data = {"items": [i.to_json() for i in self.items], "index": self.index, "mirror": self.mirror,
                    "fit": self.fit, "loop": self.loop, "size": self.size}
            with open(self.path, "w", encoding="utf-8") as f:
                json.dump(data, f)
        except OSError:
            pass

    def _load(self):
        try:
            with open(self.path, encoding="utf-8") as f:
                d = json.load(f)
        except (OSError, ValueError):
            return
        for o in d.get("items", []):
            if os.path.isfile(o.get("path", "")):
                v = default_view()
                v.update(o.get("view") or {})
                self.items.append(Item(o["path"], v, o.get("id")))
        self.index = min(int(d.get("index", 0)), max(0, len(self.items) - 1))
        self.mirror = bool(d.get("mirror", False))
        self.fit = "contain" if d.get("fit") == "contain" else "cover"
        self.loop = bool(d.get("loop", True))
        self.size = d.get("size", "1280x720")
