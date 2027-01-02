// A second way to the phone, for text only, when they share no network. It is off until the switch here or in the phone app:
//   phone (main link): W "1" or "0" when its switch was changed, "2" on connecting if it is still on
//   Mac: w "ready", "ask" (macOS is asking), "denied", "off" (the Mac's own Bluetooth) or "switch" (turned off in the Mac window)
// Turning it off on the phone leaves the Mac ready. Otherwise, without Wi-Fi, the phone could not turn it on again.
// The Mac announces an id made from the pairing code, which means nothing to anyone else. The phone reads
// a channel number from it and opens that channel, which then carries the same encrypted link as Wi-Fi.
import CoreBluetooth
import CryptoKit

final class Bluetooth: NSObject, CBPeripheralManagerDelegate {
    private var manager: CBPeripheralManager?
    private var service: CBMutableService?
    private var psm: CBL2CAPPSM?
    private let ids: (CBUUID, CBUUID) = {
        let k = SymmetricKey(data: SHA256.hash(data: Data(("copysync-v1:" + code).utf8)))
        let d = Data(HMAC<SHA256>.authenticationCode(for: Data("bluetooth-v1".utf8), using: k))
        return (CBUUID(data: d.prefix(16)), CBUUID(data: d.suffix(16)))
    }()
    var on: Bool { UserDefaults.standard.bool(forKey: "bluetooth") }
    var state: String {
        if !on { return "switch" }
        if CBPeripheralManager.authorization == .denied || CBPeripheralManager.authorization == .restricted { return "denied" }
        return manager?.state == .poweredOn ? "ready" : "off"
    }

    /// What the phone said about its own switch.
    func phone(_ s: String) {
        UserDefaults.standard.set(s != "0", forKey: "phoneBluetooth")
        // turning it off in the Mac window holds until the phone's switch is changed
        if s == "2", UserDefaults.standard.bool(forKey: "bluetoothOffHere") { tell(); show(); return }
        if s == "0" { show() } else { UserDefaults.standard.set(false, forKey: "bluetoothOffHere"); set(true) }
    }
    /// The switch in the window.
    func here(_ v: Bool) {
        UserDefaults.standard.set(!v, forKey: "bluetoothOffHere")
        set(v)
    }
    /// The first time, creating the manager makes macOS ask for permission.
    private func set(_ v: Bool) {
        if on != v { UserDefaults.standard.set(v, forKey: "bluetooth"); log("Bluetooth is \(v ? "on" : "off")") }
        if v { start() }
        tell()
        if !v { stop() }
        show()
    }
    /// The switch, and the next step if there is one.
    func show() {
        model.bluetooth = on
        let s = on && manager?.state != .unknown && CBPeripheralManager.authorization != .notDetermined ? state : ""
        model.bluetoothStep = s == "denied" ? "Allow Uniflow in System Settings → Privacy & Security → Bluetooth"
            : s == "off" ? "Turn on Bluetooth on your Mac"
            : on && !UserDefaults.standard.bool(forKey: "phoneBluetooth") ? "Turn it on in the phone app too" : ""
    }
    func start() {
        if on, manager == nil { manager = CBPeripheralManager(delegate: self, queue: .main) }
    }
    private func stop() {
        manager?.stopAdvertising()
        let l = sync.link
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { [self] in   // after the phone has been told
            guard !on else { update(); return }
            if let l, l.near { l.close() }
            manager?.removeAllServices()
            if let p = psm { manager?.unpublishL2CAPChannel(p) }
            manager = nil; service = nil; psm = nil
        }
    }
    private func tell() {
        guard let l = sync.link else { return }
        let asking = on && CBPeripheralManager.authorization == .notDetermined
        if on, !asking, manager?.state == .unknown { return }   // known in a moment
        sync.reply(l, "w", Data((asking ? "ask" : state).utf8))
    }
    /// Can be found unless paused or already in use. A lost Wi-Fi link can look open for a while, so that does not count.
    func update() {
        guard let m = manager, m.state == .poweredOn, service != nil else { return }
        let show = on && !sync.paused && sync.link?.near != true
        if show, !m.isAdvertising { m.startAdvertising([CBAdvertisementDataServiceUUIDsKey: [ids.0]]) }
        else if !show, m.isAdvertising { m.stopAdvertising() }
    }

