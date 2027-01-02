// The Mac window: pairing, the two options and what the app does. It opens by itself until a phone is paired.
import SwiftUI

/// One short run of the signal: both ways on connecting, or the way something was just copied.
struct Pulse: Equatable {
    enum Way { case both, toMac, toPhone }
    let way: Way, start = Date()
    var length: Double { way == .both ? 2 : 1 }
}

final class Model: ObservableObject {
    @Published private(set) var pulse: Pulse?
    @Published var visible = false   // some of the window can be seen
    @Published var connected = false
    @Published var near = false      // connected over Bluetooth, for text only
    @Published var paused = false
    @Published var bluetooth = false
    @Published var bluetoothStep = ""   // what is still missing, if anything
    @Published var sendFiles = false
    @Published var pairing = Pairing.State.off
    @Published var phone = UserDefaults.standard.string(forKey: "phoneName") ?? ""
    @Published var paired = UserDefaults.standard.bool(forKey: "paired")

    /// Call on the main thread. Does nothing while the window can't be seen.
    func play(_ way: Pulse.Way) {
        guard visible, connected else { return }
        let p = Pulse(way: way); pulse = p
        DispatchQueue.main.asyncAfter(deadline: .now() + p.length) { [self] in if pulse == p { pulse = nil } }
    }
}

private func shade(_ light: UInt32, _ dark: UInt32) -> Color {
    func c(_ h: UInt32) -> NSColor { NSColor(srgbRed: CGFloat(h >> 16 & 255) / 255, green: CGFloat(h >> 8 & 255) / 255, blue: CGFloat(h & 255) / 255, alpha: 1) }
    return Color(nsColor: NSColor(name: nil) { $0.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua ? c(dark) : c(light) })
}
private enum Ink {   // the same colours as the phone app
    static let page = shade(0xF4F6F3, 0x0E1512), card = shade(0xFFFFFF, 0x18211D), ink = shade(0x14211C, 0xE9F0EC), soft = shade(0x5B6963, 0x9AABA3)
    static let line = shade(0xDDE3DE, 0x2B3732), accent = shade(0x0B7A5B, 0x5FD3AC), onAccent = shade(0xFFFFFF, 0x06281D), tint = shade(0xE1F0E9, 0x1D3A30)
}

