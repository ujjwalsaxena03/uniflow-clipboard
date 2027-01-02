// Encrypted link shared with the Android app (Channel.java).
// Mac sends a 16-byte nonce, phone sends its own. Each direction gets a fresh key:
//   HMAC-SHA256(SHA256("copysync-v1:" + code), direction + macNonce + phoneNonce)
// Frames: length(4, BE) + AES-256-GCM(type(1) + payload), nonce = frame counter.
// Fresh keys and counters mean recorded traffic cannot be replayed or reordered.
import CryptoKit
import Foundation

let maxText = 400_000, chunk = 256 * 1024, maxImage = 50_000_000

func be<T: FixedWidthInteger>(_ n: T) -> Data { withUnsafeBytes(of: n.bigEndian) { Data($0) } }
func num(_ d: Data) -> UInt64 { d.reduce(0) { $0 << 8 | UInt64($1) } }

func makeCode() -> String {   // about 128 random bits, no look-alike characters
    let abc = Array("abcdefghjkmnpqrstuvwxyz23456789")
    var rng = SystemRandomNumberGenerator()
    return String((0..<26).map { _ in abc.randomElement(using: &rng)! })
}

final class Link {
    private let fd: Int32
    private var tx: SymmetricKey!, rx: SymmetricKey!
    /// What the phone said about itself: "" (first version), "2" (can do images), "3" (can also receive files) or "bulk" (one transfer).
    private(set) var peer = ""
    private var txN: UInt64 = 0, rxN: UInt64 = 0
    private let lock = NSLock()

    let near: Bool   // over Bluetooth, which is slow and only for text
    init(fd: Int32, near: Bool = false) { self.fd = fd; self.near = near }
    deinit { Darwin.close(fd) }   // only once nobody can still be using the number
    func close() { shutdown(fd, SHUT_RDWR) }

    private func timeout(_ opt: Int32, _ s: Int) {
        var t = timeval(tv_sec: s, tv_usec: 0)
        setsockopt(fd, SOL_SOCKET, opt, &t, socklen_t(MemoryLayout<timeval>.size))
    }
    private func read(_ n: Int, _ end: Date) -> Data? {
        var out = Data(); var buf = [UInt8](repeating: 0, count: 65536)
        while out.count < n {
            if Date() > end { return nil }
            let r = recv(fd, &buf, min(buf.count, n - out.count), 0)
            if r <= 0 { return nil }
            out.append(contentsOf: buf[0..<r])
        }
        return out
    }
    private func write(_ d: Data) -> Bool {
        d.withUnsafeBytes { p in
            var off = 0
            while off < d.count {
                let w = Darwin.send(fd, p.baseAddress! + off, d.count - off, 0)
                if w <= 0 { return false }
                off += w
            }
            return true
        }
    }
    private func nonce(_ n: UInt64) -> AES.GCM.Nonce { try! AES.GCM.Nonce(data: Data(count: 4) + be(n)) }

    /// True once the phone has proved it knows the pairing code.
    func handshake(_ code: String) -> Bool {
        var one: Int32 = 1
        setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, 4)
        setsockopt(fd, SOL_SOCKET, SO_KEEPALIVE, &one, 4)
        timeout(SO_RCVTIMEO, near ? 8 : 3); timeout(SO_SNDTIMEO, near ? 30 : 4)
        let mine = Data((0..<16).map { _ in UInt8.random(in: 0...255) })
        let end = Date() + (near ? 15 : 5)
        guard write(mine), let theirs = read(16, end) else { return false }
        let psk = SymmetricKey(data: SHA256.hash(data: Data(("copysync-v1:" + code).utf8)))
        func key(_ dir: String) -> SymmetricKey {
            SymmetricKey(data: Data(HMAC<SHA256>.authenticationCode(for: Data(dir.utf8) + mine + theirs, using: psk)))
        }
        tx = key("mac>phone"); rx = key("phone>mac")
        guard let hi = receive(limit: 64, end), hi.0 == "H" else { return false }
        peer = String(decoding: hi.1, as: UTF8.self)
        timeout(SO_RCVTIMEO, peer == "bulk" ? 30 : 0)
        if peer == "bulk" { timeout(SO_SNDTIMEO, 30) }
        return send("H", Data("2".utf8))
    }
    func send(_ type: Character, _ payload: Data) -> Bool {
        lock.lock(); defer { lock.unlock() }
        let box = try! AES.GCM.seal(Data([type.asciiValue!]) + payload, using: tx, nonce: nonce(txN))
        txN += 1
        return write(be(UInt32(box.ciphertext.count + 16)) + box.ciphertext + box.tag)
    }
    func receive(limit: Int = maxText + 64, _ end: Date = .distantFuture) -> (Character, Data)? {
        guard let h = read(4, end) else { return nil }
        let n = Int(num(h))
        guard n > 16, n <= limit, let d = read(n, end == .distantFuture ? Date() + (near ? 180 : 30) : end),
              let box = try? AES.GCM.SealedBox(nonce: nonce(rxN), ciphertext: d.prefix(n - 16), tag: d.suffix(16)),
              let plain = try? AES.GCM.open(box, using: rx) else { return nil }
        rxN += 1
        return (Character(UnicodeScalar(plain[plain.startIndex])), Data(plain.dropFirst()))
    }
}
