"""
Crop / rotate dialog. Free / 1:1 / 3:4 / 4:3 presets, drag-to-move, drag-corner-to-resize,
numeric width/height, 90-degree rotate. Produces the same `edit` dict media_engine applies.
"""
from __future__ import annotations

import cv2
import numpy as np
from PyQt6.QtCore import Qt, QRect, QPoint, QSize
from PyQt6.QtGui import QImage, QPixmap, QPainter, QPen, QColor
from PyQt6.QtWidgets import (QDialog, QVBoxLayout, QHBoxLayout, QLabel, QPushButton,
                              QSpinBox, QWidget, QButtonGroup, QSizePolicy)

from media_engine import PRESETS

HANDLE = 10


def bgr_to_qimage(frame: np.ndarray) -> QImage:
    rgb = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
    h, w = rgb.shape[:2]
    return QImage(rgb.data, w, h, rgb.strides[0], QImage.Format.Format_RGB888).copy()


class CropCanvas(QWidget):
    """Draws the rotated picture and a draggable/resizable crop rectangle over it."""

    def __init__(self, full_frame: np.ndarray, parent=None):
        super().__init__(parent)
        self.setMinimumSize(360, 240)
        self.setSizePolicy(QSizePolicy.Policy.Expanding, QSizePolicy.Policy.Expanding)
        self._base_frame = full_frame        # un-rotated source frame (BGR)
        self.rot = 0                          # quarter turns
        self.ratio = None                     # locked w/h or None
        self.rect_px = None                   # crop rect, in rotated-picture pixel coords
        self._scale = 1.0
        self._offset = QPoint(0, 0)
        self._drag = None
        self._rotate_source()
        self.on_change = lambda: None

    # ---- geometry ---------------------------------------------------------------
    def _rotate_source(self):
        f = self._base_frame
        if self.rot == 1:
            f = cv2.rotate(f, cv2.ROTATE_90_CLOCKWISE)
        elif self.rot == 2:
            f = cv2.rotate(f, cv2.ROTATE_180)
        elif self.rot == 3:
            f = cv2.rotate(f, cv2.ROTATE_90_COUNTERCLOCKWISE)
        self._rotated = f
        h, w = f.shape[:2]
        self._pic_size = QSize(w, h)
        self._qimg = bgr_to_qimage(f)
        if self.rect_px is None:
            self.rect_px = QRect(0, 0, w, h)

    def set_rotation(self, rot: int):
        self.rot = rot % 4
        self.rect_px = None
        self._rotate_source()
        self._fit_rect_to_ratio()
        self.update()
        self.on_change()

    def set_ratio(self, ratio):
        self.ratio = ratio
        self._fit_rect_to_ratio()
        self.update()
        self.on_change()

    def _fit_rect_to_ratio(self):
        w, h = self._pic_size.width(), self._pic_size.height()
        if self.ratio is None:
            self.rect_px = QRect(0, 0, w, h)
            return
        cw, ch = w, w / self.ratio
        if ch > h:
            ch, cw = h, h * self.ratio
        cx, cy = w / 2, h / 2
        self.rect_px = QRect(int(cx - cw / 2), int(cy - ch / 2), int(cw), int(ch))

    def set_size(self, w: int, h: int):
        W, H = self._pic_size.width(), self._pic_size.height()
        w = max(16, min(w, W)); h = max(16, min(h, H))
        if self.ratio:
            h = w / self.ratio
            if h > H:
                h = H; w = h * self.ratio
        r = self.rect_px
        cx, cy = r.x() + r.width() / 2, r.y() + r.height() / 2
        x = max(0, min(cx - w / 2, W - w))
        y = max(0, min(cy - h / 2, H - h))
        self.rect_px = QRect(int(x), int(y), int(w), int(h))
        self.update()
        self.on_change()

    # ---- drawing ------------------------------------------------------------------
    def _layout(self):
        avail = self.rect().adjusted(8, 8, -8, -8)
        pw, ph = self._pic_size.width(), self._pic_size.height()
        scale = min(avail.width() / pw, avail.height() / ph, 2.0)
        dw, dh = pw * scale, ph * scale
        ox = avail.x() + (avail.width() - dw) / 2
        oy = avail.y() + (avail.height() - dh) / 2
        self._scale = scale
        self._offset = QPoint(int(ox), int(oy))

    def to_screen(self, r: QRect) -> QRect:
        s = self._scale
        return QRect(int(self._offset.x() + r.x() * s), int(self._offset.y() + r.y() * s),
                     int(r.width() * s), int(r.height() * s))

    def paintEvent(self, _ev):
        self._layout()
        p = QPainter(self)
        p.fillRect(self.rect(), QColor(8, 10, 15))
        target = self.to_screen(QRect(0, 0, self._pic_size.width(), self._pic_size.height()))
        p.drawImage(target, self._qimg)
        # dim everything outside the crop rect
        box = self.to_screen(self.rect_px)
        p.setBrush(QColor(0, 0, 0, 150))
        p.setPen(Qt.PenStyle.NoPen)
        for part in (QRect(target.left(), target.top(), target.width(), box.top() - target.top()),
                     QRect(target.left(), box.bottom(), target.width(), target.bottom() - box.bottom()),
                     QRect(target.left(), box.top(), box.left() - target.left(), box.height()),
                     QRect(box.right(), box.top(), target.right() - box.right(), box.height())):
            p.drawRect(part)
        p.setPen(QPen(QColor(255, 255, 255), 2))
        p.setBrush(Qt.BrushStyle.NoBrush)
        p.drawRect(box)
        p.setBrush(QColor(255, 255, 255))
        for hx, hy in self._handle_points(box):
            p.drawRect(QRect(hx - HANDLE // 2, hy - HANDLE // 2, HANDLE, HANDLE))
        p.setPen(QColor(230, 230, 230))
        p.drawText(box.adjusted(6, 4, -6, -4), Qt.AlignmentFlag.AlignTop | Qt.AlignmentFlag.AlignHCenter,
                   f"{self.rect_px.width()} × {self.rect_px.height()}")

    def _handle_points(self, box: QRect):
        return [(box.left(), box.top()), (box.center().x(), box.top()), (box.right(), box.top()),
                (box.right(), box.center().y()), (box.right(), box.bottom()),
                (box.center().x(), box.bottom()), (box.left(), box.bottom()), (box.left(), box.center().y())]

    _DIRS = ["nw", "n", "ne", "e", "se", "s", "sw", "w"]

    # ---- interaction ----------------------------------------------------------------
    def mousePressEvent(self, ev):
        box = self.to_screen(self.rect_px)
        pos = ev.position().toPoint()
        for (hx, hy), d in zip(self._handle_points(box), self._DIRS):
            if QRect(hx - HANDLE, hy - HANDLE, HANDLE * 2, HANDLE * 2).contains(pos):
                self._drag = {"mode": "resize", "dir": d, "start": QRect(self.rect_px), "pos": pos}
                return
        if box.contains(pos):
            self._drag = {"mode": "move", "start": QRect(self.rect_px), "pos": pos}

    def mouseMoveEvent(self, ev):
        if not self._drag:
            return
        pos = ev.position().toPoint()
        dx = (pos.x() - self._drag["pos"].x()) / self._scale
        dy = (pos.y() - self._drag["pos"].y()) / self._scale
        W, H = self._pic_size.width(), self._pic_size.height()
        r0 = self._drag["start"]
        if self._drag["mode"] == "move":
            x = max(0, min(r0.x() + dx, W - r0.width()))
            y = max(0, min(r0.y() + dy, H - r0.height()))
            self.rect_px = QRect(int(x), int(y), r0.width(), r0.height())
        else:
            self._resize(r0, self._drag["dir"], dx, dy, W, H)
        self.update()
        self.on_change()

    def mouseReleaseEvent(self, _ev):
        self._drag = None

    def _resize(self, r0: QRect, d: str, dx: float, dy: float, W: int, H: int):
        x0, y0, x1, y1 = r0.left(), r0.top(), r0.right() + 1, r0.bottom() + 1
        if "w" in d: x0 = max(0, min(x0 + dx, x1 - 16))
        if "e" in d: x1 = max(x0 + 16, min(x1 + dx, W))
        if "n" in d: y0 = max(0, min(y0 + dy, y1 - 16))
        if "s" in d: y1 = max(y0 + 16, min(y1 + dy, H))
        if self.ratio:
            if len(d) == 2:  # corner: keep ratio from the fixed opposite corner
                ax = x1 if "w" in d else x0
                ay = y1 if "n" in d else y0
                w = max(16, (x1 - x0) if ("w" in d or "e" in d) else (y1 - y0) * self.ratio)
                w = min(w, ax if "w" in d else W - ax, (ay if "n" in d else H - ay) * self.ratio)
                h = w / self.ratio
                x0 = ax - w if "w" in d else ax
                x1 = x0 + w
                y0 = ay - h if "n" in d else ay
                y1 = y0 + h
            elif d in ("e", "w"):
                cy = (r0.top() + r0.bottom() + 1) / 2
                w = max(16, min(x1 - x0, H * self.ratio))
                h = w / self.ratio
                y0 = max(0, cy - h / 2); y1 = min(H, y0 + h)
            else:
                cx = (r0.left() + r0.right() + 1) / 2
                h = max(16, min(y1 - y0, W / self.ratio))
                w = h * self.ratio
                x0 = max(0, cx - w / 2); x1 = min(W, x0 + w)
        self.rect_px = QRect(int(x0), int(y0), int(x1 - x0), int(y1 - y0))


class CropEditorDialog(QDialog):
    def __init__(self, full_frame: np.ndarray, existing_edit: dict | None, parent=None):
        super().__init__(parent)
        self.setWindowTitle("Crop / Rotate — WanjoTech Virtual Camera")
        self.resize(760, 520)
        self.result_edit = existing_edit

        self.canvas = CropCanvas(full_frame)
        if existing_edit:
            self.canvas.rot = existing_edit.get("rot", 0) % 4
            self.canvas._rotate_source()
            c = existing_edit.get("crop")
            if c:
                w, h = self.canvas._pic_size.width(), self.canvas._pic_size.height()
                self.canvas.rect_px = QRect(int(c["x"] * w), int(c["y"] * h), int(c["w"] * w), int(c["h"] * h))
            self.canvas.ratio = PRESETS.get(existing_edit.get("preset", "free"))

        root = QVBoxLayout(self)
        root.addWidget(self.canvas, 1)

        presets_row = QHBoxLayout()
        self.preset_group = QButtonGroup(self)
        self._preset_name = existing_edit.get("preset", "free") if existing_edit else "free"
        for label, key in [("Free", "free"), ("1 : 1", "1:1"), ("3 : 4", "3:4"), ("4 : 3", "4:3")]:
            b = QPushButton(label)
            b.setCheckable(True)
            b.setChecked(key == self._preset_name)
            b.clicked.connect(lambda _=False, k=key: self._set_preset(k))
            self.preset_group.addButton(b)
            presets_row.addWidget(b)
        presets_row.addStretch(1)
        root.addLayout(presets_row)

        size_row = QHBoxLayout()
        size_row.addWidget(QLabel("Width"))
        self.w_box = QSpinBox(); self.w_box.setRange(16, 8000)
        size_row.addWidget(self.w_box)
        size_row.addWidget(QLabel("Height"))
        self.h_box = QSpinBox(); self.h_box.setRange(16, 8000)
        size_row.addWidget(self.h_box)
        size_row.addStretch(1)
        rotL = QPushButton("↶ Rotate left"); rotR = QPushButton("Rotate right ↷")
        rotL.clicked.connect(lambda: self._rotate(-1))
        rotR.clicked.connect(lambda: self._rotate(1))
        size_row.addWidget(rotL); size_row.addWidget(rotR)
        root.addLayout(size_row)

        btn_row = QHBoxLayout()
        reset_btn = QPushButton("Reset")
        reset_btn.clicked.connect(self._reset)
        cancel_btn = QPushButton("Cancel")
        cancel_btn.clicked.connect(self.reject)
        save_btn = QPushButton("Save")
        save_btn.setDefault(True)
        save_btn.clicked.connect(self._save)
        btn_row.addWidget(reset_btn)
        btn_row.addStretch(1)
        btn_row.addWidget(cancel_btn)
        btn_row.addWidget(save_btn)
        root.addLayout(btn_row)

        self.canvas.on_change = self._sync_inputs
        self.w_box.editingFinished.connect(lambda: self.canvas.set_size(self.w_box.value(), self.h_box.value()))
        self.h_box.editingFinished.connect(lambda: self.canvas.set_size(self.w_box.value(), self.h_box.value()))
        self.canvas.set_ratio(self.canvas.ratio)
        self._sync_inputs()

    def _set_preset(self, key):
        self._preset_name = key
        self.canvas.set_ratio(PRESETS.get(key))

    def _rotate(self, d):
        self.canvas.set_rotation(self.canvas.rot + d)

    def _reset(self):
        self._preset_name = "free"
        for b in self.preset_group.buttons():
            b.setChecked(b.text() == "Free")
        self.canvas.set_rotation(0)
        self.canvas.set_ratio(None)

    def _sync_inputs(self):
        self.w_box.blockSignals(True); self.h_box.blockSignals(True)
        self.w_box.setValue(self.canvas.rect_px.width())
        self.h_box.setValue(self.canvas.rect_px.height())
        self.w_box.blockSignals(False); self.h_box.blockSignals(False)

    def _save(self):
        w, h = self.canvas._pic_size.width(), self.canvas._pic_size.height()
        r = self.canvas.rect_px
        full = r.x() <= 0 and r.y() <= 0 and r.width() >= w - 1 and r.height() >= h - 1
        if self.canvas.rot == 0 and full:
            self.result_edit = None
        else:
            self.result_edit = {
                "rot": self.canvas.rot,
                "crop": {"x": r.x() / w, "y": r.y() / h, "w": r.width() / w, "h": r.height() / h},
                "preset": self._preset_name,
            }
        self.accept()
