import Foundation
import Network
import Security

/**
 One connection to the BoxKit receiver in the TV's launcher (RemoteServer.java): one command per line over TCP 7777.
 The first time, the TV shows a 4-digit code; after that the phone logs in with the token it got for it.
 Port of remote/…/TvLink.kt: every write goes through one serial queue, in order, off the main thread.
 */
final class TvLink {
    static let port: UInt16 = 7777
    enum Key {
        static let up = 103, down = 108, left = 105, right = 106, select = 353, back = 158, home = 172
        static let volDown = 114, volUp = 115, power = 116, btnLeft = 272
    }

    var onState: (String) -> Void = { _ in }   // called on the main queue
    var needCode: () -> Void = {}             // called on the main queue

    private let io = DispatchQueue(label: "boxkit.link")
    private var fd: Int32 = -1
    private var buf = [UInt8]()   // bytes read past the last line

    // Air mouse: the gyro adds motion at its own rate; a fixed 8 ms tick sends what built up as one MOVE,
    // so the TV gets a steady stream instead of a burst per sensor sample. Fractions carry over.
    private let motionLock = NSLock()
    private var pendX = 0.0, pendY = 0.0
    private lazy var ticker: DispatchSourceTimer = {
        let t = DispatchSource.makeTimerSource(queue: io)
        t.schedule(deadline: .now(), repeating: .milliseconds(8), leeway: .milliseconds(1))
        t.setEventHandler { [weak self] in
            guard let self, self.fd >= 0, let (x, y) = self.takeMotion() else { return }
            try? self.write("MOVE \(x) \(y)")
        }
        return t
    }()

    init() { ticker.resume() }

    // MARK: connection

    /// `onFail`, if given, runs (on main) instead of the error message, so the caller can look for the TV.
    func connect(host: String, onFail: (() -> Void)? = nil) {
        io.async { [self] in
            drop()
            state("Connecting…")
            do {
                try open(host)
                try write("HELLO " + (Keychain.token ?? "none"))
                guard let r = readLine() else { throw LinkError.closed }
                if r.hasPrefix("OK ") { state("Connected to " + r.dropFirst(3)) }
                else {
                    try write("PAIRREQ"); _ = readLine()
                    state("Enter the code shown on your TV")
                    DispatchQueue.main.async { self.needCode() }
                }
            } catch {
                drop()
                if let onFail { DispatchQueue.main.async(execute: onFail) } else { state("Can't reach the TV") }
            }
        }
    }

    func pair(_ code: String) {
        io.async { [self] in
            do {
                try write("PAIR \(code)")
                guard let r = readLine() else { throw LinkError.closed }
                if r.hasPrefix("TOKEN ") {
                    let p = r.split(separator: " ", maxSplits: 2).map(String.init)
                    Keychain.token = p[1]
                    state("Connected to " + (p.count > 2 ? p[2] : "TV"))
                } else {
                    state("Wrong code, try again")
                    DispatchQueue.main.async { self.needCode() }
                }
            } catch { lost() }
        }
    }

    func close() { io.async { self.drop() } }

    // MARK: commands

    /// Fire-and-forget command.
    func send(_ line: String) { io.async { [self] in do { try write(line) } catch { lost() } } }

    func key(_ code: Int, _ down: Bool) { send("KEY \(code) \(down ? 1 : 0)") }

    /// A command answered by lines up to END (the app lists); nil when the TV can't be reached. `done` runs on main.
    func request(_ line: String, done: @escaping ([String]?) -> Void) {
        io.async { [self] in
            var rows: [String]? = []
            do {
                try write(line)
                while true {
                    guard let r = readLine() else { throw LinkError.closed }
                    if r == "END" { break }
                    rows?.append(r)
                }
            } catch { lost(); rows = nil }
            DispatchQueue.main.async { done(rows) }
        }
    }

    func addMotion(_ dx: Double, _ dy: Double) {
        motionLock.lock(); pendX += dx; pendY += dy; motionLock.unlock()
    }

