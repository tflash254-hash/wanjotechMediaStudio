"""
Shared image/video + crop/rotate/fit maths, used by both the preview pane and the
virtual-camera output thread so what you see is exactly what the camera sends.

edit = {"rot": 0|1|2|3 (quarter turns clockwise), "crop": {"x","y","w","h"} in 0..1 of the
        rotated picture, "preset": "free" | "1:1" | "3:4" | "4:3"}  or None (no edit)
"""
from __future__ import annotations

import threading
import time
from pathlib import Path

import cv2
import numpy as np

PRESETS = {"free": None, "1:1": 1.0, "3:4": 3 / 4, "4:3": 4 / 3}


class FrameSource:
    """Decodes the current photo or video and hands back BGR frames (numpy arrays)."""

    def __init__(self):
        self._lock = threading.Lock()
        self._cap: cv2.VideoCapture | None = None
        self._still: np.ndarray | None = None
        self._path = None
        self._fps = 30.0
        self._last_t = 0.0

    def load(self, path: str, kind: str, loop: bool = True):
        with self._lock:
            if self._path == path:
                return
            self._release()
            self._path = path
            if kind == "video":
                cap = cv2.VideoCapture(path)
                if cap.isOpened():
                    self._cap = cap
                    self._fps = cap.get(cv2.CAP_PROP_FPS) or 30.0
                    if self._fps <= 1:
                        self._fps = 30.0
            else:
                img = cv2.imread(path, cv2.IMREAD_COLOR)
                self._still = img

    def _release(self):
        if self._cap is not None:
            self._cap.release()
        self._cap = None
        self._still = None

    def clear(self):
        with self._lock:
            self._release()
            self._path = None

    def frame(self, loop: bool = True) -> np.ndarray | None:
        """Returns the current BGR frame, advancing video playback at its own frame rate."""
        with self._lock:
            if self._still is not None:
                return self._still
            if self._cap is None:
                return None
            ok, frame = self._cap.read()
            if not ok:
                if loop:
                    self._cap.set(cv2.CAP_PROP_POS_FRAMES, 0)
                    ok, frame = self._cap.read()
                if not ok:
                    return None
            return frame


def apply_edit(frame: np.ndarray, edit: dict | None) -> np.ndarray:
    """Applies rotation then crop (both stored relative to the rotated picture)."""
    if edit:
        rot = int(edit.get("rot", 0)) % 4
        if rot == 1:
            frame = cv2.rotate(frame, cv2.ROTATE_90_CLOCKWISE)
        elif rot == 2:
            frame = cv2.rotate(frame, cv2.ROTATE_180)
        elif rot == 3:
            frame = cv2.rotate(frame, cv2.ROTATE_90_COUNTERCLOCKWISE)
        c = edit.get("crop")
        if c:
            h, w = frame.shape[:2]
            x = int(round(c["x"] * w)); y = int(round(c["y"] * h))
            cw = max(2, int(round(c["w"] * w))); ch = max(2, int(round(c["h"] * h)))
            x = max(0, min(x, w - 2)); y = max(0, min(y, h - 2))
            cw = min(cw, w - x); ch = min(ch, h - y)
            frame = frame[y:y + ch, x:x + cw]
    return frame


def fit_into(frame: np.ndarray, out_w: int, out_h: int, mode: str = "cover", mirror: bool = False) -> np.ndarray:
    """Places `frame` into an out_w x out_h canvas, letterboxed (contain) or filled (cover)."""
    h, w = frame.shape[:2]
    if w == 0 or h == 0:
        return np.zeros((out_h, out_w, 3), np.uint8)
    scale = (min if mode == "contain" else max)(out_w / w, out_h / h)
    nw, nh = max(1, round(w * scale)), max(1, round(h * scale))
    resized = cv2.resize(frame, (nw, nh), interpolation=cv2.INTER_AREA if scale < 1 else cv2.INTER_LINEAR)
    canvas = np.zeros((out_h, out_w, 3), np.uint8)
    if mode == "contain":
        x0, y0 = (out_w - nw) // 2, (out_h - nh) // 2
        canvas[max(0, y0):y0 + nh, max(0, x0):x0 + nw] = resized[
            max(0, -y0):nh - max(0, (y0 + nh) - out_h), max(0, -x0):nw - max(0, (x0 + nw) - out_w)
        ]
    else:
        x0, y0 = (nw - out_w) // 2, (nh - out_h) // 2
        canvas[:, :] = resized[y0:y0 + out_h, x0:x0 + out_w]
    if mirror:
        canvas = cv2.flip(canvas, 1)
    return canvas


def placeholder(out_w: int, out_h: int, line1: str, line2: str) -> np.ndarray:
    canvas = np.zeros((out_h, out_w, 3), np.uint8)
    canvas[:] = (28, 22, 16)  # BGR dark navy-ish
    font = cv2.FONT_HERSHEY_SIMPLEX
    def put(text, y, scale, color):
        size = cv2.getTextSize(text, font, scale, 2)[0]
        cv2.putText(canvas, text, ((out_w - size[0]) // 2, y), font, scale, color, 2, cv2.LINE_AA)
    put(line1, out_h // 2 - 10, out_h / 480.0, (235, 230, 225))
    put(line2, out_h // 2 + 30, out_h / 720.0, (170, 160, 150))
    return canvas


def make_thumbnail(path: str, kind: str, size=(192, 108)) -> np.ndarray | None:
    if kind == "video":
        cap = cv2.VideoCapture(path)
        if not cap.isOpened():
            return None
        cap.set(cv2.CAP_PROP_POS_FRAMES, max(0, int(cap.get(cv2.CAP_PROP_FRAME_COUNT) * 0.1)))
        ok, frame = cap.read()
        cap.release()
        if not ok:
            return None
    else:
        frame = cv2.imread(path, cv2.IMREAD_COLOR)
        if frame is None:
            return None
    return fit_into(frame, size[0], size[1], "cover")