/// A phone and a Mac with a wireless signal between them. It moves while waiting for a phone, and for a
/// moment on connecting or copying. Otherwise it is still, because redrawing all the time uses battery.
private struct Flow: View {
    let on: Bool, looking: Bool, visible: Bool, pulse: Pulse?
    @Environment(\.accessibilityReduceMotion) private var still
    var body: some View {
        TimelineView(.animation(minimumInterval: 1 / 30, paused: still || !visible || !(looking || on && pulse != nil))) { time in
            Canvas { g, size in draw(&g, size, time.date) }
        }.frame(height: 82).accessibilityHidden(true)
    }
    private func draw(_ g: inout GraphicsContext, _ size: CGSize, _ now: Date) {
        // phone 36 wide, signal 118 with the things in it, screen 92, and the Mac's base 12 wider on each side
        let left = size.width / 2 - 129, edge = left + 36, lid = edge + 118, low = 74.0
        let thin = StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round)
        var d = Path(roundedRect: CGRect(x: left, y: 2, width: 36, height: low - 2), cornerRadius: 8)
        d.move(to: CGPoint(x: left + 14, y: 8)); d.addLine(to: CGPoint(x: left + 22, y: 8))
        d.addRoundedRect(in: CGRect(x: lid, y: 13, width: 92, height: low - 18), cornerSize: CGSize(width: 6, height: 6))
        d.move(to: CGPoint(x: lid - 12, y: low)); d.addLine(to: CGPoint(x: lid + 104, y: low))
        g.stroke(d, with: .color(Ink.ink), style: thin)
        // the Android head in the phone, 17 wide, and the Apple logo in the screen
        let x = left + 18, y = 43.0, r = 8.5
        var robot = Path()
        robot.addArc(center: CGPoint(x: x, y: y), radius: r, startAngle: .degrees(180), endAngle: .degrees(0), clockwise: false); robot.closeSubpath()
        for side in [-1.0, 1] { robot.addEllipse(in: CGRect(x: x + side * 3.8 - 0.95, y: y - 4.35, width: 1.9, height: 1.9)) }
        g.fill(robot, with: .color(Ink.ink), style: FillStyle(eoFill: true))
        var ears = Path()
        for side in [-1.0, 1] { ears.move(to: CGPoint(x: x + side * 4.2, y: y - 7)); ears.addLine(to: CGPoint(x: x + side * 5.9, y: y - 10)) }
        g.stroke(ears, with: .color(Ink.ink), style: StrokeStyle(lineWidth: 1.1, lineCap: .round))
        g.draw(Text(Image(systemName: "apple.logo")).font(.system(size: 20)).foregroundColor(Ink.ink), at: CGPoint(x: lid + 46, y: 40.5))
        // where the signal is now: 0 to 5 across the six arcs, with a little room at both ends
        var at = 0.0, wave = 0.0   // wave: how much of the movement shows, so a pulse fades in and out
        if on, let p = pulse {
            let t = min(max(now.timeIntervalSince(p.start) / p.length, 0), 1), there = t * 8 - 1.5
            at = p.way == .toMac ? there : p.way == .toPhone ? 5 - there : t < 0.5 ? t * 2 * 8 - 1.5 : 6.5 - (t * 2 - 1) * 8
            wave = min(1, t / 0.15, (1 - t) / 0.15)
        } else if looking {
            at = now.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 1.4) / 1.4 * 4.5 - 1
            wave = 1
        }
        for i in 0..<6 {
            let isMac = i > 2, lit = on || looking && isMac, ring = [14.0, 23, 32][isMac ? 5 - i : i]
            let place = on ? Double(i) : Double(5 - i)   // while waiting, the Mac is the one calling out
            var arc = Path()
            arc.addArc(center: CGPoint(x: isMac ? lid - 1 : edge + 1, y: 40), radius: ring, startAngle: .degrees(isMac ? 142 : -38), endAngle: .degrees(isMac ? 218 : 38), clockwise: false)
            let strength = lit && !still ? 1 - wave * 0.72 * (1 - exp(-(place - at) * (place - at) / 1.1)) : 1
            g.stroke(arc, with: .color((lit ? Ink.accent : Ink.line).opacity(strength)), style: StrokeStyle(lineWidth: 3.2, lineCap: .round))
        }
        // an image, text and a file between the two, drawn as in the phone app. They float only while the signal moves
        let turn = now.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 3.2) / 3.2
        for (i, thing) in Self.things.enumerated() {
            let bob = still ? 0 : sin(2 * .pi * (turn + Double(i) / 3)) * 2 * wave
            let c = CGPoint(x: (edge + lid) / 2 + (i == 1 ? 8 : -8), y: 17.5 + 22.5 * Double(i) + bob), k = 13.0 / 24
            g.fill(Path(ellipseIn: CGRect(x: c.x - 10, y: c.y - 10, width: 20, height: 20)), with: .color(on ? Ink.tint : Ink.card))
            let p = thing.applying(CGAffineTransform(translationX: c.x - 12 * k, y: c.y - 12 * k).scaledBy(x: k, y: k))
            g.stroke(p, with: .color(on ? Ink.accent : Ink.soft), style: StrokeStyle(lineWidth: 1, lineCap: .round, lineJoin: .round))
        }
    }
    /// In a 24 by 24 square.
    private static let things: [Path] = {
        func lines(_ p: inout Path, _ l: [(Double, Double)]) { p.addLines(l.map { CGPoint(x: $0.0, y: $0.1) }) }
        var image = Path(roundedRect: CGRect(x: 4, y: 4, width: 16, height: 16), cornerRadius: 2), text = Path(), file = Path()
        lines(&image, [(4.5, 17), (9, 12.5), (12.5, 16), (15, 13.5), (19.5, 18)])
        image.addEllipse(in: CGRect(x: 14.1, y: 8.6, width: 1.8, height: 1.8))
        lines(&text, [(5, 7), (5, 5), (19, 5), (19, 7)]); lines(&text, [(12, 5), (12, 19)]); lines(&text, [(9.5, 19), (14.5, 19)])
        lines(&file, [(14, 3.5), (6, 3.5), (5, 4.5), (5, 19.5), (6, 20.5), (17.5, 20.5), (18.5, 19.5), (18.5, 8), (14, 3.5)]); lines(&file, [(13.5, 3.8), (13.5, 8.5), (18.2, 8.5)])
        return [image, text, file]
    }()
}

