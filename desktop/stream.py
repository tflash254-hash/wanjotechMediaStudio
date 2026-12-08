"""Draws the frames and sends them to the Watec VCamPro camera."""
import threading
import time

import vcam_driver
from core import render


class Streamer:
    def __init__(self, library):
        self.lib = library
        self._thread = None
        self._stop = threading.Event()
        self.error = None
        self.connected = False      # True once an app (the browser) has opened the camera
        self.running = False
        self.latest = None          # the picture most recently drawn (the preview shows the same one)
        self.device = vcam_driver.CAMERA_NAME

    def start(self, width, height, fps=30):
        if self.running:
            return True
        if not vcam_driver.is_installed():
            self.error = "The Watec VCamPro camera is not installed yet."
            return False
        self.error = None
        self._stop.clear()
        self.running = True
        self._thread = threading.Thread(target=self._run, args=(width, height, fps), daemon=True)
        self._thread.start()
        return True

    def _run(self, w, h, fps):
        sender = vcam_driver.Sender()
        try:
            period = 1.0 / fps
            nxt = time.perf_counter()
            while not self._stop.is_set():
                it = self.lib.current()
                src = it.frame(self.lib.loop) if it else None
                self.latest = src
                frame = render(src, it.view if it else {}, w, h, self.lib.fit, self.lib.mirror)
                self.connected = sender.send(frame)
                nxt += period
                delay = nxt - time.perf_counter()
                if delay > 0:
                    time.sleep(delay)
                else:
                    nxt = time.perf_counter()
        except Exception as e:
            self.error = "Streaming stopped: %s" % e
        finally:
            sender.close()
            self.connected = False
            self.running = False

    def stop(self):
        self._stop.set()
        if self._thread:
            self._thread.join(timeout=2)
        self.running = False
