// Tap-to-pair over the local network, so nobody has to type the pairing code.
// It uses its own port and is open only while this Mac is waiting for a phone. Frames: length(2, BE) + bytes.
//   Mac: "UNIFLOW1", Mac name      phone: SHA256(phone key + phone nonce + phone name)
//   Mac: Mac key + Mac nonce       phone: phone key + phone nonce + phone name
// Both then show six digits made from everything above. Someone in the middle would have to guess them: the
// phone's choices are fixed before it sees the Mac's. Only when the person confirms does the Mac send the code.
//   Mac: sealed pairing code       phone: sealed "ok", once confirmed there too
import CryptoKit
import Foundation

final class Pairing {
    enum State: Equatable { case off, waiting, confirm(String, String), sent(String), done(String), failed(String) }
    /// Main queue only.
    private(set) var state = State.off { didSet { model.pairing = state } }
    private var round = 0, answer: Bool?, listening = false

    var open: Bool { state != .off }

    func start() {
        if case .failed = state, listening { state = .waiting; return }
        if case .done = state {} else if case .failed = state {} else if open { return }   // never interrupts a phone that is pairing
        round += 1; state = .waiting; listening = true
        let mine = round
        Thread.detachNewThread { [self] in listen(mine) }
    }
    func stop() { round += 1; answer = false; state = .off }
    func reply(_ yes: Bool) { guard case .confirm = state else { return }; answer = yes }

    private func alive(_ r: Int) -> Bool { DispatchQueue.main.sync { round == r } }

    private func listen(_ r: Int) {
        let s = socket(AF_INET, SOCK_STREAM, 0); var one: Int32 = 1
        defer { Darwin.close(s) }
        setsockopt(s, SOL_SOCKET, SO_REUSEADDR, &one, 4)
        var a = sockaddr_in(); a.sin_family = sa_family_t(AF_INET); a.sin_port = (port + 10).bigEndian
        var ok = false
        for _ in 0..<10 where !ok {   // the last round may still be closing
            ok = withUnsafePointer(to: &a) { $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { bind(s, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) } } == 0 && Darwin.listen(s, 16) == 0
            if !ok { usleep(200_000) }
        }
        guard ok else { log("cannot listen for pairing"); DispatchQueue.main.async { [self] in if round == r { listening = false; state = .failed("Something else on this Mac is using the pairing port.") } }; return }
        let slots = DispatchSemaphore(value: 8)
        while alive(r) {
            var p = pollfd(fd: s, events: Int16(POLLIN), revents: 0)
            guard poll(&p, 1, 300) > 0 else { continue }
            let c = accept(s, nil, nil)
            guard c >= 0 else { continue }
            guard slots.wait(timeout: .now()) == .success else { Darwin.close(c); continue }
            Thread.detachNewThread { [self] in talk(c, r); Darwin.close(c); slots.signal() }
        }
    }

    private func put(_ c: Int32, _ d: Data) -> Bool {
        let all = be(UInt16(d.count)) + d
        return all.withUnsafeBytes { Darwin.send(c, $0.baseAddress!, all.count, 0) } == all.count
    }
    private func get(_ c: Int32, _ limit: Int) -> Data? {
        func read(_ n: Int) -> Data? {
            var out = Data(), b = [UInt8](repeating: 0, count: 512)
            while out.count < n { let k = recv(c, &b, min(512, n - out.count), 0); if k <= 0 { return nil }; out.append(contentsOf: b[0..<k]) }
            return out
        }
        guard let h = read(2) else { return nil }
        let n = Int(num(h)); guard n > 0, n <= limit else { return nil }
        return read(n)
    }

