# Contributing to BoxKit

Thanks for helping. The goal is one kit that works on as many cheap Android TV boxes as possible.

## Easiest: report your box

Open an issue titled `Box: <brand/model>` with:

- `adb shell getprop ro.product.model`, `ro.build.version.release`, `ro.board.platform`
- what works (remote keys, air mouse, apps list, send files, Photo Clock, auto screensaver) and what doesn't
- `adb logcat -d | grep -iE "tvhome|photodream|AndroidRuntime"` around the failure

## Add a box

Copy `boxes/x9-turbo/` to `boxes/<model>/` and edit:

- `debloat.txt`: apps safe to *disable* on that box (factory test, vendor updaters, leftovers), one package a line, with `#` comments saying what each group is.
- `extras.txt`: things some people use (voice search, casting...) so they are opt-in.
- a `README.md` with the box's quirks (e.g. the X9 refuses to bind system screensavers).

Rules: never uninstall, only `pm disable-user --user 0`; every change must have a restore path.

## Code

| Folder | Language | Build |
|---|---|---|
| `remote/` | Kotlin | `cd remote && ./gradlew assembleRelease` |
| `ios/` | Swift | see `ios/README.md` |
| `launcher/` | Java | `cd launcher && ./gradlew assembleRelease` |
| `addons/photo-clock/` | Java | `cd addons/photo-clock && ./gradlew assembleRelease` |

- Keep it light: these boxes have slow CPUs and little RAM. No new dependencies without a good reason.
- The phone and the bridge speak the line protocol documented at the top of
  `launcher/app/src/main/java/com/gathin/tvhome/RemoteServer.java`. Changing it means updating both phone apps.
- Test on a real box when you can and say which one in the pull request.
- CI builds all Android apps on every pull request; it has to pass.
