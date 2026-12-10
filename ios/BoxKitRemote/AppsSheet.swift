import SwiftUI

/**
 Full-screen list of the TV's apps: Recents (pin, close, close all) on top, every app below. The TV launcher answers
 through its RemoteProvider, so pins and closes are the same ones the TV's own Recents menu shows.
 Rows are `pkg<TAB>label<TAB>pinned<TAB>base64 png`, then END. Port of AppsSheet.kt.
 */
struct AppsSheet: View {
    let link: TvLink
    let launch: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var recents: [TvApp]? = []
    @State private var all: [TvApp]? = []
    @State private var loadingRecents = true
    @State private var loadingAll = true

    struct TvApp: Identifiable { let pkg, label: String; let pinned: Bool; let icon: UIImage?; var id: String { pkg } }

    private static var icons = [String: UIImage]()   // icons don't change; keep them for the next open
    private static let pkgOK = try! NSRegularExpression(pattern: "^[A-Za-z0-9._]+$")

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                HStack {
                    Text("Apps").font(.system(size: 24, weight: .bold)).foregroundColor(.fg)
                    Spacer()
                    circleBtn("xmark", size: 44) { dismiss() }.accessibilityLabel("Close")
                }
                HStack {
                    section("Recent")
                    Spacer()
                    Button("Close all") { haptic(); act((recents ?? []).map(\.pkg), "CLOSE") }
                        .font(.system(size: 14)).foregroundColor(.violetLight).padding(.vertical, 8)
                }.padding(.top, 18)
                if loadingRecents && recents?.isEmpty != false { note("Loading…") }
                else if let recents {
                    if recents.isEmpty { note("No recent apps") }
                    ForEach(recents) { app in recentRow(app).padding(.top, 8) }
                } else { note("Can't reach the TV launcher. Is the box connected?") }

                section("All apps").padding(.top, 26).padding(.bottom, 8)
                if loadingAll { note("Loading…") }
                else if let all {
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible()), count: 4), spacing: 0) {
                        ForEach(all) { app in
                            Button { haptic(); launch(app.pkg); dismiss() } label: {
                                VStack(spacing: 6) {
                                    icon(app, 54)
                                    Text(app.label).font(.system(size: 12)).foregroundColor(.fg).lineLimit(2).multilineTextAlignment(.center)
                                }.padding(.vertical, 10)
                            }
                        }
                    }
                } else { note("Can't reach the TV launcher. Is the box connected?") }
            }.padding(.horizontal, 20).padding(.top, 26).padding(.bottom, 30)
        }
        .background(LinearGradient(colors: [Color(0x0E0D18), Color(0x08080D)], startPoint: .top, endPoint: .bottom).ignoresSafeArea())
        .onAppear {
            loadRecents()
            link.request("APPS") { all = parse($0); loadingAll = false }
        }
    }

    private func loadRecents() {
        link.request("RECENTS") { recents = parse($0); loadingRecents = false }
    }

    /// PIN / UNPIN / CLOSE on the TV, then show the new Recents. CLOSE also force-stops, for an app still on screen.
    private func act(_ pkgs: [String], _ method: String) {
        let safe = pkgs.filter { Self.pkgOK.firstMatch(in: $0, range: NSRange($0.startIndex..., in: $0)) != nil }
        guard !safe.isEmpty else { return }
        for p in safe { link.send("\(method) \(p)") }
        loadRecents()   // same queue as the commands above, so it sees the change
    }

    private func parse(_ out: [String]?) -> [TvApp]? {
        out?.compactMap { line in
            let p = line.components(separatedBy: "\t")
            guard p.count >= 4 else { return nil }
            if Self.icons[p[0]] == nil, let d = Data(base64Encoded: p[3], options: .ignoreUnknownCharacters), let img = UIImage(data: d) {
                Self.icons[p[0]] = img
            }
            return TvApp(pkg: p[0], label: p[1], pinned: p[2] == "1", icon: Self.icons[p[0]])
        }
    }

    private func recentRow(_ app: TvApp) -> some View {
        HStack(spacing: 0) {
            Button { haptic(); launch(app.pkg); dismiss() } label: {
                HStack(spacing: 14) {
                    icon(app, 40)
                    Text(app.label).font(.system(size: 16)).foregroundColor(.fg).lineLimit(1)
                    Spacer(minLength: 0)
                }.contentShape(Rectangle())
            }
            circleBtn("pin", size: 40, bg: app.pinned ? .violet : Color(0x24242E), tint: app.pinned ? .fg : .muted) {
                act([app.pkg], app.pinned ? "UNPIN" : "PIN")
            }.accessibilityLabel(app.pinned ? "Unpin" : "Pin")
            circleBtn("xmark", size: 40) { act([app.pkg], "CLOSE") }.padding(.leading, 6).accessibilityLabel("Close app")
        }
        .padding(.leading, 12).padding(.trailing, 8).padding(.vertical, 8)
        .background(Card(radius: 18))
    }

    private func icon(_ app: TvApp, _ size: CGFloat) -> some View {
        Group {
            if let i = app.icon { Image(uiImage: i).resizable().scaledToFit() }
            else { Image(systemName: "square.grid.2x2").resizable().scaledToFit().foregroundColor(.muted).padding(size * 0.15) }
        }.frame(width: size, height: size)
    }

    private func section(_ t: String) -> some View {
        Text(t.uppercased()).font(.system(size: 12)).kerning(1.2).foregroundColor(.muted)
    }

    private func note(_ t: String) -> some View {
        Text(t).font(.system(size: 14)).foregroundColor(.muted).padding(.vertical, 10)
    }

    private func circleBtn(_ symbol: String, size: CGFloat, bg: Color = Color(0x24242E), tint: Color = .fg,
                           go: @escaping () -> Void) -> some View {
        Button { haptic(); go() } label: {
            Image(systemName: symbol).font(.system(size: size * 0.4)).foregroundColor(tint)
                .frame(width: size, height: size).background(Circle().fill(bg))
        }
    }
}