private struct Main: ButtonStyle {
    func makeBody(configuration c: Configuration) -> some View {
        c.label.font(.system(size: 14, weight: .semibold)).foregroundStyle(Ink.onAccent).frame(maxWidth: .infinity, minHeight: 38)
            .background(Ink.accent.opacity(c.isPressed ? 0.8 : 1), in: RoundedRectangle(cornerRadius: 11))
    }
}

private let updated = "03 Jan, 2027"   // change with each release, here and in the phone app's MainActivity
private let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "1.0"

struct MainView: View {
    @ObservedObject var m: Model
    private var phone: String { m.phone.isEmpty ? "your phone" : m.phone }
    private var busy: Bool { m.pairing != .off }
    private var confirming: Bool { if case .confirm = m.pairing { return true }; return false }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("Copy and paste text, images, files between your Android and Mac")
                .font(.system(size: 13)).foregroundStyle(Ink.soft).fixedSize(horizontal: false, vertical: true).padding(.top, 4)
            Flow(on: m.connected && !busy, looking: m.pairing == .waiting, visible: m.visible, pulse: m.pulse).padding(.top, 18)
            Text(head.0).font(.system(size: 24, weight: .semibold)).foregroundStyle(Ink.ink).padding(.top, 14).accessibilityAddTraits(.isHeader)
            Text(head.1).font(.system(size: 14)).foregroundStyle(Ink.soft).fixedSize(horizontal: false, vertical: true).padding(.top, 3)
            step
            if !confirming {
                HStack(spacing: 18) {
                    if !busy { Button("Pair a phone") { pairing.start() } } else if m.pairing == .waiting, m.paired { Button("Cancel") { pairing.stop() } }
                    Button("Show pairing code") { sync.showCode() }
                }.buttonStyle(.plain).font(.system(size: 13, weight: .medium)).foregroundStyle(Ink.accent).padding(.top, 12)
            }
            HStack(spacing: 6) {
                Image(systemName: "info.circle").foregroundStyle(Ink.accent).accessibilityHidden(true)
                Text("Data is never stored on a server. Ensure devices are on the same network or connected via Bluetooth.").foregroundStyle(Ink.soft).fixedSize(horizontal: false, vertical: true)
            }.font(.system(size: 12.5)).padding(.top, 16)
            VStack(alignment: .leading, spacing: 0) {
                row("Send files to phone", "Adds Send to Phone to Finder's right-click menu, and lets you drop files on the menu bar icon.",
                    Binding(get: { m.sendFiles }, set: { outbox.set($0) }))
                Ink.line.frame(height: 1).padding(.horizontal, 16)
                row("Use Bluetooth when Wi-Fi isn't available", "You can copy texts. Use Wi-Fi or a hotspot for images and files as well.",
                    Binding(get: { m.bluetooth }, set: { bluetooth.here($0) }), next: m.bluetoothStep)
                Ink.line.frame(height: 1).padding(.horizontal, 16)
                row("Pause", "Stops copying between the two until you turn it back on.", Binding(get: { m.paused }, set: { _ in sync.toggle() }))
            }.background(Ink.card, in: RoundedRectangle(cornerRadius: 16)).padding(.top, 14)
            VStack(spacing: 4) {
                SwiftUI.Link("Built by Ujjwal ↗", destination: URL(string: "https://ujjwalsaxena.com")!)
                    .font(.system(size: 13, weight: .medium)).foregroundStyle(Ink.accent).tint(Ink.accent)
                HStack(spacing: 4) {   // the same line as in the phone app
                    SwiftUI.Link("v\(version) ↗", destination: URL(string: "https://github.com/ujjwalsaxena03/uniflow-clipboard")!)
                        .fontWeight(.medium).foregroundStyle(Ink.accent).tint(Ink.accent).accessibilityLabel("Version \(version). Opens GitHub")
                    Text("• last updated: \(updated) • private and encrypted").foregroundStyle(Ink.soft)
                }.font(.system(size: 11)).lineLimit(1)
            }.frame(maxWidth: .infinity).padding(.top, 22)
        }.padding(.horizontal, 24).padding(.bottom, 20).frame(width: 400).background(Ink.page)
    }

    private var head: (String, String) {
        switch m.pairing {
        case .waiting: return ("Connect your phone", "On your Android phone, open Uniflow Clipboard and tap Connect to my Mac. Use the same Wi-Fi or hotspot.")
        case .confirm(let n, _): return ("Is this your phone?", "Check that \(n) shows the same number.")
        case .sent(let n): return ("Now confirm on your phone", "Tap Yes, it matches on \(n).")
        case .done(let n): return ("Paired", "\(n) can now copy and paste with this Mac. Finish the last steps on the phone.")
        case .failed(let why): return ("That didn't work", why + " You can try again from the phone.")
        case .off:
            if m.paused { return ("Paused", "Nothing is shared right now.") }
            if m.connected, m.near { return ("Connected over Bluetooth", "You can copy texts. For images and files, connect both devices to the same Wi-Fi or hotspot.") }
            if m.connected { return ("Connected", "Anything you copy is ready to paste on \(phone), and the other way round.") }
            return m.paired ? ("Waiting for \(phone)", "It connects by itself when it's on the same Wi-Fi or hotspot" + (m.bluetooth ? ", or nearby over Bluetooth." : ".")) : ("Connect your phone", "Click Pair a phone to start.")
        }
    }
    @ViewBuilder private var step: some View {
        if case .confirm(_, let d) = m.pairing {
            VStack(spacing: 10) {
                Text(d.prefix(3) + " " + d.suffix(3)).font(.system(size: 40, weight: .semibold).monospacedDigit()).foregroundStyle(Ink.ink)
                    .frame(maxWidth: .infinity).padding(.vertical, 12).background(Ink.tint, in: RoundedRectangle(cornerRadius: 14))
                Button("Connect") { pairing.reply(true) }.buttonStyle(Main())
                Button("It doesn't match") { pairing.reply(false) }.buttonStyle(.plain).font(.system(size: 13, weight: .medium)).foregroundStyle(Ink.accent)
            }.padding(.top, 16)
        }
    }
    private func row(_ t: String, _ s: String, _ b: Binding<Bool>, next: String = "") -> some View {
        HStack(alignment: .center, spacing: 14) {
            VStack(alignment: .leading, spacing: 2) {
                Text(t).font(.system(size: 14, weight: .semibold)).foregroundStyle(Ink.ink).fixedSize(horizontal: false, vertical: true)
                Text(s).font(.system(size: 12.5)).foregroundStyle(Ink.soft).fixedSize(horizontal: false, vertical: true)
                if !next.isEmpty { Text(next).font(.system(size: 12.5, weight: .medium)).foregroundStyle(Ink.accent).fixedSize(horizontal: false, vertical: true).padding(.top, 2) }
            }
            Spacer(minLength: 0)
            Toggle(t, isOn: b).labelsHidden().toggleStyle(.switch).tint(Ink.accent)
        }.padding(.horizontal, 16).padding(.vertical, 13)
    }
}

