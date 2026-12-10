# BoxKit Remote for iPhone

The iPhone twin of the Android phone remote in [`../remote`](../remote). It controls the box through the BoxKit
launcher's receiver (`launcher/…/RemoteServer.java`) over the Wi-Fi: no adb, nothing to install on the phone
besides this app. SwiftUI, iOS 16+, no third-party code.

- Finds the TV over Bonjour (`_x9remote._tcp`, TCP 7777). The first time, the TV shows a 4-digit code; type it
  on the phone once. The pairing token is kept in the Keychain.
- Power, D-pad with OK, Back, Home, volume (hold to repeat), and a keyboard that types text on the TV.
- App shortcuts (YouTube opens SmartTube, plus Netflix, Disney+ and JioHotstar) and an Apps sheet that lists every
  TV app, with Recents you can pin, close or close all.
- Air mouse: tap the mouse button, hold a thumb on the pad and point the phone. A tap clicks; drag two fingers to
  scroll. Speed is under Settings.
- Send files: pick files and they land in the TV's Download folder.
- Can't find the TV? Touch and hold the bottom bar to type its IP address.

Not supported on iPhone: mirroring. The box receives Miracast, and iPhones only send AirPlay. The phone's volume
buttons don't control the TV either, because iOS doesn't give them to apps.

## Build

You need a Mac with Xcode 15 or later. The Xcode project is generated from `project.yml`:

```bash
brew install xcodegen
cd ios && xcodegen
open BoxKitRemote.xcodeproj
```

Pick an iPhone simulator and press Run. The Simulator has no gyroscope, so the air mouse only works on a real
phone. The Mac must be on the same network as the TV for the Simulator to find it.

## Run it on your own iPhone (free Apple ID)

1. In Xcode, open Settings > Accounts and add your Apple ID.
2. Select the **BoxKitRemote** target, open **Signing & Capabilities**, and pick your *Personal Team*.
3. Change the **Bundle Identifier** to something unique, such as `com.yourname.boxkitremote`. Free accounts can't
   use `org.boxkit.remote`.
4. Plug in the iPhone, select it as the run destination, and press Run. On the phone, turn on Developer Mode
   (Settings > Privacy & Security), then trust your certificate in Settings > General > VPN & Device Management.
5. Allow **Local Network** when the app asks. Without it, the app can't find or reach the TV.

Apps signed with a free account stop opening after 7 days. Run it from Xcode again to renew it. Don't commit your
team ID or bundle ID changes.

## Protocol

Lines of UTF-8 over TCP 7777, documented at the top of `RemoteServer.java`: `HELLO <token>`, then `PAIRREQ` and
`PAIR <code>` when unpaired, then `KEY <code> <0|1>`, `MOVE dx dy`, `WHEEL n`, `CENTER`, `LAUNCH pkg`,
`TEXT base64`, `DEL`, `APPS`/`RECENTS`, `PIN`/`UNPIN`/`CLOSE pkg`, `FILE size base64name` plus the bytes.
