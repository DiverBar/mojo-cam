# Mojo Cam (formerly CamRemote)

Turn an old Android phone (Android 7.0+) into a home camera, and watch it, listen, talk and record from your other
phones running the same app. Invite guests who can only watch, and remove anyone at once. Everything stays at home:
no accounts, no passwords (phones connect by scanning a code once), no outside servers.

**How to use it: see the [user manual](docs/USER-MANUAL.md).**

Fully open source (GPL-3.0-or-later). All dependencies are Apache-2.0 / BSD; no Google Play Services, no Firebase, no
proprietary SDKs.

Built with help from an AI coding assistant. Changes were reviewed and tested on real phones before release.

## For developers
- Build: `./gradlew assembleDebug`. Laptop tests: `./gradlew test` (one class: `./gradlew testDebugUnitTest --tests '*Name*'`).
- Camera and viewers talk over HTTPS with the camera's own certificate, pinned by each viewer; every phone has its own
  key (the camera stores only its SHA-256).
- Away access (watching from outside home) goes through a WireGuard server on a "home computer" (an old laptop or a
  Raspberry Pi), set up once by a helper with the kit in `homebox/`; see [homebox/GUIDE.md](homebox/GUIDE.md).
  "Forget this camera" / "Forget away access" now also remove the phone from the home computer when the phone can
  reach it; if it can't, ask your helper to remove it there.

## License
GPL-3.0-or-later: see [LICENSE](LICENSE).