final class MainWindow: NSObject, NSWindowDelegate {
    private var w: NSWindow?
    func show() {
        if w == nil {
            let h = NSHostingController(rootView: MainView(m: model))
            h.sizingOptions = [.preferredContentSize]
            let n = NSWindow(contentViewController: h)
            n.styleMask = [.titled, .closable, .miniaturizable, .fullSizeContentView]
            n.title = "Uniflow Clipboard"; n.titlebarAppearsTransparent = true; n.backgroundColor = NSColor(Ink.page)
            n.isReleasedWhenClosed = false; n.delegate = self
            w = n; n.center()
        }
        if !model.paired { pairing.start() }
        NSApp.setActivationPolicy(.regular)   // in the Dock while the window is open, so it can be kept there
        NSApp.activate(ignoringOtherApps: true)
        w?.makeKeyAndOrderFront(nil)
        model.visible = true; model.play(.both)
        // macOS reports only changes, so also look once: it may have opened where it can't be seen
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { [self] in seen() }
    }
    func windowDidChangeOcclusionState(_ n: Notification) { seen() }
    private func seen() {
        let v = w?.occlusionState.contains(.visible) ?? false
        if model.visible != v { model.visible = v }
    }
    func windowWillClose(_ n: Notification) {
        w = nil; model.visible = false
        NSApp.setActivationPolicy(.accessory)   // back to the menu bar only
        if model.paired { pairing.stop() }   // a new Mac keeps waiting for its first phone
    }
}

