import SwiftUI
import UniformTypeIdentifiers

/// An Android TV box remote on the iPhone (BoxKit), plus an air mouse that points with the gyroscope.
/// iPhone twin of remote/…/MainActivity.kt; talks to the receiver in the TV launcher (RemoteServer.java).
@main
struct RemoteApp: App {
    var body: some Scene { WindowGroup { RemoteView().preferredColorScheme(.dark) } }
}

// MARK: - palette (same values as the Android app)

extension Color {
    init(_ hex: UInt32, _ alpha: Double = 1) {
        self.init(.sRGB, red: Double(hex >> 16 & 0xFF) / 255, green: Double(hex >> 8 & 0xFF) / 255,
                  blue: Double(hex & 0xFF) / 255, opacity: alpha)
    }
    static let fg = Color(0xECECF2), muted = Color(0x8C8C99)
    static let violet = Color(0x7C4DFF), violetLight = Color(0xA78BFF)
    static let good = Color(0x34D399), warn = Color(0xFBBF24), bad = Color(0xFF4D5E)
    static let edge = Color.white.opacity(0.12)
}

func haptic() { UIImpactFeedbackGenerator(style: .light).impactOccurred() }

// MARK: - state

final class Remote: ObservableObject {
    let link = TvLink()
    let air = AirMouse()
    private let finder = TvFinder()
    private let prefs = UserDefaults.standard

    @Published var status = ""
    @Published var dot = Color.muted
    @Published var tvName: String
    @Published var airOn = false
    @Published var pointing = false
    @Published var askCode = false
    @Published var gain: Double { didSet { air.gain = gain; prefs.set(gain, forKey: "gain") } }

    init() {
        tvName = prefs.string(forKey: "name") ?? "Your TV"
        gain = prefs.object(forKey: "gain") as? Double ?? 1
        air.gain = gain
        link.onState = { [weak self] in self?.show($0) }
        link.needCode = { [weak self] in self?.askCode = true }
    }

    var host: String { prefs.string(forKey: "host") ?? "" }

    /// The address typed or last used; if there is none, or it stops answering (the router gave the box a new IP),
    /// look the TV up on the Wi-Fi.
    func connectAuto(_ host: String) {
        prefs.set(host, forKey: "host")
        if host.isEmpty { findTv() } else { link.connect(host: host) { [weak self] in self?.findTv() } }
    }

    private func findTv() {
        show("Looking for your TV…")
        finder.find { [weak self] ip in
            guard let self else { return }
            if let ip { self.prefs.set(ip, forKey: "host"); self.link.connect(host: ip) }
            else { self.show("No TV found. Same Wi-Fi? Local Network allowed?") }
        }
    }

    func show(_ msg: String) {
        if msg.hasPrefix("Connected to ") {
            tvName = String(msg.dropFirst(13)); prefs.set(tvName, forKey: "name")
            status = "Connected"; dot = .good
        } else {
            status = msg
            dot = msg.hasPrefix("Connecting") || msg.hasPrefix("Looking") || msg.hasPrefix("Sending") ? .warn : .bad
        }
    }

    private var away = true
    func foreground() {
        guard away else { return }   // only after launch or a real trip to the background, not a pulled-down Control Center
        away = false
        connectAuto(host); if airOn { _ = air.start(link) }
    }
    func background() { away = true; air.stop(); finder.stop(); link.close() }   // removes the virtual remote from the box

    func setAir(_ on: Bool) {
        airOn = on
        if on {
            if air.start(link) { link.send("CENTER") } else { show("This device has no gyroscope") }
        } else { air.stop(); pointing = false }
    }

    func setPointing(_ p: Bool) { pointing = p; air.pointing = p }

    func launch(_ pkg: String) { link.send("LAUNCH \(pkg)") }

    func send(_ urls: [URL]) {
        guard !urls.isEmpty else { return }
        var ok = 0, left = urls.count
        show("Sending to TV… 0/\(urls.count)")
        for u in urls {
            link.push(u) { [weak self] good in
                guard let self else { return }
                if good { ok += 1 }; left -= 1
                if left > 0 { self.show("Sending to TV… \(urls.count - left)/\(urls.count)") }
                else if ok == urls.count { self.show("Connected to \(self.tvName)") }
                else { self.show("Sent \(ok) of \(urls.count). Check the connection.") }
            }
        }
    }
}

// MARK: - the remote

struct RemoteView: View {
    @StateObject private var r = Remote()
    @Environment(\.scenePhase) private var phase
    @State private var code = ""
    @State private var address = ""
    @State private var text = ""
    @State private var askAddress = false
    @State private var askText = false
    @State private var showSettings = false
    @State private var showApps = false
    @State private var showMirror = false
    @State private var pickFiles = false