    func peripheralManagerDidUpdateState(_ m: CBPeripheralManager) {
        guard m === manager else { return }
        tell(); show()
        service = nil; psm = nil   // gone when Bluetooth was turned off
        if m.state == .poweredOn { m.removeAllServices(); m.publishL2CAPChannel(withEncryption: false) }   // the link has its own encryption
        else { log("Bluetooth is not available (\(state))") }
    }
    func peripheralManager(_ m: CBPeripheralManager, didPublishL2CAPChannel p: CBL2CAPPSM, error: Error?) {
        guard m === manager else { return }
        if let error { log("Bluetooth could not start: \(error.localizedDescription)"); return }
        psm = p
        let s = CBMutableService(type: ids.0, primary: true)
        s.characteristics = [CBMutableCharacteristic(type: ids.1, properties: .read, value: be(p), permissions: .readable)]
        m.add(s)
    }
    func peripheralManager(_ m: CBPeripheralManager, didAdd s: CBService, error: Error?) {
        guard m === manager else { return }
        if let error { log("Bluetooth could not start: \(error.localizedDescription)"); return }
        service = s as? CBMutableService
        update()
    }
    func peripheralManagerDidStartAdvertising(_ m: CBPeripheralManager, error: Error?) {
        log(error.map { "Bluetooth can't be found: \($0.localizedDescription)" } ?? "can be found over Bluetooth")
    }
    func peripheralManager(_ m: CBPeripheralManager, didOpen c: CBL2CAPChannel?, error: Error?) {
        guard m === manager, let c, let i = c.inputStream, let o = c.outputStream, let fd = Tube.open(c, i, o) else { log("a Bluetooth connection did not open"); return }
        guard slots.wait(timeout: .now()) != .timedOut else { Darwin.close(fd); return }
        Thread.detachNewThread { defer { slots.signal() }; serve(Link(fd: fd, near: true), "Bluetooth") }
    }
}

/// Joins a Bluetooth channel to a socket, so the rest of the app can treat it like any connection.
final class Tube: NSObject, StreamDelegate {
    private let owner: AnyObject, fd: Int32   // owner keeps the channel open
    private let input: InputStream, output: OutputStream
    private var loop: CFRunLoop!, waiting = Data()   // used on the stream thread only
    private var over = false { didSet { CFRunLoopStop(loop) } }   // or the loop would sleep until something else happens
    private let room = DispatchSemaphore(value: 4)                 // pieces read ahead of the radio

    /// The other end of the socket, or nil.
    static func open(_ owner: AnyObject, _ i: InputStream, _ o: OutputStream) -> Int32? {
        var p: [Int32] = [0, 0]
        guard socketpair(AF_UNIX, SOCK_STREAM, 0, &p) == 0 else { return nil }
        let t = Tube(owner, i, o, p[0])
        Thread.detachNewThread { t.run() }
        return p[1]
    }
    private init(_ c: AnyObject, _ i: InputStream, _ o: OutputStream, _ f: Int32) { owner = c; input = i; output = o; fd = f }

    private func run() {
        loop = CFRunLoopGetCurrent()
        for s in [input, output] as [Stream] { s.delegate = self; s.schedule(in: .current, forMode: .default); s.open() }
        let done = DispatchSemaphore(value: 0)
        Thread.detachNewThread { [self] in
            var buf = [UInt8](repeating: 0, count: 4096)
            while true {
                let n = recv(fd, &buf, buf.count, 0)
                let d = n > 0 ? Data(buf[0..<n]) : nil
                if d != nil { room.wait() }
                CFRunLoopPerformBlock(loop, CFRunLoopMode.defaultMode.rawValue) { [self] in
                    if let d { waiting.append(d); drain(); room.signal() } else { over = true }
                }
                CFRunLoopWakeUp(loop)
                if d == nil { break }
            }
            done.signal()
        }
        while !over { autoreleasepool { _ = RunLoop.current.run(mode: .default, before: .distantFuture) } }
        for s in [input, output] as [Stream] { s.delegate = nil; s.close(); s.remove(from: .current, forMode: .default) }
        shutdown(fd, SHUT_RDWR)
        for _ in 0..<8 { room.signal() }
        done.wait(); close(fd)
    }
    private func drain() {
        while !over, !waiting.isEmpty, output.hasSpaceAvailable {
            let n = waiting.withUnsafeBytes { output.write($0.bindMemory(to: UInt8.self).baseAddress!, maxLength: waiting.count) }
            if n < 0 { over = true }
            if n <= 0 { return }
            waiting = Data(waiting.dropFirst(n))
        }
    }
    func stream(_ s: Stream, handle e: Stream.Event) {
        switch e {
        case .hasBytesAvailable:
            var buf = [UInt8](repeating: 0, count: 4096)
            while !over, input.hasBytesAvailable {
                let n = input.read(&buf, maxLength: buf.count)
                if n <= 0 { if n < 0 { over = true }; return }
                var off = 0
                while off < n {
                    let w = buf.withUnsafeBytes { Darwin.send(fd, $0.baseAddress! + off, n - off, 0) }
                    if w <= 0 { over = true; return }
                    off += w
                }
            }
        case .hasSpaceAvailable: drain()
        case .endEncountered, .errorOccurred: over = true
        default: break
        }
    }
}
