# BoxKit

**Make a cheap Android TV box feel like a good one.** A phone remote with an air mouse, a clean and fast
Home screen, a photo-clock screensaver and a safe debloat script, all in one repo, MIT licensed.

Started on an **X9 Turbo** (Allwinner, Android 12). Everything is meant to work on any Android TV box;
`boxes/` is where per-box notes and tweaks live, and adding yours is the easiest way to contribute.

| Part | Folder | What it is |
|---|---|---|
| Phone remote (Android) | [`remote/`](remote) | D-pad, volume, power, keyboard, **air mouse** (gyro pointer), app shortcuts, apps list with recents (pin / close), send files to the TV, mirror shortcut. Finds the TV by itself and pairs with a 4-digit code. |
| Phone remote (iOS) | [`ios/`](ios) | The same remote for iPhone (build with Xcode). **New:** builds, not yet tested against a real box. |
| TV Home + bridge | [`launcher/`](launcher) | A fast, clean Android TV Home (fork of [CleanYourTV](https://github.com/Gathin23/cleanyourtv)'s launcher) with Recents, a live CPU/RAM **Stats** popup with *Optimise*, and the **bridge** the phone talks to. |
| Photo Clock | [`addons/photo-clock/`](addons/photo-clock) | Screensaver: your photos full screen or as a card, clock with seconds and date, slow zoom, crossfade / slide / zoom, shuffle, blur, all set on the TV. |
| Themes | [`themes/`](themes) | Looks for the Home screen (`ambient-glass-x9`, `minimal-x9`) and the reference of every theme key. |
| Box tweaks | [`boxes/`](boxes) | Per-box debloat lists and speed-ups, always reversible. |

## How the remote reaches the box

```
phone app ──Wi-Fi, TCP 7777──▶ bridge (inside the Home app) ──adb on 127.0.0.1:5555──▶ uinput virtual keyboard/mouse
            mDNS "_x9remote._tcp" finds it; first connect shows a 4-digit code on the TV
```

The phone never uses ADB. The bridge does, *locally on the box*, because on most boxes that is the only way a
normal app can inject real key presses and a mouse pointer. So the box needs **network ADB on port 5555**
(once: `adb tcpip 5555`; many boxes keep it on; `persist.adb.tcp.port=5555` makes it stick). On first start the
box asks to allow the bridge's ADB key; tick *Always allow*.

## Install

You need a computer with `adb` (Android platform tools), JDK 17, the Android SDK, and Python 3 for the helper
scripts. Find the box's IP in its network settings.

```bash
python3 -m venv tools/venv && tools/venv/bin/pip install -r tools/requirements.txt
export TV_HOST=192.168.1.50                      # your box

launcher/build-and-install.sh                    # TV Home + bridge (sets itself as Home)
addons/photo-clock/build-and-install.sh          # Photo Clock screensaver
tools/theme.sh themes/ambient-glass-x9           # optional look
cd remote && ./gradlew installRelease            # phone remote, phone plugged in with USB debugging
```

Or grab the APKs from [Releases](../../releases) and install them with `adb install`.

Then open **BoxKit Remote** on the phone (same Wi-Fi as the box); it finds the TV and asks for the code shown on screen.

### Photo Clock

Put photos in `Pictures/Screensaver` on the box (or send them from the phone remote and pick the
Download folder). Open the **Photo Clock** app on the TV, or press **OK** while it shows, for the settings:
style, clock position and size, seconds, date, photo fit, blur, darkness, transition, slow zoom, order, time
per photo and folder. Some boxes refuse system screensavers; the Home app then opens Photo Clock itself after
10 idle minutes on Home.

Tip: shrink camera photos first so they load fast and take little space:
`magick mogrify -path out -auto-orient -resize "1080x1080^>" -strip -quality 90 *.jpg`

### Box tweaks (X9 Turbo)

```bash
TV_HOST=192.168.1.50 boxes/x9-turbo/optimize.sh             # turn off factory, vendor and leftover apps
TV_HOST=192.168.1.50 EXTRAS=1 boxes/x9-turbo/optimize.sh    # also YouTube/Miracast/voice search, location, compile apps
TV_HOST=192.168.1.50 boxes/x9-turbo/optimize.sh --restore   # undo everything
```

Nothing is ever uninstalled; apps are only disabled.

## Contributing

Issues and pull requests are welcome, especially **"works on my box"** reports and new `boxes/<model>/` folders.
See [CONTRIBUTING.md](CONTRIBUTING.md).

## License

MIT, see [LICENSE](LICENSE). The launcher, Photo Clock, tools and themes build on
[CleanYourTV](https://github.com/Gathin23/cleanyourtv) by Gathin (MIT); fonts and icons keep their own licenses
in `launcher/`.
