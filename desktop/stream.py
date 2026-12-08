"""Sends the drawn frames to a Windows virtual camera (OBS Virtual Camera or Unity Capture)."""
import threading
import time

from core import render

NEED_DRIVER = (
    "No virtual camera driver was found.\n\n"
    "Install OBS Studio once (it includes 'OBS Virtual Camera'), or Unity Capture, "
    "then press Start streaming again. Restart your browser afterwards so it sees the new camera."
)


class Streamer:
    def __init__(self, library):
        self.lib = library
        self._thread = None
        self._stop = threading.Event()
        self.error = None
        self.device = ""
        self.running = False
        self.latest = None        # the picture most recently sent (the preview shows the same one)

    def start(self, width, height, fps=30):
        if self.running:
            return True
        try:
            import pyvirtualcam
        except Exception as e:                       # pragma: no cover
            self.error = "pyvirtualcam is missing: %s" % e
            return False
        cam = None
        last = None
        for backend in (None, "obs", "unitycapture"):
            try:
                cam = pyvirtualcam.Camera(width=width, height=height, fps=fps, fmt=pyvirtualcam.PixelFormat.RGB,
                                          **({"backend": backend} if backend else {}))
                break
            except Exception as e:
                last = e
        if cam is None:
            self.error = NEED_DRIVER + "\n\n(" + str(last) + ")"
            return False
        self.device = cam.device
        self.error = None
        self._stop.clear()
        self.running = True
        self._thread = threading.Thread(target=self._run, args=(cam, width, height, fps), daemon=True)
        self._thread.start()
        return True

    def _run(self, cam, w, h, fps):
        try:
            period = 1.0 / fps
            nxt = time.perf_counter()
            while not self._stop.is_set():
                it = self.lib.current()
                src = it.frame(self.lib.loop) if it else None
                self.latest = src
                frame = render(src, it.view if it else {}, w, h, self.lib.fit, self.lib.mirror)
                cam.send(frame)
                nxt += period
                delay = nxt - time.perf_counter()
                if delay > 0:
                    time.sleep(delay)
                else:
                    nxt = time.perf_counter()        # fell behind: do not try to catch up
        except Exception as e:                       # the camera was closed by the driver, etc.
            self.error = "Streaming stopped: %s" % e
        finally:
            try:
                cam.close()
            except Exception:
                pass
            self.running = False

    def stop(self):
        self._stop.set()
        if self._thread:
            self._thread.join(timeout=2)
        self.running = False
