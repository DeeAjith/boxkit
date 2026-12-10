import CoreMotion
import SwiftUI
import UIKit

/**
 Air mouse: point the phone, the TV cursor follows. Motion counts only while a thumb holds the pad (the clutch),
 so the cursor never drifts and you re-centre by lifting. Constants and maths ported from MainActivity.kt.
 */
final class AirMouse {
    static let dead = 0.015      // rad/s: below this is hand tremor
    static let smooth = 0.35     // low-pass weight per 200 Hz sample
    static let accel = 0.9       // how much faster turns speed up the cursor
    static let pxPerRad = 700.0  // cursor pixels per radian at 1x, before acceleration

    var pointing = false {       // set on main; read on the motion queue (a Bool, a stale read costs one sample)
        didSet { if !pointing { lastT = 0 } }
    }
    var gain = 1.0

    private let motion = CMMotionManager()
    private let queue = OperationQueue()
    private var lastT = 0.0
    private var sx = 0.0, sy = 0.0   // smoothed angular speeds, rad/s

    /// false when the device has no gyroscope (the Simulator).
    func start(_ link: TvLink) -> Bool {
        guard motion.isDeviceMotionAvailable else { return false }
        lastT = 0; sx = 0; sy = 0
        queue.maxConcurrentOperationCount = 1
        motion.deviceMotionUpdateInterval = 1.0 / 200   // 200 Hz, or the hardware's best
        motion.startDeviceMotionUpdates(to: queue) { [weak self] m, _ in
            guard let self, let m else { return }
            let t = m.timestamp
            if self.lastT == 0 || !self.pointing { self.lastT = t; self.sx = 0; self.sy = 0; return }
            let dt = min(t - self.lastT, 0.05)
            self.lastT = t
            // Left/right = turning around the room's vertical axis (gyro projected on "up"), however the phone is
            // held. Up/down = tipping the phone's top (gyro x). CoreMotion's gravity points down, so up = -gravity.
            let w = m.rotationRate, g = m.gravity
            let n = max((g.x * g.x + g.y * g.y + g.z * g.z).squareRoot(), 1e-6)
            let yaw = -(w.x * g.x + w.y * g.y + w.z * g.z) / n
            let pitch = w.x
            self.sx += (yaw - self.sx) * Self.smooth; self.sy += (pitch - self.sy) * Self.smooth
            link.addMotion(-Self.curve(self.sx) * dt * Self.pxPerRad * self.gain,
                           -Self.curve(self.sy) * dt * Self.pxPerRad * self.gain)
        }
        return true
    }

    func stop() { motion.stopDeviceMotionUpdates(); pointing = false }

    /// Dead zone, then an acceleration curve: slow turns are precise, quick flicks cross the screen.
    static func curve(_ w: Double) -> Double {
        let a = abs(w)
        if a < dead { return 0 }
        let v = a - dead
        return (v * (1 + accel * v)).withSign(of: w)
    }
}

private extension Double {
    func withSign(of s: Double) -> Double { s < 0 ? -self : self }
}

/**
 The touch surface of the air pad (UIKit, for real multi-touch): one finger held = pointing, a quick tap = click,
 two fingers dragged up or down = wheel steps.
 */
struct AirPadTouch: UIViewRepresentable {
    var onPointing: (Bool) -> Void
    var onClick: () -> Void
    var onScroll: (Int) -> Void

    func makeUIView(context: Context) -> PadView { PadView() }
    func updateUIView(_ v: PadView, context: Context) { v.pad = self }

    final class PadView: UIView {
        var pad: AirPadTouch?
        private var downAt = Date(), downPt = CGPoint.zero, scrollY: CGFloat = 0
        private var twoFinger = false

        override init(frame: CGRect) { super.init(frame: frame); isMultipleTouchEnabled = true; backgroundColor = .clear }
        required init?(coder: NSCoder) { fatalError() }

        override func touchesBegan(_ touches: Set<UITouch>, with e: UIEvent?) {
            let all = e?.allTouches?.filter { $0.view === self } ?? touches
            if all.count >= 2 {
                twoFinger = true; pad?.onPointing(false)
                scrollY = all.map { $0.location(in: self).y }.reduce(0, +) / CGFloat(all.count)
            } else if let t = touches.first {
                downAt = Date(); downPt = t.location(in: self); twoFinger = false
                pad?.onPointing(true)
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
            }
        }

        override func touchesMoved(_ touches: Set<UITouch>, with e: UIEvent?) {
            guard twoFinger, let all = e?.allTouches?.filter({ $0.view === self }), all.count >= 2 else { return }
            let y = all.map { $0.location(in: self).y }.reduce(0, +) / CGFloat(all.count)
            if abs(y - scrollY) >= 28 { pad?.onScroll(y > scrollY ? 1 : -1); scrollY = y }
        }

        override func touchesEnded(_ touches: Set<UITouch>, with e: UIEvent?) { end(touches, cancelled: false) }
        override func touchesCancelled(_ touches: Set<UITouch>, with e: UIEvent?) { end(touches, cancelled: true) }

        private func end(_ touches: Set<UITouch>, cancelled: Bool) {
            guard let t = touches.first else { return }
            let tap = !twoFinger && !cancelled && Date().timeIntervalSince(downAt) < 0.22
                && hypot(t.location(in: self).x - downPt.x, t.location(in: self).y - downPt.y) < 12
            pad?.onPointing(false)
            if tap { pad?.onClick() }
        }
    }
}
