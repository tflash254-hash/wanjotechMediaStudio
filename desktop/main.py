"""Watec VCamPro for Windows: load photos / videos, adjust them, and stream them to a virtual camera."""
import os
import platform
import subprocess
import sys

import numpy as np
from PySide6.QtCore import Qt, QTimer
from PySide6.QtGui import QImage, QPixmap
from PySide6.QtWidgets import (QApplication, QCheckBox, QComboBox, QFileDialog, QHBoxLayout, QLabel, QListWidget,
                               QListWidgetItem, QMainWindow, QMessageBox, QPushButton, QVBoxLayout, QWidget)

import core
import vcam_driver
from stream import Streamer

VERSION = "1.1.0"
NAME = "Watec VCamPro"
SIZES = {"1280x720 (HD)": (1280, 720), "1920x1080 (Full HD)": (1920, 1080), "640x480": (640, 480),
         "720x1280 (portrait)": (720, 1280)}


def laptop_name():
    """This computer's name and model, shown in the window (it does not change the camera's name)."""
    node = platform.node() or "this computer"
    model = ""
    if os.name == "nt":
        try:
            out = subprocess.run(
                ["powershell", "-NoProfile", "-Command", "(Get-CimInstance Win32_ComputerSystem | "
                 "ForEach-Object { $_.Manufacturer + ' ' + $_.Model })"],
                capture_output=True, text=True, timeout=6, creationflags=0x08000000)
            model = out.stdout.strip()
        except Exception:
            model = ""
    return node + (" · " + model if model else "")


def data_path():
    base = os.environ.get("APPDATA") or os.path.expanduser("~/.config")
    return os.path.join(base, "WatecVCamPro", "library.json")


class Preview(QLabel):
    """Shows the camera picture. Drag to move it, wheel to zoom."""

    def __init__(self, win):
        super().__init__()
        self.win = win
        self.setMinimumSize(360, 220)
        self.setAlignment(Qt.AlignCenter)
        self.setStyleSheet("background:#000;border-radius:10px;color:#889")
        self._last = None
        self.shown = (1, 1)

    def mousePressEvent(self, e):
        self._last = e.position()

    def mouseMoveEvent(self, e):
        if self._last is None:
            return
        dx = (e.position().x() - self._last.x()) / max(1, self.shown[0])
        dy = (e.position().y() - self._last.y()) / max(1, self.shown[1])
        self._last = e.position()
        self.win.drag(dx, dy)

    def mouseReleaseEvent(self, e):
        self._last = None
        self.win.lib.save()

    def wheelEvent(self, e):
        self.win.zoom(1.1 if e.angleDelta().y() > 0 else 1 / 1.1)