    private func talk(_ c: Int32, _ r: Int) {
        var one: Int32 = 1, t = timeval(tv_sec: 4, tv_usec: 0)
        setsockopt(c, SOL_SOCKET, SO_NOSIGPIPE, &one, 4)
        setsockopt(c, SOL_SOCKET, SO_RCVTIMEO, &t, socklen_t(MemoryLayout<timeval>.size)); setsockopt(c, SOL_SOCKET, SO_SNDTIMEO, &t, socklen_t(MemoryLayout<timeval>.size))
        let myName = Data((Host.current().localizedName ?? "Mac").prefix(40).utf8)
        guard put(c, Data("UNIFLOW1".utf8)), put(c, myName), let promise = get(c, 32), promise.count == 32 else { return }   // a phone looking around stops here
        let key = P256.KeyAgreement.PrivateKey(), nonce = Data((0..<16).map { _ in UInt8.random(in: 0...255) })
        let mine = key.publicKey.x963Representation + nonce
        guard put(c, mine), let theirs = get(c, 65 + 16 + 160), theirs.count > 81, Data(SHA256.hash(data: theirs)) == promise,
              let pub = try? P256.KeyAgreement.PublicKey(x963Representation: theirs.prefix(65)),
              let shared = try? key.sharedSecretFromKeyAgreement(with: pub) else { log("pairing failed: bad data"); return }
        let name = String(String(decoding: theirs.dropFirst(81), as: UTF8.self).unicodeScalars.filter { !CharacterSet.controlCharacters.contains($0) }.map(Character.init).prefix(40))
        let all = Data(SHA256.hash(data: Data("uniflow-pair-1".utf8) + promise + mine + theirs + myName))
        let digits = String(format: "%06llu", num(all.prefix(8)) % 1_000_000)
        let k = SymmetricKey(data: Data(HMAC<SHA256>.authenticationCode(for: Data("uniflow-key".utf8) + all, using: SymmetricKey(data: shared.withUnsafeBytes { Data($0) }))))
        let first = DispatchQueue.main.sync { () -> Bool in
            guard round == r, state == .waiting || { if case .failed = state { return true }; return false }() else { return false }
            answer = nil; state = .confirm(name, digits); return true
        }
        guard first else { return }   // one phone at a time
        log("a phone asks to pair")
        func end(_ s: State) { DispatchQueue.main.sync { if round == r { state = s } } }
        let until = Date() + 120
        while true {
            let (a, here) = DispatchQueue.main.sync { (answer, round == r) }
            if !here { return }
            if a == true { break }
            var b: UInt8 = 0; let n = recv(c, &b, 1, MSG_PEEK | MSG_DONTWAIT)
            if n == 0 || (n < 0 && errno != EAGAIN) { end(.failed("The phone stopped pairing.")); return }
            if a == false { log("pairing was declined"); end(.waiting); return }
            if Date() > until { end(.failed("Pairing took too long.")); return }
            usleep(100_000)
        }
        func nonceOf(_ n: UInt8) -> AES.GCM.Nonce { try! AES.GCM.Nonce(data: Data(count: 11) + [n]) }
        let box = try! AES.GCM.seal(Data(code.utf8), using: k, nonce: nonceOf(1))
        end(.sent(name))
        t.tv_sec = 120; setsockopt(c, SOL_SOCKET, SO_RCVTIMEO, &t, socklen_t(MemoryLayout<timeval>.size))
        guard put(c, box.ciphertext + box.tag), let d = get(c, 64), d.count > 16,
              let sealed = try? AES.GCM.SealedBox(nonce: nonceOf(2), ciphertext: d.dropLast(16), tag: d.suffix(16)),
              (try? AES.GCM.open(sealed, using: k)) == Data("ok".utf8) else { end(.failed("The phone did not confirm the number.")); return }
        log("paired with a phone")
        DispatchQueue.main.sync {
            UserDefaults.standard.set(name, forKey: "phoneName"); model.phone = name
            guard round == r else { return }
            round += 1; state = .done(name)   // stops listening
            let mine = round
            DispatchQueue.main.asyncAfter(deadline: .now() + 4) { [self] in if round == mine { state = .off } }
        }
    }
}