    var body: some View {
        ScrollView(showsIndicators: false) {
            VStack(spacing: 0) {
                header.padding(.bottom, 26)
                HStack {
                    KeyButton(code: TvLink.Key.power, link: r.link) {
                        RoundFace(size: 66, top: Color(0x3A1720), bottom: Color(0x24101A), edge: .bad.opacity(0.2)) {
                            Image(systemName: "power").font(.system(size: 26, weight: .semibold)).foregroundColor(.bad)
                        }
                    }
                    Spacer()
                    Button { haptic(); r.setAir(!r.airOn) } label: {
                        RoundFace(size: 66, top: r.airOn ? Color(0x6A3BF0) : Color(0x22222D),
                                  bottom: r.airOn ? Color(0x4A25C0) : Color(0x15151C), edge: r.airOn ? .violetLight : .edge) {
                            Image(systemName: "computermouse").font(.system(size: 24)).foregroundColor(.fg)
                        }
                    }.accessibilityLabel(r.airOn ? "Air mouse on" : "Air mouse off")
                }
                Group {
                    if r.airOn { airPad } else { Dpad(link: r.link) }
                }.frame(width: 268, height: 268).padding(.top, -22)
                HStack {
                    KeyButton(code: TvLink.Key.back, link: r.link) { round("arrow.uturn.backward", 58) }
                    Spacer()
                    KeyButton(code: TvLink.Key.home, link: r.link) { round("house", 58) }
                }.padding(.horizontal, 10).padding(.top, -8)
                volumeRow.padding(.top, 22)
                apps.padding(.top, 24)
                connectionBar.padding(.top, 30)
            }
            .padding(.horizontal, 22).padding(.top, 14).padding(.bottom, 26)
        }
        .background(LinearGradient(colors: [Color(0x0E0D18), Color(0x08080D)], startPoint: .top, endPoint: .bottom).ignoresSafeArea())
        .onAppear { r.foreground() }
        .onChange(of: phase) { p in
            if p == .active { r.foreground() } else if p == .background { r.background() }
        }
        .alert("Pair with your TV", isPresented: $r.askCode) {
            TextField("4-digit code on the TV", text: $code).keyboardType(.numberPad)
            Button("Pair") { r.link.pair(code.trimmingCharacters(in: .whitespaces)); code = "" }
            Button("Cancel", role: .cancel) { code = "" }
        } message: { Text("Enter the code shown on the TV.") }
        .alert("TV address", isPresented: $askAddress) {
            TextField("e.g. 192.168.1.50", text: $address).keyboardType(.numbersAndPunctuation).autocorrectionDisabled()
            Button("Connect") { r.connectAuto(address.trimmingCharacters(in: .whitespaces)) }
            Button("Cancel", role: .cancel) {}
        }
        .alert("Type on TV", isPresented: $askText) {
            TextField("Text to type on the TV", text: $text)
            Button("Send") { if !text.isEmpty { r.link.send("TEXT " + Data(text.utf8).base64EncodedString()) }; text = "" }
            Button("Delete") { r.link.send("DEL") }
            Button("Cancel", role: .cancel) { text = "" }
        }
        .alert("Mirroring", isPresented: $showMirror) {
            Button("OK", role: .cancel) {}
        } message: {
            Text("The box receives Miracast, which only Android phones send. iPhone mirroring uses AirPlay, which this box doesn't support. To show photos or videos, use Send files.")
        }
        .sheet(isPresented: $showSettings) { settings }
        .fullScreenCover(isPresented: $showApps) { AppsSheet(link: r.link, launch: r.launch) }
        .fileImporter(isPresented: $pickFiles, allowedContentTypes: [.item], allowsMultipleSelection: true) { res in
            if case .success(let urls) = res { r.send(urls) }
        }
    }

    // Header: TV glyph, title + connection state, apps, settings
    private var header: some View {
        HStack(spacing: 0) {
            Image(systemName: "tv").font(.system(size: 30)).foregroundColor(.fg).frame(width: 40, height: 40).padding(.trailing, 14)
            VStack(alignment: .leading, spacing: 3) {
                Text("TV Remote").font(.system(size: 22, weight: .bold)).foregroundColor(.fg)
                HStack(spacing: 7) {
                    Circle().fill(r.dot).frame(width: 7, height: 7)
                    Text(r.status).font(.system(size: 13)).foregroundColor(.muted).lineLimit(1)
                }
            }
            Spacer(minLength: 8)
            Button { haptic(); showApps = true } label: { round("square.grid.2x2", 48, icon: 20) }
                .accessibilityLabel("TV apps").padding(.trailing, 10)
            Button { haptic(); showSettings = true } label: { round("gearshape", 48, icon: 20) }.accessibilityLabel("Settings")
        }
    }