/// The app icon in one colour, for the menu bar: a phone in front of a MacBook, with a signal above.
func menuIcon() -> NSImage {
    let i = NSImage(size: NSSize(width: 22, height: 18), flipped: false) { _ in
        NSColor.black.set()
        func box(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, _ r: CGFloat) { NSBezierPath(roundedRect: NSRect(x: x, y: y, width: w, height: h), xRadius: r, yRadius: r).fill() }
        box(6, 4, 14, 8, 1.3); box(6, 1, 16, 2, 1)        // MacBook
        for r in [2.2, 4.8] as [CGFloat] {                             // signal
            let a = NSBezierPath(); a.lineWidth = 1.4; a.lineCapStyle = .round
            a.appendArc(withCenter: NSPoint(x: 12, y: 12.1), radius: r, startAngle: 48, endAngle: 132); a.stroke()
        }
        let g = NSGraphicsContext.current!; g.compositingOperation = .destinationOut
        box(0, 0, 8, 14, 2.3); g.compositingOperation = .sourceOver
        box(0, 1, 7, 12, 1.7)                                      // phone, in front
        g.compositingOperation = .destinationOut
        let apple = NSImage(systemSymbolName: "apple.logo", accessibilityDescription: nil)!
        apple.draw(in: NSRect(x: 11.4, y: 4.9, width: 5.1, height: 6.2), from: .zero, operation: .destinationOut, fraction: 1)
        let head = NSBezierPath(); head.appendArc(withCenter: NSPoint(x: 3.5, y: 5), radius: 2.3, startAngle: 0, endAngle: 180); head.close(); head.fill()
        let ears = NSBezierPath(); ears.lineWidth = 0.7; ears.lineCapStyle = .round
        for s in [-1, 1] as [CGFloat] { ears.move(to: NSPoint(x: 3.5 + s * 1.1, y: 6.8)); ears.line(to: NSPoint(x: 3.5 + s * 1.7, y: 8)) }
        ears.stroke()
        g.compositingOperation = .sourceOver
        return true
    }
    i.isTemplate = true; i.accessibilityDescription = "Uniflow Clipboard"
    return i
}
