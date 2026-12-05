# Wanjotech Media Studio (Android)

The phone version of the Wanjotech Virtual Camera extension.

## How it works
1. **Load media**: pick photos and videos (they stay on your phone).
2. **Adjust them directly on the file**: drag to move, pinch to resize, plus Rotate / Flip / Shape. There is no editor
   and no Save button; every change applies to the file straight away.
3. Tap **Start camera in browser**. The app opens its own browser. Open any website there and, when it asks for the
   camera, it receives your loaded media as the camera ("Wanjotech Virtual Camera"). **Prev / Next** on the floating bar
   switches files while the page is using the camera. The pill's stop button turns the virtual camera off.

## Good to know
- Android does not let a normal app replace the camera of *other* apps (Chrome, etc.). The virtual camera therefore works
  in this app's own browser. Pages opened there cannot tell the difference between this and a camera.
- The app never opens the real camera and has no camera permission. The microphone is only used if a site asks for it
  and you allow it.
- Videos loop silently. Strict sites (a content-security policy that blocks other sources) may refuse to load the media.

## Build APK
Open this folder in Android Studio (Hedgehog or newer), sync Gradle, then **Build > Build APK(s)**.
Or push it to GitHub: the included workflow (`.github/workflows/build-apk.yml`) builds the APK for you.