    // Vol- [keyboard] Vol+ (the keyboard sits where the remote has Assistant: the box has no mic)
    private var volumeRow: some View {
        GeometryReader { g in
            let side = (g.size.width - 24) * 1.6 / 4.2
            HStack(spacing: 12) {
                KeyButton(code: TvLink.Key.volDown, link: r.link) { pill("speaker.wave.1").frame(width: side) }
                    .accessibilityLabel("Volume down")
                Button { haptic(); askText = true } label: {
                    pill("keyboard", top: Color(0x2A1F55), bottom: Color(0x1A1433), edge: .violetLight)
                }.accessibilityLabel("Type text")
                KeyButton(code: TvLink.Key.volUp, link: r.link) { pill("speaker.wave.3").frame(width: side) }
                    .accessibilityLabel("Volume up")
            }
        }.frame(height: 52)
    }

    // App buttons as on the remote. YouTube opens SmartTube (ad-free); the remote's "TV App" opens JioHotstar.
    private var apps: some View {
        let cols = [GridItem(.flexible(), spacing: 12), GridItem(.flexible(), spacing: 12)]
        return LazyVGrid(columns: cols, spacing: 12) {
            card(face: Card()) {
                Image(systemName: "play.rectangle.fill").font(.system(size: 24)).foregroundStyle(.white, Color(0xFF0000))
                Text("YouTube").font(.system(size: 18, weight: .bold)).foregroundColor(.fg)
            } action: { r.launch("org.smarttube.stable") }
            card(face: Card()) {
                Text("N").font(.system(size: 28, weight: .heavy)).foregroundColor(Color(0xE50914))
                Text("NETFLIX").font(.system(size: 18, weight: .bold)).foregroundColor(.fg)
            } action: { r.launch("com.netflix.mediaclient") }
            card(face: Card(top: Color(0x173058), bottom: Color(0x141A33), edge: Color(0x4F7BFF, 0.4))) {
                Text("Disney+").font(.system(size: 21, weight: .bold, design: .serif).italic()).foregroundColor(.fg)
            } action: { r.launch("com.disney.disneyplus") }
            card(face: Card(top: Color(0x3A2470), bottom: Color(0x1E1638), edge: Color(0xA78BFF, 0.53))) {
                Image(systemName: "sparkle").font(.system(size: 20)).foregroundColor(.white)
                Text("JioHotstar").font(.system(size: 18, weight: .bold)).foregroundColor(.fg)
            } action: { r.launch("in.startv.hotstar") }
            card(face: Card()) {
                Image(systemName: "airplayvideo").font(.system(size: 20)).foregroundColor(.fg)
                Text("Mirror phone").font(.system(size: 16, weight: .bold)).foregroundColor(.fg)
            } action: { showMirror = true }
            card(face: Card()) {
                Image(systemName: "square.and.arrow.up").font(.system(size: 20)).foregroundColor(.fg)
                Text("Send files").font(.system(size: 16, weight: .bold)).foregroundColor(.fg)
            } action: { pickFiles = true }
        }
    }

    // Connection bar; hold it to type the TV's address (fallback for a network that blocks discovery)
    private var connectionBar: some View {
        HStack(spacing: 12) {
            Image(systemName: "wifi").font(.system(size: 18, weight: .semibold)).foregroundColor(.good)
            Text(r.tvName).font(.system(size: 16)).foregroundColor(.fg).lineLimit(1)
                .frame(maxWidth: .infinity, alignment: .leading)
            Rectangle().fill(Color.white.opacity(0.13)).frame(width: 1, height: 26)
            Button { haptic(); r.connectAuto(r.host) } label: {
                HStack(spacing: 4) {
                    Text("Reconnect").font(.system(size: 15, weight: .medium))
                    Image(systemName: "chevron.right").font(.system(size: 13, weight: .bold))
                }
                .foregroundColor(.white).padding(.leading, 20).padding(.trailing, 14).frame(height: 46)
                .background(Capsule().fill(LinearGradient(colors: [Color(0x6A3BF0), Color(0x8A5CFF)], startPoint: .leading, endPoint: .trailing)))
            }
        }
        .padding(.leading, 20).padding(7)
        .background(Card(top: Color(0x191922), bottom: Color(0x121218), radius: 30))
        .contentShape(Rectangle())
        .onLongPressGesture { haptic(); address = r.host; askAddress = true }
        .accessibilityHint("Touch and hold to type the TV's address")
    }

