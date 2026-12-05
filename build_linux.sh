#!/usr/bin/env bash
# Run this on Linux to build a native Linux binary (not a Windows .exe).
set -e
cd "$(dirname "$0")"

python3 -m venv venv
source venv/bin/activate
pip install --upgrade pip
pip install -r requirements.txt

pyinstaller --noconfirm --windowed --onefile \
  --name "WanjoTechVirtualCamera" \
  --paths "app" \
  "app/main.py"

echo
echo "Done. Binary is at: dist/WanjoTechVirtualCamera"
echo "Linux also needs v4l2loopback loaded once: sudo modprobe v4l2loopback"
