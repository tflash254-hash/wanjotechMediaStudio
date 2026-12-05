"""
Feeds the current (edited) frame to the OS's virtual camera, via pyvirtualcam.
pyvirtualcam needs a backend already installed on the machine:
  Windows / macOS: the free OBS Virtual Camera driver (install OBS Studio once; OBS itself
                   does not need to be running afterwards).
  Linux:           v4l2loopback (sudo modprobe v4l2loopback).
Nothing here fakes a device name or identity: it is a plain, named "WanjoTech Virtual Camera".
"""
from __future__ import annotations

import threading
import time

import cv2
import numpy as np

try:
    import pyvirtualcam
except Exception:  # pragma: no cover - import is optional until actually started
    pyvirtualcam = None

from media_engine import FrameSource, apply_edit, fit_into, placeholder

WIDTH, HEIGHT, FPS = 1280, 720, 30


class VirtualCameraWorker(threading.Thread):
    """Background thread: on/off, pulls settings from a callback each frame."""

    def __init__(self, get_state):
        super().__init__(daemon=True)
        self.get_state = get_state  # callable -> dict(enabled, item, path, kind, edit, mirror, fit, loop)
        self._stop = threading.Event()
        self._source = FrameSource()
        self.last_error = None

    def stop(self):
        self._stop.set()

    def run(self):
        cam = None
        current_path = None
        try:
            if pyvirtualcam is None:
                self.last_error = "pyvirtualcam is not installed."
                return
            while not self._stop.is_set():
                st = self.get_state()
                if not st.get("enabled"):
                    time.sleep(0.1)
                    continue
                if cam is None:
                    try:
                        cam = pyvirtualcam.Camera(width=WIDTH, height=HEIGHT, fps=FPS,
                                                   print_fps=False, fmt=pyvirtualcam.PixelFormat.BGR)
                        self.last_error = None
                    except Exception as e:
                        self.last_error = str(e)
                        time.sleep(1.0)
                        continue

                item = st.get("item")
                if item:
                    path = st.get("path")
                    if path != current_path:
                        self._source.load(path, st.get("kind", "image"))
                        current_path = path
                    frame = self._source.frame(loop=st.get("loop", True))
                    if frame is None:
                        frame = placeholder(WIDTH, HEIGHT, "WanjoTech Virtual Camera", "Could not read this file")
                    else:
                        frame = apply_edit(frame, st.get("edit"))
                else:
                    current_path = None
                    self._source.clear()
                    frame = placeholder(WIDTH, HEIGHT, "WanjoTech Virtual Camera",
                                         "Add a photo or video in the app")

                out = fit_into(frame, WIDTH, HEIGHT, st.get("fit", "cover"), st.get("mirror", False))
                rgb = cv2.cvtColor(out, cv2.COLOR_BGR2RGB)
                try:
                    cam.send(rgb)
                    cam.sleep_until_next_frame()
                except Exception as e:
                    self.last_error = str(e)
                    try:
                        cam.close()
                    except Exception:
                        pass
                    cam = None
                    time.sleep(1.0)
        finally:
            if cam is not None:
                try:
                    cam.close()
                except Exception:
                    pass