    private var airPad: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 40)
                .fill(RadialGradient(colors: [Color(0x201C36), Color(0x101018)], center: UnitPoint(x: 0.5, y: 0.4), startRadius: 0, endRadius: 190))
                .overlay(RoundedRectangle(cornerRadius: 40)
                    .strokeBorder(AngularGradient(colors: [.violetLight, .violet.opacity(0.33), .violetLight], center: .center), lineWidth: 1.5)
                    .opacity(r.pointing ? 1 : 0.43))
            VStack(spacing: 6) {
                Image(systemName: "computermouse").font(.system(size: 40)).foregroundColor(.violetLight).padding(.bottom, 12)
                Text(r.pointing ? "Pointing…" : "Hold and point the phone")
                Text("Tap to click · two fingers to scroll")
            }.font(.system(size: 13)).foregroundColor(Color(0x9A98B0))
            AirPadTouch(onPointing: { r.setPointing($0) },
                        onClick: { r.link.key(TvLink.Key.btnLeft, true); r.link.key(TvLink.Key.btnLeft, false) },
                        onScroll: { r.link.send("WHEEL \($0)") })
        }.padding(14)
    }

    private var settings: some View {
        VStack(alignment: .leading, spacing: 18) {
            Text("Air mouse speed").font(.headline).foregroundColor(.fg)
            HStack {
                Text("0.3×").foregroundColor(.muted)
                Slider(value: $r.gain, in: 0.3...3, step: 0.1).tint(.violet)
                Text("3×").foregroundColor(.muted)
            }
            Text(String(format: "%.1f×", r.gain)).foregroundColor(.muted).frame(maxWidth: .infinity)
            Button("Done") { showSettings = false }.frame(maxWidth: .infinity).tint(.violetLight)
        }
        .padding(24)
        .frame(maxHeight: .infinity)
        .background(Color(0x14141B).ignoresSafeArea())
        .presentationDetents([.height(220)])
    }

    // MARK: pieces

    private func round(_ symbol: String, _ size: CGFloat, icon: CGFloat = 22) -> some View {
        RoundFace(size: size) { Image(systemName: symbol).font(.system(size: icon, weight: .medium)).foregroundColor(.fg) }
    }

    private func pill(_ symbol: String, top: Color = Color(0x1F1F29), bottom: Color = Color(0x15151C), edge: Color = .edge) -> some View {
        Card(top: top, bottom: bottom, edge: edge, radius: 26)
            .overlay(Image(systemName: symbol).font(.system(size: 22)).foregroundColor(.fg))
            .frame(height: 52)
    }

    private func card<Content: View>(face: Card, @ViewBuilder _ content: () -> Content, action: @escaping () -> Void) -> some View {
        Button { haptic(); action() } label: {
            face.overlay(HStack(spacing: 10) { content() }).frame(height: 64)
        }.buttonStyle(PressStyle())
    }
}

// MARK: - building blocks

/// A soft top-lit surface with a hairline edge, the look of every key.
struct Card: View {
    var top = Color(0x1C1C26), bottom = Color(0x14141B), edge = Color.edge, radius: CGFloat = 22
    var body: some View {
        RoundedRectangle(cornerRadius: radius)
            .fill(LinearGradient(colors: [top, bottom], startPoint: .top, endPoint: .bottom))
            .overlay(RoundedRectangle(cornerRadius: radius).strokeBorder(edge, lineWidth: 1))
    }
}

struct RoundFace<Content: View>: View {
    var size: CGFloat
    var top = Color(0x22222D), bottom = Color(0x15151C), edge = Color.edge
    @ViewBuilder var content: Content
    var body: some View {
        Circle().fill(LinearGradient(colors: [top, bottom], startPoint: .top, endPoint: .bottom))
            .overlay(Circle().strokeBorder(edge, lineWidth: 1))
            .shadow(color: .black.opacity(0.5), radius: 6, y: 3)
            .overlay(content)
            .frame(width: size, height: size)
    }
}

struct PressStyle: ButtonStyle {
    func makeBody(configuration c: Configuration) -> some View { c.label.opacity(c.isPressed ? 0.7 : 1) }
}

/// Key down on touch, key up on release, so holding works (long-press OK, held volume).
struct KeyButton<Content: View>: View {
    let code: Int
    let link: TvLink
    @ViewBuilder var content: Content
    @State private var down = false
    var body: some View {
        content.opacity(down ? 0.7 : 1)
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0)
                .onChanged { _ in if !down { down = true; haptic(); link.key(code, true) } }
                .onEnded { _ in down = false; link.key(code, false) })
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { link.key(code, true); link.key(code, false) }
    }
}

