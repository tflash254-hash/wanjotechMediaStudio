"""
WanjoTech Virtual Camera (Desktop)
Create sessions, add photos/videos, crop/rotate, step through them with Next/Prev,
and stream the current one to a real system virtual camera.
"""
from __future__ import annotations

import sys

import cv2
from PyQt6.QtCore import Qt, QTimer, QSize
from PyQt6.QtGui import QImage, QPixmap, QIcon
from PyQt6.QtWidgets import (
    QApplication, QMainWindow, QWidget, QVBoxLayout, QHBoxLayout, QGridLayout,
    QLabel, QPushButton, QComboBox, QCheckBox, QListWidget, QListWidgetItem,
    QFileDialog, QInputDialog, QMessageBox, QFrame, QSizePolicy, QStatusBar
)

from store import Store
from media_engine import FrameSource, apply_edit, fit_into, placeholder, make_thumbnail
from virtual_cam import VirtualCameraWorker, WIDTH, HEIGHT
from crop_editor import CropEditorDialog, bgr_to_qimage

APP_TITLE = "WanjoTech Virtual Camera"


def frame_to_pixmap(frame, box: QSize) -> QPixmap:
    img = fit_into(frame, box.width(), box.height(), "contain")
    return QPixmap.fromImage(bgr_to_qimage(img))