    private func takeMotion() -> (Int, Int)? {
        motionLock.lock(); defer { motionLock.unlock() }
        let x = Int(pendX), y = Int(pendY)   // truncates toward zero, like Kotlin's toInt()
        pendX -= Double(x); pendY -= Double(y)
        return x == 0 && y == 0 ? nil : (x, y)
    }

    /**
     Copies a file into the TV's Download folder: `FILE <size> <base64 name>`, the bytes, then OK|ERR.
     Runs in line with key presses, so the remote waits while a big file goes over.
     ponytail: one queue, as on Android; give uploads their own connection if long copies get annoying.
     */
    func push(_ url: URL, done: @escaping (Bool) -> Void) {
        io.async { [self] in
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            var ok = false
            do {
                guard fd >= 0, let size = try url.resourceValues(forKeys: [.fileSizeKey]).fileSize,
                      let src = InputStream(url: url) else { throw LinkError.closed }
                try write("FILE \(size) " + Data(url.lastPathComponent.utf8).base64EncodedString())
                src.open(); defer { src.close() }
                var left = size
                var chunk = [UInt8](repeating: 0, count: 64 * 1024)
                while left > 0 {
                    let n = src.read(&chunk, maxLength: min(chunk.count, left))
                    if n <= 0 { break }
                    try writeAll(chunk, count: n); left -= n
                }
                while left > 0 {   // file shrank: keep the stream in step
                    let pad = min(left, chunk.count); chunk = [UInt8](repeating: 0, count: chunk.count)
                    try writeAll(chunk, count: pad); left -= pad
                }
                ok = readLine() == "OK"
            } catch { lost() }
            DispatchQueue.main.async { done(ok) }
        }
    }

    // MARK: socket (blocking BSD socket on the io queue; mirrors the Kotlin client line for line)

    private enum LinkError: Error { case closed }

    private func open(_ host: String) throws {
        var hints = addrinfo(ai_flags: 0, ai_family: AF_UNSPEC, ai_socktype: SOCK_STREAM, ai_protocol: IPPROTO_TCP,
                             ai_addrlen: 0, ai_canonname: nil, ai_addr: nil, ai_next: nil)
        var res: UnsafeMutablePointer<addrinfo>?
        guard getaddrinfo(host, String(Self.port), &hints, &res) == 0, let ai = res else { throw LinkError.closed }
        defer { freeaddrinfo(res) }
        let s = socket(ai.pointee.ai_family, SOCK_STREAM, IPPROTO_TCP)
        guard s >= 0 else { throw LinkError.closed }
        var one: Int32 = 1
        setsockopt(s, IPPROTO_TCP, TCP_NODELAY, &one, socklen_t(MemoryLayout<Int32>.size))
        setsockopt(s, SOL_SOCKET, SO_NOSIGPIPE, &one, socklen_t(MemoryLayout<Int32>.size))
        var wait = timeval(tv_sec: 30, tv_usec: 0)   // a TV that stops answering frees the queue instead of hanging it
        setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &wait, socklen_t(MemoryLayout<timeval>.size))
        // Connect with a 4 s timeout: non-blocking connect + poll, then back to blocking.
        let flags = fcntl(s, F_GETFL)
        _ = fcntl(s, F_SETFL, flags | O_NONBLOCK)
        var rc = Darwin.connect(s, ai.pointee.ai_addr, ai.pointee.ai_addrlen)
        if rc != 0 && errno == EINPROGRESS {
            var p = pollfd(fd: s, events: Int16(POLLOUT), revents: 0)
            var err: Int32 = 0, len = socklen_t(MemoryLayout<Int32>.size)
            rc = poll(&p, 1, 4000) == 1 && getsockopt(s, SOL_SOCKET, SO_ERROR, &err, &len) == 0 && err == 0 ? 0 : -1
        }
        _ = fcntl(s, F_SETFL, flags)
        guard rc == 0 else { Darwin.close(s); throw LinkError.closed }
        fd = s; buf = []
    }

    private func drop() {
        if fd >= 0 { Darwin.close(fd) }
        fd = -1; buf = []
    }

    private func lost() { drop(); state("Disconnected. Tap Reconnect.") }

    private func state(_ s: String) { DispatchQueue.main.async { self.onState(s) } }

    private func write(_ line: String) throws {
        let b = Array((line + "\n").utf8)
        try writeAll(b, count: b.count)
    }

    private func writeAll(_ b: [UInt8], count: Int) throws {
        guard fd >= 0 else { throw LinkError.closed }
        var off = 0
        while off < count {
            let n = b.withUnsafeBytes { Darwin.write(fd, $0.baseAddress! + off, count - off) }
            if n <= 0 { throw LinkError.closed }
            off += n
        }
    }

    private func readLine() -> String? {
        guard fd >= 0 else { return nil }
        var chunk = [UInt8](repeating: 0, count: 64 * 1024)
        while true {
            if let nl = buf.firstIndex(of: 10) {
                let line = String(decoding: buf[..<nl], as: UTF8.self)
                buf.removeSubrange(...nl)
                return line.trimmingCharacters(in: .whitespacesAndNewlines)
            }
            let n = Darwin.read(fd, &chunk, chunk.count)
            if n <= 0 {
                if buf.isEmpty { return nil }
                defer { buf = [] }
                return String(decoding: buf, as: UTF8.self)
            }
            buf += chunk[..<n]
        }
    }
}