/// The round D-pad: a dark disc with a glowing violet rim, triangles on the ring, OK in the middle.
struct Dpad: View {
    let link: TvLink
    @State private var held = 0
    private let rim = AngularGradient(colors: [.violetLight, .violet.opacity(0.33), Color(0x6A3BF0), .violet.opacity(0.33), .violetLight],
                                      center: .center)

    var body: some View {
        GeometryReader { g in
            let w = g.size.width, outer = w / 2 - 14, inner = outer * 0.40, mid = (outer + inner) / 2
            ZStack {
                Circle().stroke(rim, lineWidth: 3).blur(radius: 8).frame(width: outer * 2, height: outer * 2)
                Circle().fill(RadialGradient(colors: [Color(0x201C36), Color(0x101018)], center: UnitPoint(x: 0.5, y: 0.35),
                                             startRadius: 0, endRadius: outer * 1.2))
                    .frame(width: outer * 2, height: outer * 2)
                if held != 0 && held != TvLink.Key.select {   // light up the pressed quarter
                    Quarter(start: .degrees(quarterStart)).fill(Color.violetLight.opacity(0.13)).frame(width: outer * 2, height: outer * 2)
                }
                Circle().strokeBorder(rim, lineWidth: 1.5).frame(width: outer * 2, height: outer * 2)
                Circle().stroke(rim, lineWidth: 3).blur(radius: 8).frame(width: inner * 2, height: inner * 2)
                Circle().fill(LinearGradient(colors: [Color(0x2A2440), Color(0x16141F)], startPoint: .top, endPoint: .bottom))
                    .overlay(Circle().fill(Color.violetLight.opacity(held == TvLink.Key.select ? 0.13 : 0)))
                    .overlay(Circle().strokeBorder(rim, lineWidth: 1.5))
                    .frame(width: inner * 2, height: inner * 2)
                ForEach([0.0, 90, 180, 270], id: \.self) { deg in
                    Triangle().fill(Color(0xD8D8E0)).frame(width: 18, height: 15)
                        .offset(y: -mid).rotationEffect(.degrees(deg))
                }
                Text("OK").font(.system(size: 20, weight: .bold)).foregroundColor(.fg)
            }
            .frame(width: w, height: w)
            .contentShape(Circle())
            .gesture(DragGesture(minimumDistance: 0)
                .onChanged { v in
                    guard held == 0 else { return }
                    let dx = v.startLocation.x - w / 2, dy = v.startLocation.y - w / 2
                    if hypot(dx, dy) < inner { held = TvLink.Key.select }
                    else {
                        let deg = (atan2(dy, dx) * 180 / .pi + 360 + 45).truncatingRemainder(dividingBy: 360)
                        held = [TvLink.Key.right, TvLink.Key.down, TvLink.Key.left, TvLink.Key.up][Int(deg) / 90]
                    }
                    haptic(); link.key(held, true)
                }
                .onEnded { _ in if held != 0 { link.key(held, false) }; held = 0 })
        }
        .accessibilityElement()
        .accessibilityLabel("Direction pad")
        .accessibilityAction(named: "Up") { tap(TvLink.Key.up) }
        .accessibilityAction(named: "Down") { tap(TvLink.Key.down) }
        .accessibilityAction(named: "Left") { tap(TvLink.Key.left) }
        .accessibilityAction(named: "Right") { tap(TvLink.Key.right) }
        .accessibilityAction(named: "OK") { tap(TvLink.Key.select) }
    }

    private func tap(_ k: Int) { link.key(k, true); link.key(k, false) }

    private var quarterStart: Double {
        switch held { case TvLink.Key.right: return -45; case TvLink.Key.down: return 45; case TvLink.Key.left: return 135; default: return 225 }
    }
}

struct Quarter: Shape {
    var start: Angle
    func path(in r: CGRect) -> Path {
        var p = Path()
        let c = CGPoint(x: r.midX, y: r.midY)
        p.move(to: c)
        p.addArc(center: c, radius: r.width / 2, startAngle: start, endAngle: start + .degrees(90), clockwise: false)
        p.closeSubpath()
        return p
    }
}

struct Triangle: Shape {
    func path(in r: CGRect) -> Path {
        var p = Path()
        p.move(to: CGPoint(x: r.midX, y: r.minY))
        p.addLine(to: CGPoint(x: r.maxX, y: r.maxY))
        p.addLine(to: CGPoint(x: r.minX, y: r.maxY))
        p.closeSubpath()
        return p
    }
}