class MainWindow(QMainWindow):
    def __init__(self):
        super().__init__()
        self.setWindowTitle(APP_TITLE)
        self.resize(900, 640)
        self.store = Store()
        self.preview_source = FrameSource()

        self._build_ui()
        self._wire_events()

        self.cam_worker = VirtualCameraWorker(self._camera_state)
        self.cam_worker.start()

        self.timer = QTimer(self)
        self.timer.timeout.connect(self._tick_preview)
        self.timer.start(33)

        self.refresh_all()

    # ---------------------------------------------------------------- UI build
    def _build_ui(self):
        central = QWidget()
        self.setCentralWidget(central)
        root = QVBoxLayout(central)

        # header
        head = QHBoxLayout()
        title = QLabel(f"<b>{APP_TITLE}</b>")
        self.chip = QLabel("OFF")
        self.chip.setStyleSheet("background:#2a2f3d;color:#8b93a7;padding:2px 10px;border-radius:10px;font-weight:600;")
        self.pin_btn = QPushButton("\U0001F4CC Pin on top")
        self.pin_btn.setCheckable(True)
        self.enable_box = QCheckBox("Camera ON")
        head.addWidget(title); head.addWidget(self.chip); head.addStretch(1)
        head.addWidget(self.pin_btn); head.addWidget(self.enable_box)
        root.addLayout(head)

        # sessions row
        srow = QHBoxLayout()
        self.session_combo = QComboBox()
        self.new_btn = QPushButton("+ New")
        self.rename_btn = QPushButton("Rename")
        self.delete_btn = QPushButton("Delete")
        srow.addWidget(self.session_combo, 1)
        srow.addWidget(self.new_btn); srow.addWidget(self.rename_btn); srow.addWidget(self.delete_btn)
        root.addLayout(srow)

        # preview + media grid
        mid = QHBoxLayout()
        left = QVBoxLayout()
        self.preview = QLabel()
        self.preview.setMinimumSize(420, 260)
        self.preview.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.preview.setStyleSheet("background:#000; border:1px solid #2a2f3d; border-radius:8px;")
        left.addWidget(self.preview, 1)

        transport = QHBoxLayout()
        self.prev_btn = QPushButton("‹ Prev")
        self.counter = QLabel("0 / 0")
        self.counter.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.next_btn = QPushButton("Next ›")
        self.crop_btn = QPushButton("✂ Crop / Rotate")
        transport.addWidget(self.prev_btn); transport.addWidget(self.counter, 1)
        transport.addWidget(self.next_btn); transport.addWidget(self.crop_btn)
        left.addLayout(transport)

        opts = QHBoxLayout()
        self.mirror_box = QCheckBox("Mirror")
        self.loop_box = QCheckBox("Loop videos")
        self.loop_box.setChecked(True)
        self.fit_combo = QComboBox()
        self.fit_combo.addItems(["Fill frame", "Whole image"])
        opts.addWidget(self.mirror_box); opts.addWidget(self.loop_box)
        opts.addWidget(QLabel("Fit:")); opts.addWidget(self.fit_combo)
        opts.addStretch(1)
        left.addLayout(opts)

        mid.addLayout(left, 1)

        right = QVBoxLayout()
        mrow = QHBoxLayout()
        mrow.addWidget(QLabel("<b>Media</b>")); mrow.addStretch(1)
        self.add_btn = QPushButton("+ Add photos / videos")
        self.remove_btn = QPushButton("Remove selected")
        mrow.addWidget(self.add_btn); mrow.addWidget(self.remove_btn)
        right.addLayout(mrow)
        self.media_list = QListWidget()
        self.media_list.setIconSize(QSize(120, 68))
        self.media_list.setSpacing(4)
        right.addWidget(self.media_list, 1)
        mid.addLayout(right, 1)

        root.addLayout(mid)
        self.status = QStatusBar()
        self.setStatusBar(self.status)
        self.status.showMessage("Add a session and some media, then switch the camera ON.")

    def _wire_events(self):
        self.new_btn.clicked.connect(self.on_new_session)
        self.rename_btn.clicked.connect(self.on_rename_session)
        self.delete_btn.clicked.connect(self.on_delete_session)
        self.session_combo.currentIndexChanged.connect(self.on_session_change)
        self.add_btn.clicked.connect(self.on_add_media)
        self.remove_btn.clicked.connect(self.on_remove_media)
        self.media_list.itemDoubleClicked.connect(self.on_pick_item)
        self.prev_btn.clicked.connect(lambda: (self.store.step(-1), self.refresh_all()))
        self.next_btn.clicked.connect(lambda: (self.store.step(1), self.refresh_all()))
        self.crop_btn.clicked.connect(self.on_crop)
        self.enable_box.toggled.connect(self.on_toggle_enable)
        self.mirror_box.toggled.connect(self.on_setting_changed)
        self.loop_box.toggled.connect(self.on_setting_changed)
        self.fit_combo.currentIndexChanged.connect(self.on_setting_changed)
        self.pin_btn.toggled.connect(self.on_pin)

    # ---------------------------------------------------------------- sessions
    def on_new_session(self):
        name, ok = QInputDialog.getText(self, "New session", "Session name:")
        if ok:
            self.store.new_session(name)
            self.refresh_all()

    def on_rename_session(self):
        s = self.store.active_session()
        if not s:
            return
        name, ok = QInputDialog.getText(self, "Rename session", "Session name:", text=s["name"])
        if ok:
            self.store.rename_session(s["id"], name)
            self.refresh_all()

    def on_delete_session(self):
        s = self.store.active_session()
        if not s:
            return
        if QMessageBox.question(self, "Delete session", f'Delete "{s["name"]}" and its {len(s["items"])} file(s)?') \
                == QMessageBox.StandardButton.Yes:
            self.store.delete_session(s["id"])
            self.refresh_all()

    def on_session_change(self, _i):
        sid = self.session_combo.currentData()
        if sid:
            self.store.set_active_session(sid)
            self.refresh_all()

    # ---------------------------------------------------------------- media
    def on_add_media(self):
        s = self.store.active_session()
        if not s:
            QMessageBox.information(self, APP_TITLE, "Create a session first.")
            return
        paths, _ = QFileDialog.getOpenFileNames(
            self, "Add photos / videos", "",
            "Photos and videos (*.jpg *.jpeg *.png *.bmp *.webp *.gif *.mp4 *.mov *.m4v *.webm *.avi *.mkv)")
        for p in paths:
            self.store.add_media(s["id"], p)
        self.refresh_all()

    def on_remove_media(self):
        s = self.store.active_session()
        item = self.media_list.currentItem()
        if not s or not item:
            return
        self.store.remove_media(s["id"], item.data(Qt.ItemDataRole.UserRole))
        self.refresh_all()

    def on_pick_item(self, item: QListWidgetItem):
        s = self.store.active_session()
        if not s:
            return
        item_id = item.data(Qt.ItemDataRole.UserRole)
        idx = next((i for i, it in enumerate(s["items"]) if it["id"] == item_id), 0)
        self.store.select(idx)
        self.refresh_all()

    def on_crop(self):
        s = self.store.active_session()
        item = self.store.current_item()
        if not s or not item:
            return
        path = self.store.item_path(item)
        frame = None
        if item["type"] == "video":
            cap = cv2.VideoCapture(path)
            ok, frame = cap.read()
            cap.release()
        else:
            frame = cv2.imread(path, cv2.IMREAD_COLOR)
        if frame is None:
            QMessageBox.warning(self, APP_TITLE, "This file could not be opened.")
            return
        dlg = CropEditorDialog(frame, item.get("edit"), self)
        if dlg.exec():
            self.store.set_edit(s["id"], item["id"], dlg.result_edit)
            self.refresh_all()

    # ---------------------------------------------------------------- settings
    def on_toggle_enable(self, checked):
        self.store.data["enabled"] = checked
        self.store.save()
        self.refresh_chip()

    def on_setting_changed(self, *_):
        self.store.data["mirror"] = self.mirror_box.isChecked()
        self.store.data["loop_video"] = self.loop_box.isChecked()
        self.store.data["fit"] = "contain" if self.fit_combo.currentIndex() == 1 else "cover"
        self.store.save()

    def on_pin(self, checked):
        flags = self.windowFlags()
        if checked:
            self.setWindowFlags(flags | Qt.WindowType.WindowStaysOnTopHint)
            self.pin_btn.setText("\U0001F4CC Pinned")
        else:
            self.setWindowFlags(flags & ~Qt.WindowType.WindowStaysOnTopHint)
            self.pin_btn.setText("\U0001F4CC Pin on top")
        self.show()

    # ---------------------------------------------------------------- refresh
    def refresh_chip(self):
        s = self.store.active_session()
        enabled = self.store.data["enabled"]
        if not enabled:
            self.chip.setText("OFF"); self.chip.setStyleSheet(
                "background:#2a2f3d;color:#8b93a7;padding:2px 10px;border-radius:10px;font-weight:600;")
        elif not s or not s["items"]:
            self.chip.setText("ADD MEDIA"); self.chip.setStyleSheet(
                "background:rgba(251,191,36,.15);color:#fbbf24;padding:2px 10px;border-radius:10px;font-weight:600;")
        else:
            self.chip.setText("LIVE"); self.chip.setStyleSheet(
                "background:rgba(52,211,153,.15);color:#34d399;padding:2px 10px;border-radius:10px;font-weight:600;")
        if self.cam_worker.last_error and enabled:
            self.status.showMessage("Virtual camera problem: " + self.cam_worker.last_error)

    def refresh_all(self):
        self.session_combo.blockSignals(True)
        self.session_combo.clear()
        for s in self.store.data["sessions"]:
            self.session_combo.addItem(f'{s["name"]} ({len(s["items"])})', s["id"])
        idx = next((i for i, s in enumerate(self.store.data["sessions"])
                    if s["id"] == self.store.data["active_session_id"]), -1)
        if idx >= 0:
            self.session_combo.setCurrentIndex(idx)
        self.session_combo.blockSignals(False)

        has_session = self.store.active_session() is not None
        for w in (self.rename_btn, self.delete_btn, self.add_btn, self.crop_btn):
            w.setEnabled(has_session)

        self.enable_box.blockSignals(True)
        self.enable_box.setChecked(self.store.data["enabled"])
        self.enable_box.blockSignals(False)
        self.mirror_box.setChecked(self.store.data["mirror"])
        self.loop_box.setChecked(self.store.data["loop_video"])
        self.fit_combo.setCurrentIndex(1 if self.store.data["fit"] == "contain" else 0)

        self._refresh_media_list()
        self.refresh_chip()

    def _refresh_media_list(self):
        s = self.store.active_session()
        self.media_list.clear()
        if not s:
            self.counter.setText("0 / 0")
            return
        for i, it in enumerate(s["items"]):
            label = ("▶ " if it["type"] == "video" else "") + it["name"]
            li = QListWidgetItem(label)
            li.setData(Qt.ItemDataRole.UserRole, it["id"])
            thumb = make_thumbnail(self.store.item_path(it), it["type"])
            if thumb is not None:
                li.setIcon(QIcon(QPixmap.fromImage(bgr_to_qimage(thumb))))
            if i == s["index"]:
                li.setSelected(True)
                self.media_list.setCurrentItem(li)
            self.media_list.addItem(li)
        self.counter.setText(f'{s["index"] + 1 if s["items"] else 0} / {len(s["items"])}')

    # ---------------------------------------------------------------- preview tick
    def _tick_preview(self):
        item = self.store.current_item()
        box = self.preview.size()
        if not item:
            frame = placeholder(max(320, box.width()), max(180, box.height()),
                                 APP_TITLE, "Add a photo or video to project it as your camera.")
        else:
            path = self.store.item_path(item)
            self.preview_source.load(path, item["type"], loop=self.store.data["loop_video"])
            frame = self.preview_source.frame(loop=self.store.data["loop_video"])
            if frame is None:
                frame = placeholder(max(320, box.width()), max(180, box.height()),
                                     APP_TITLE, "This file could not be read.")
            else:
                frame = apply_edit(frame, item.get("edit"))
        self.preview.setPixmap(frame_to_pixmap(frame, box))

    def _camera_state(self):
        item = self.store.current_item()
        return {
            "enabled": self.store.data["enabled"],
            "item": item,
            "path": self.store.item_path(item) if item else None,
            "kind": item["type"] if item else None,
            "edit": item.get("edit") if item else None,
            "mirror": self.store.data["mirror"],
            "fit": self.store.data["fit"],
            "loop": self.store.data["loop_video"],
        }

    def closeEvent(self, ev):
        self.cam_worker.stop()
        ev.accept()


def main():
    app = QApplication(sys.argv)
    app.setApplicationName(APP_TITLE)
    win = MainWindow()
    win.show()
    sys.exit(app.exec())


if __name__ == "__main__":
    main()
