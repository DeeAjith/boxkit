# X9 Turbo

Allwinner athena-p7 (H-series), Android 12 (SDK 31), 4 GB RAM, 32-bit userspace. Sold under several names.

- Network ADB stays on at port 5555 across reboots and asks no authorization; the bridge works out of the box.
- `/dev/uinput` is reachable from the shell user: the bridge's air mouse and keys work.
- **Refuses to bind any DreamService** (system screensavers, the stock one included): the Home app opens Photo
  Clock itself after 10 idle minutes on Home instead.
- Built-in Miracast receiver: `com.softwinner.miracastReceiver/.Miracast` (the remote's *Mirror phone* button).
- The vendor updater `com.ald.update` crashes now and then; `debloat.txt` turns it off.
- `optimize.sh` saved about 200-250 MB of RAM in steady use here (25 apps turned off).