class Window(QMainWindow):
    def __init__(self):
        super().__init__()
        self.setWindowTitle("%s  v%s" % (NAME, VERSION))
        self.lib = core.Library(data_path())
        self.streamer = Streamer(self.lib)
        self.out_size = SIZES.get(self.lib.size, (1280, 720)) if self.lib.size in SIZES else (1280, 720)

        root = QWidget()
        self.setCentralWidget(root)
        col = QVBoxLayout(root)

        head = QLabel("<b>%s</b>  v%s<br><span style='color:#99a'>This laptop: %s</span>" % (NAME, VERSION, laptop_name()))
        col.addWidget(head)

        self.preview = Preview(self)
        col.addWidget(self.preview, 1)

        tools = QHBoxLayout()
        for label, fn in (("↺ 90", lambda: self.turn(False)), ("↻ 90", lambda: self.turn(True)),
                          ("Flip ⇆", lambda: self.flip("fx")), ("Flip ⇅", lambda: self.flip("fy")),
                          ("Zoom +", lambda: self.zoom(1.2)), ("Zoom −", lambda: self.zoom(1 / 1.2)),
                          ("Reset", self.reset)):
            b = QPushButton(label)
            b.clicked.connect(fn)
            tools.addWidget(b)
        col.addLayout(tools)

        self.list = QListWidget()
        self.list.setFixedHeight(110)
        self.list.currentRowChanged.connect(self.on_select)
        col.addWidget(self.list)

        row = QHBoxLayout()
        add = QPushButton("Load media")
        add.clicked.connect(self.load_media)
        rem = QPushButton("Remove")
        rem.clicked.connect(self.remove_current)
        prev, nxt = QPushButton("⏮"), QPushButton("⏭")
        prev.clicked.connect(lambda: self.step(-1))
        nxt.clicked.connect(lambda: self.step(1))
        for w in (add, rem, prev, nxt):
            row.addWidget(w)
        col.addLayout(row)

        opts = QHBoxLayout()
        self.cb_mirror = QCheckBox("Mirror")
        self.cb_whole = QCheckBox("Whole image")
        self.cb_loop = QCheckBox("Loop videos")
        self.cb_mirror.setChecked(self.lib.mirror)
        self.cb_whole.setChecked(self.lib.fit == "contain")
        self.cb_loop.setChecked(self.lib.loop)
        self.cb_mirror.toggled.connect(self.opt_changed)
        self.cb_whole.toggled.connect(self.opt_changed)
        self.cb_loop.toggled.connect(self.opt_changed)
        self.size_box = QComboBox()
        self.size_box.addItems(list(SIZES))
        for i, k in enumerate(SIZES):
            if SIZES[k] == self.out_size:
                self.size_box.setCurrentIndex(i)
        for w in (self.cb_mirror, self.cb_whole, self.cb_loop, QLabel("Size:"), self.size_box):
            opts.addWidget(w)
        col.addLayout(opts)

        self.status = QLabel("Virtual camera is OFF")
        self.status.setWordWrap(True)
        col.addWidget(self.status)
        self.install_btn = QPushButton("Install the Watec VCamPro camera (one time)")
        self.install_btn.clicked.connect(self.install_camera)
        self.install_btn.setVisible(not vcam_driver.is_installed())
        col.addWidget(self.install_btn)
        self.go = QPushButton("Start streaming")
        self.go.setMinimumHeight(44)
        self.go.clicked.connect(self.toggle)
        col.addWidget(self.go)

        self.refill()
        self.timer = QTimer(self)
        self.timer.timeout.connect(self.tick)
        self.timer.start(33)
        self.resize(560, 760)

    # ---- the list ----
    def refill(self):
        self.list.blockSignals(True)
        self.list.clear()
        for it in self.lib.items:
            QListWidgetItem(("\U0001F3AC " if it.is_video else "\U0001F5BC ") + os.path.basename(it.path), self.list)
        if self.lib.items:
            self.list.setCurrentRow(self.lib.index)
        self.list.blockSignals(False)

    def load_media(self):
        files, _ = QFileDialog.getOpenFileNames(self, "Load photos or videos", "",
                                                "Media (*.jpg *.jpeg *.png *.bmp *.webp *.mp4 *.mov *.mkv *.avi *.webm *.m4v)")
        if files:
            self.lib.add(files)
            self.refill()

    def remove_current(self):
        it = self.lib.current()
        if it:
            self.lib.remove(it.id)
            self.refill()

    def on_select(self, row):
        if row >= 0:
            self.lib.select(row)

    def step(self, d):
        if self.lib.items:
            self.lib.select(self.lib.index + d)
            self.list.setCurrentRow(self.lib.index)

    # ---- adjusting the file ----
    def view(self):
        it = self.lib.current()
        return it.view if it else None

    def aspect(self):
        return self.out_size[0] / self.out_size[1]

    def drag(self, dx, dy):
        it = self.lib.current()
        if it:
            core.pan(it.view, it.frame(False) if not it.is_video else self._src(it), dx, dy, self.aspect(),
                     self.lib.fit, self.lib.mirror)

    def zoom(self, f):
        v = self.view()
        if v:
            core.zoom(v, f)
            self.lib.save()

    def turn(self, cw):
        v = self.view()
        if v:
            core.turn(v, cw)
            self.lib.save()

    def flip(self, key):
        v = self.view()
        if v:
            v[key] = not v[key]
            self.lib.save()

    def reset(self):
        it = self.lib.current()
        if it:
            it.view.update(core.default_view())
            self.lib.save()

    def opt_changed(self):
        self.lib.mirror = self.cb_mirror.isChecked()
        self.lib.fit = "contain" if self.cb_whole.isChecked() else "cover"
        self.lib.loop = self.cb_loop.isChecked()
        self.lib.size = self.size_box.currentText()
        self.lib.save()

    # ---- streaming ----
    def toggle(self):
        if self.streamer.running:
            self.streamer.stop()
            self.go.setText("Start streaming")
            return
        if not self.lib.items:
            QMessageBox.information(self, NAME, "Load a photo or video first.")
            return
        if not vcam_driver.is_installed() and not self.install_camera():
            return
        self.out_size = SIZES[self.size_box.currentText()]
        self.lib.size = self.size_box.currentText()
        self.lib.save()
        if self.streamer.start(*self.out_size):
            self.go.setText("Stop streaming")
        else:
            QMessageBox.warning(self, NAME, self.streamer.error or "Could not start the virtual camera.")

    def install_camera(self):
        ok = QMessageBox.question(
            self, NAME,
            "This adds a camera called \"%s\" to Windows so browsers and apps can use it.\n\n"
            "Windows will ask for administrator permission once. Continue?" % vcam_driver.CAMERA_NAME)
        if ok != QMessageBox.Yes:
            return False
        self.status.setText("Installing the camera...")
        QApplication.processEvents()
        done = vcam_driver.install()
        self.install_btn.setVisible(not done)
        if done:
            QMessageBox.information(self, NAME, "Done. Restart your browser, then it will list \"%s\" as a camera."
                                    % vcam_driver.CAMERA_NAME)
        else:
            QMessageBox.warning(self, NAME, "The camera was not installed (permission was refused or it failed). "
                                "Try again and choose Yes on the Windows prompt.")
        return done

    def _src(self, it):
        return self.streamer.latest if self.streamer.running else it.frame(self.lib.loop)

    def tick(self):
        it = self.lib.current()
        src = self._src(it) if it else None
        w, h = self.preview.width() - 4, self.preview.height() - 4
        a = self.aspect()
        pw, ph = (w, int(w / a)) if w / a <= h else (int(h * a), h)
        pw, ph = max(2, pw), max(2, ph)
        self.preview.shown = (pw, ph)
        if it is None or src is None:
            self.preview.setText("Load a photo or video")
        else:
            frame = core.render(src, it.view, pw, ph, self.lib.fit, self.lib.mirror)
            img = QImage(frame.data, pw, ph, pw * 3, QImage.Format_RGB888)
            self.preview.setPixmap(QPixmap.fromImage(img.copy()))
        if self.streamer.running:
            self.status.setText("Streaming to: %s  —  pick it as the camera in your browser" % self.streamer.device)
        elif self.streamer.error and self.go.text() == "Stop streaming":
            self.go.setText("Start streaming")
            self.status.setText(self.streamer.error)
        else:
            self.status.setText("Virtual camera is OFF")

    def closeEvent(self, e):
        self.streamer.stop()
        self.lib.save()
        super().closeEvent(e)


def main():
    app = QApplication(sys.argv)
    w = Window()
    w.show()
    sys.exit(app.exec())


if __name__ == "__main__":
    main()
