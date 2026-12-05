"""
WanjoTech Virtual Camera (Desktop)
Session + media persistence. Everything lives under the user's own app-data folder:
    Windows: %APPDATA%\\WanjoTechVirtualCamera
    Linux/Mac: ~/.wanjotechvirtualcamera
Sessions and settings are one JSON file; each photo/video is copied into media/ next to it.
"""
import json
import os
import shutil
import sys
import time
import uuid
from pathlib import Path

APP_NAME = "WanjoTechVirtualCamera"


def app_dir() -> Path:
    if sys.platform.startswith("win"):
        base = os.environ.get("APPDATA") or str(Path.home())
        d = Path(base) / APP_NAME
    else:
        d = Path.home() / f".{APP_NAME.lower()}"
    (d / "media").mkdir(parents=True, exist_ok=True)
    return d


def media_dir() -> Path:
    return app_dir() / "media"


def state_file() -> Path:
    return app_dir() / "state.json"


DEFAULTS = {
    "sessions": [],          # [{id, name, items: [{id, name, type, file, edit}], index}]
    "active_session_id": None,
    "enabled": False,
    "mirror": False,
    "fit": "cover",          # cover | contain
    "loop_video": True,
    "always_on_top": False,
}


class Store:
    """Simple in-memory state backed by one JSON file, saved after every change."""

    def __init__(self):
        self.path = state_file()
        self.data = dict(DEFAULTS)
        self.load()

    def load(self):
        if self.path.exists():
            try:
                loaded = json.loads(self.path.read_text("utf-8"))
                self.data = {**DEFAULTS, **loaded}
            except Exception:
                self.data = dict(DEFAULTS)

    def save(self):
        tmp = self.path.with_suffix(".tmp")
        tmp.write_text(json.dumps(self.data, indent=2), encoding="utf-8")
        tmp.replace(self.path)

    # ---- sessions -----------------------------------------------------------------
    def active_session(self):
        for s in self.data["sessions"]:
            if s["id"] == self.data["active_session_id"]:
                return s
        return None

    def new_session(self, name: str) -> dict:
        s = {"id": uuid.uuid4().hex, "name": name or f"Session {len(self.data['sessions']) + 1}",
             "items": [], "index": 0}
        self.data["sessions"].append(s)
        self.data["active_session_id"] = s["id"]
        self.save()
        return s

    def rename_session(self, session_id: str, name: str):
        for s in self.data["sessions"]:
            if s["id"] == session_id and name.strip():
                s["name"] = name.strip()
        self.save()

    def delete_session(self, session_id: str):
        s = next((x for x in self.data["sessions"] if x["id"] == session_id), None)
        if not s:
            return
        for item in s["items"]:
            self._delete_file(item)
        self.data["sessions"] = [x for x in self.data["sessions"] if x["id"] != session_id]
        if self.data["active_session_id"] == session_id:
            self.data["active_session_id"] = self.data["sessions"][0]["id"] if self.data["sessions"] else None
        self.save()

    def set_active_session(self, session_id: str):
        self.data["active_session_id"] = session_id
        self.save()

    # ---- media ----------------------------------------------------------------------
    def add_media(self, session_id: str, src_path: str) -> dict | None:
        s = next((x for x in self.data["sessions"] if x["id"] == session_id), None)
        if not s:
            return None
        ext = Path(src_path).suffix.lower()
        kind = "video" if ext in (".mp4", ".mov", ".m4v", ".webm", ".avi", ".mkv") else "image"
        item_id = uuid.uuid4().hex
        dest = media_dir() / f"{item_id}{ext}"
        shutil.copyfile(src_path, dest)
        item = {"id": item_id, "name": Path(src_path).name, "type": kind,
                "file": dest.name, "edit": None, "added": time.time()}
        s["items"].append(item)
        if len(s["items"]) == 1:
            s["index"] = 0
        self.save()
        return item

    def _delete_file(self, item: dict):
        try:
            (media_dir() / item["file"]).unlink(missing_ok=True)
        except Exception:
            pass

    def remove_media(self, session_id: str, item_id: str):
        s = next((x for x in self.data["sessions"] if x["id"] == session_id), None)
        if not s:
            return
        idx = next((i for i, it in enumerate(s["items"]) if it["id"] == item_id), -1)
        if idx < 0:
            return
        self._delete_file(s["items"][idx])
        s["items"].pop(idx)
        if idx < s["index"]:
            s["index"] -= 1
        if s["index"] >= len(s["items"]):
            s["index"] = max(0, len(s["items"]) - 1)
        self.save()

    def reorder(self, session_id: str, item_id: str, before_id: str | None):
        s = next((x for x in self.data["sessions"] if x["id"] == session_id), None)
        if not s:
            return
        current_id = s["items"][s["index"]]["id"] if s["items"] else None
        items = s["items"]
        i = next((i for i, it in enumerate(items) if it["id"] == item_id), -1)
        if i < 0:
            return
        moved = items.pop(i)
        j = next((i for i, it in enumerate(items) if it["id"] == before_id), len(items))
        items.insert(j, moved)
        if current_id:
            s["index"] = next((i for i, it in enumerate(items) if it["id"] == current_id), 0)
        self.save()

    def set_edit(self, session_id: str, item_id: str, edit: dict | None):
        s = next((x for x in self.data["sessions"] if x["id"] == session_id), None)
        if not s:
            return
        for it in s["items"]:
            if it["id"] == item_id:
                it["edit"] = edit
        self.save()

    def step(self, delta: int):
        s = self.active_session()
        if not s or not s["items"]:
            return
        s["index"] = (s["index"] + delta) % len(s["items"])
        self.save()

    def select(self, index: int):
        s = self.active_session()
        if not s or not s["items"]:
            return
        s["index"] = max(0, min(index, len(s["items"]) - 1))
        self.save()

    def current_item(self):
        s = self.active_session()
        if not s or not s["items"]:
            return None
        idx = max(0, min(s["index"], len(s["items"]) - 1))
        return s["items"][idx]

    def item_path(self, item: dict) -> str:
        return str(media_dir() / item["file"])
