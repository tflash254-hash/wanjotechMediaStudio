"""Watec VCamPro's own camera on Windows: installing it and sending frames to it.

The camera is a small DirectShow filter (UnityCaptureFilter, MIT licence, bundled) registered under the name
"Watec VCamPro". Browsers list it as a normal camera. Nothing goes through OBS.
"""
import ctypes
import os
import shutil
import subprocess
import sys

import numpy as np

CAMERA_NAME = "Watec VCamPro"
CLSID_64 = "{5C2CD55C-92AD-4999-8666-912BD3E70010}"
HEADER_BYTES = 32            # maxSize, width, height, stride, format, resizemode, mirrormode, timeout (8 x 4 bytes)
IS_WINDOWS = os.name == "nt"


def _bundled(name):
    base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
    return os.path.join(base, "filters", name)


def install_dir():
    return os.path.join(os.environ.get("PROGRAMDATA", r"C:\ProgramData"), "WatecVCamPro")


def is_installed():
    if not IS_WINDOWS:
        return False
    try:
        import winreg
        with winreg.OpenKey(winreg.HKEY_CLASSES_ROOT, "CLSID\\" + CLSID_64):
            return True
    except OSError:
        return False


def _run_elevated(bat_text):
    """Run a small batch file as administrator (Windows shows its permission prompt) and wait for it."""
    os.makedirs(install_dir(), exist_ok=True)
    bat = os.path.join(install_dir(), "setup.bat")
    with open(bat, "w", encoding="ascii", errors="ignore") as f:
        f.write(bat_text)
    cmd = ["powershell", "-NoProfile", "-Command",
           "Start-Process -FilePath '%s' -Verb RunAs -Wait -WindowStyle Hidden" % bat]
    subprocess.run(cmd, capture_output=True, creationflags=0x08000000)


def install():
    """Register the camera (asks Windows for administrator permission once). Returns True if it is installed."""
    if not IS_WINDOWS:
        return False
    os.makedirs(install_dir(), exist_ok=True)
    for dll in ("UnityCaptureFilter32.dll", "UnityCaptureFilter64.dll"):
        shutil.copyfile(_bundled(dll), os.path.join(install_dir(), dll))
    d = install_dir()
    sysroot = os.environ.get("SystemRoot", r"C:\Windows")
    _run_elevated(
        "@echo off\r\n"
        'regsvr32 /s "%s\\UnityCaptureFilter64.dll" "/i:UnityCaptureName=%s"\r\n'
        '"%s\\SysWOW64\\regsvr32.exe" /s "%s\\UnityCaptureFilter32.dll" "/i:UnityCaptureName=%s"\r\n'
        % (d, CAMERA_NAME, sysroot, d, CAMERA_NAME))
    return is_installed()


def uninstall():
    if not IS_WINDOWS:
        return
    d = install_dir()
    sysroot = os.environ.get("SystemRoot", r"C:\Windows")
    _run_elevated(
        "@echo off\r\n"
        'regsvr32 /s /u "%s\\UnityCaptureFilter64.dll"\r\n'
        '"%s\\SysWOW64\\regsvr32.exe" /s /u "%s\\UnityCaptureFilter32.dll"\r\n' % (d, sysroot, d))


def pack_rgba(rgb):
    """RGB (h, w, 3) -> contiguous RGBA bytes, which is what the camera filter reads."""
    h, w = rgb.shape[:2]
    rgba = np.empty((h, w, 4), dtype=np.uint8)
    rgba[:, :, :3] = rgb
    rgba[:, :, 3] = 255
    return rgba


def make_header(max_size, w, h, timeout_ms=1000):
    """Header of the shared frame: width, height, stride (in pixels), format 0 = 8-bit RGBA,
    resize mode 1 = smooth resize, mirror mode 0 = off, how long the last frame stays if we stop sending."""
    vals = (max_size, w, h, w, 0, 1, 0, timeout_ms)
    return np.array(vals, dtype="<i4").tobytes()


class Sender:
    """Writes frames into the memory the camera filter reads. The filter opens that memory when a browser or
    app starts using the camera, so connect() keeps trying until that happens."""

    def __init__(self):
        self._k = None
        self._mutex = self._sent = self._map = self._view = None

    def connect(self):
        if self._view:
            return True
        if not IS_WINDOWS:
            return False
        k = self._k = ctypes.WinDLL("kernel32", use_last_error=True)
        k.OpenMutexA.restype = ctypes.c_void_p
        k.OpenEventA.restype = ctypes.c_void_p
        k.OpenFileMappingA.restype = ctypes.c_void_p
        k.MapViewOfFile.restype = ctypes.c_void_p
        k.MapViewOfFile.argtypes = [ctypes.c_void_p, ctypes.c_uint32, ctypes.c_uint32, ctypes.c_uint32, ctypes.c_size_t]
        k.WaitForSingleObject.argtypes = [ctypes.c_void_p, ctypes.c_uint32]
        k.ReleaseMutex.argtypes = [ctypes.c_void_p]
        k.SetEvent.argtypes = [ctypes.c_void_p]
        k.CloseHandle.argtypes = [ctypes.c_void_p]
        k.UnmapViewOfFile.argtypes = [ctypes.c_void_p]
        mutex = k.OpenMutexA(0x00100000, False, b"UnityCapture_Mutx")          # SYNCHRONIZE
        if not mutex:
            return False
        sent = k.OpenEventA(0x0002, False, b"UnityCapture_Sent")                # EVENT_MODIFY_STATE
        mapping = k.OpenFileMappingA(0x0002, False, b"UnityCapture_Data")       # FILE_MAP_WRITE
        view = k.MapViewOfFile(mapping, 0x0002, 0, 0, 0) if mapping else None
        if not (sent and mapping and view):
            for h in (mutex, sent, mapping):
                if h:
                    k.CloseHandle(h)
            return False
        self._mutex, self._sent, self._map, self._view = mutex, sent, mapping, view
        return True

    def send(self, rgb):
        """Send one RGB frame. Returns False while no app has the camera open yet."""
        if not self.connect():
            return False
        k = self._k
        rgba = pack_rgba(rgb)
        h, w = rgba.shape[:2]
        data = rgba.tobytes()
        max_size = ctypes.c_uint32.from_address(self._view).value
        if max_size and len(data) > max_size:
            return False
        k.WaitForSingleObject(self._mutex, 0xFFFFFFFF)
        try:
            # keep the first value (the filter's own maxSize); write the other seven
            hdr = make_header(max_size, w, h)
            ctypes.memmove(self._view + 4, hdr[4:], HEADER_BYTES - 4)
            ctypes.memmove(self._view + HEADER_BYTES, data, len(data))
        finally:
            k.ReleaseMutex(self._mutex)
        k.SetEvent(self._sent)
        return True

    def close(self):
        k = self._k
        if k and self._view:
            k.UnmapViewOfFile(self._view)
            for h in (self._map, self._sent, self._mutex):
                if h:
                    k.CloseHandle(h)
        self._mutex = self._sent = self._map = self._view = None
