# WanjoTech Virtual Camera (Desktop)

A desktop app: create sessions, add photos/videos, crop/rotate them (Free, 1:1, 3:4, 4:3),
step through them with Next/Prev, and stream the current one to a real virtual camera that
shows up in Zoom, Teams, browsers, or anywhere a camera can be picked — no browser needed,
so no browser-tab overhead.

## What it does NOT do
It does not disguise itself as a different camera brand/model, does not read or spoof network
identity, and has no licence-lock or anti-tamper code. It is a plain, honestly-named
"WanjoTech Virtual Camera".

## One real dependency: a virtual-camera driver
Sending video to other apps requires a camera driver registered with the operating system.
Writing and signing our own would take months and could not be verified on this machine, so
this app uses **pyvirtualcam**, the same approach most virtual-camera tools use, which talks to:
- **Windows / macOS:** the free **OBS Virtual Camera** driver. Install OBS Studio once from
  obsproject.com (it only needs to be installed, not running) — this registers the driver.
- **Linux:** `v4l2loopback` (`sudo modprobe v4l2loopback`).

Without that driver present, the app still runs and previews your media, but the "Camera ON"
toggle will show an error in the status bar instead of appearing in other apps.

## Building the installable program
PyInstaller builds for the operating system it runs on — it can't produce a Windows `.exe`
from Linux. So the Windows build step has to run on an actual Windows machine, once:

1. Copy this whole folder to a Windows PC that has [Python 3.11+](https://python.org) installed
   (tick "Add to PATH" during Python install).
2. Install OBS Studio once (obsproject.com) so the camera driver is registered.
3. Double-click **`build_windows.bat`**. It creates a private Python environment, installs the
   few required libraries, and produces **`dist\WanjoTechVirtualCamera.exe`**.
4. Give that one `.exe` to your workers/students — it needs no Python installed on their machines,
   only the OBS Virtual Camera driver (step 2) on each computer that will use it.

(`build_linux.sh` does the same thing for a native Linux binary — this is what was built and
tested here, confirming the whole pipeline works end to end.)

## Using the app
1. **+ New** to create a session, then **+ Add photos / videos**.
2. Double-click an item in the Media list to make it the current one, or use **Prev / Next**.
3. **Crop / Rotate** opens an editor: drag the box or its corners, or use the **Free / 1:1 / 3:4 / 4:3**
   buttons, type exact width/height, or rotate 90° at a time. **Save** keeps it, **Reset** clears it.
4. Turn **Camera ON**. In Zoom/Teams/your browser, pick "WanjoTech Virtual Camera" as the camera
   (most apps default to it automatically since it is the only one listed by that name).
5. **Mirror**, **Loop videos**, and **Fit** (fill the frame vs. show the whole image) are in the
   options row. **📌 Pin on top** keeps the window above everything else while you work.

## Notes
- All sessions and files are stored on your own computer only — nothing is uploaded anywhere.
- Switching items is instant; there is no separate "apply" step.
- Supported formats are whatever OpenCV/ffmpeg on the machine can decode: JPG, PNG, BMP, WEBP,
  GIF (first frame), MP4, MOV, WEBM, AVI, MKV.