/**
 Finds the TV on the Wi-Fi without its IP: the receiver announces itself over Bonjour as `_x9remote._tcp`.
 ponytail: takes the first one it hears, as on Android; add a chooser if a second TV runs the receiver.
 */
final class TvFinder {
    private var browser: NWBrowser?
    private var resolving: NWConnection?
    private var done: ((String?) -> Void)?

    /// Calls `found` once on main: the TV's IPv4 address, or nil after `timeout` with nothing heard.
    func find(timeout: TimeInterval = 8, found: @escaping (String?) -> Void) {
        stop()
        done = found
        let b = NWBrowser(for: .bonjour(type: "_x9remote._tcp", domain: nil), using: .tcp)
        b.browseResultsChangedHandler = { [weak self] results, _ in
            guard let self, self.resolving == nil, let r = results.first else { return }
            self.resolve(r.endpoint)
        }
        b.stateUpdateHandler = { [weak self] s in if case .failed = s { self?.finish(nil) } }
        browser = b
        b.start(queue: .main)
        DispatchQueue.main.asyncAfter(deadline: .now() + timeout) { [weak self, weak b] in
            if b != nil, self?.browser === b { self?.finish(nil) }
        }
    }

    /// Bonjour gives a service name, not an address: open a throwaway IPv4 connection and read where it went.
    private func resolve(_ endpoint: NWEndpoint) {
        let p = NWParameters.tcp
        (p.defaultProtocolStack.internetProtocol as? NWProtocolIP.Options)?.version = .v4
        let c = NWConnection(to: endpoint, using: p)
        resolving = c
        c.stateUpdateHandler = { [weak self] s in
            guard case .ready = s else { return }
            if case .hostPort(let host, _)? = c.currentPath?.remoteEndpoint {
                self?.finish("\(host)".components(separatedBy: "%")[0])
            }
        }
        c.start(queue: .main)
    }

    private func finish(_ ip: String?) {
        guard let cb = done else { return }
        done = nil
        stop()
        cb(ip)
    }

    func stop() {
        browser?.cancel(); browser = nil
        resolving?.cancel(); resolving = nil
    }
}

/// The pairing token lives in the Keychain (it is a login); host, name and speed are plain UserDefaults.
enum Keychain {
    private static let query: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                               kSecAttrService as String: "boxkit.remote", kSecAttrAccount as String: "token"]
    static var token: String? {
        get {
            var q = query; q[kSecReturnData as String] = true
            var out: AnyObject?
            guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return nil }
            return String(data: d, encoding: .utf8)
        }
        set {
            SecItemDelete(query as CFDictionary)
            guard let v = newValue else { return }
            var q = query
            q[kSecValueData as String] = Data(v.utf8)
            q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
            SecItemAdd(q as CFDictionary, nil)
        }
    }
}
