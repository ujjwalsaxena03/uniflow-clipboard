// Images and files, each batch over its own connection so copied text never waits behind them.
//   phone: G id                      Mac: D…, E total      phone: A id     (image from the Mac)
//   phone: B id age kind size name   Mac: R
//   phone: D…, E total               Mac: A id             (image or file from the phone; repeats)
// kind is "I" (image, goes on the clipboard) or "F" (file, goes to Downloads). size may be unknown (all ones).
import AppKit
import ImageIO
import UniformTypeIdentifiers

let downloads = opt("--downloads").map { URL(fileURLWithPath: $0) }
    ?? FileManager.default.urls(for: .downloadsDirectory, in: .userDomainMask)[0]

private func next(_ l: Link) -> (Character, Data)? { l.receive(limit: chunk + 64, Date() + 30) }

func transfer(_ l: Link) {
    while let (t, d) = next(l) {
        switch t {
        case "G":
            guard d.count == 8 else { return }
            if DispatchQueue.main.sync(execute: { sync.pending?.id }) != num(d) { outbox.send(l, num(d)); return }
            guard let p = DispatchQueue.main.sync(execute: { sync.pending }), p.id == num(d), let img = p.image else { return }
            var off = 0
            while off < img.count {
                let n = min(chunk, img.count - off)
                guard l.send("D", img.subdata(in: off..<off + n)) else { return }
                off += n
            }
            guard l.send("E", be(UInt64(img.count))), let a = next(l), a.0 == "A" else { return }
            DispatchQueue.main.sync { sync.confirmed(p.id) }
        case "X": outbox.refused(d); return
        case "B":
            guard d.count >= 25 else { return }
            let id = num(d.prefix(8)), at = Date() - Double(num(d[8..<16])) / 1000, size = num(d[17..<25])
            let name = String(decoding: d.dropFirst(25), as: UTF8.self)
            switch Character(UnicodeScalar(d[16])) {
            case "I": guard image(l, id, at) else { return }
            case "F": guard file(l, id, name, size == .max ? nil : size) else { return }
            default: return
            }
        default: return
        }
    }
}

/// Passes each piece to `take` and returns true only if everything arrived.
private func pieces(_ l: Link, _ take: (Data) -> Bool) -> Bool {
    guard l.send("R", Data()) else { return false }
    var total: UInt64 = 0
    while let (t, d) = next(l) {
        if t == "E" { return d.count == 8 && num(d) == total }
        guard t == "D", take(d) else { return false }
        total += UInt64(d.count)
    }
    return false
}

private func image(_ l: Link, _ id: UInt64, _ at: Date) -> Bool {
    var all = Data()
    guard pieces(l, { all.append($0); return all.count <= maxImage }) else { log("an image from the phone did not arrive fully"); return false }
    // trust the contents, not the name the phone gave
    guard let src = CGImageSourceCreateWithData(all as CFData, nil), let type = CGImageSourceGetType(src) as String?,
          let tiff = NSImage(data: all)?.tiffRepresentation else { log("skipped: not a readable image"); return false }
    guard DispatchQueue.main.sync(execute: { sync.gotImage(id, at, all, .init(type), tiff) }) else { return false }
    return l.send("A", be(id))
}

/// A plain, visible file name: no folders, no hidden files, nothing that could escape Downloads.
func safeName(_ n: String) -> String {
    var s = String(n.unicodeScalars.filter { !CharacterSet.controlCharacters.contains($0) })
    s = s.replacingOccurrences(of: "/", with: "-").replacingOccurrences(of: ":", with: "-").replacingOccurrences(of: "\\", with: "-")
    while let c = s.first, c == "." || c == " " { s.removeFirst() }
    while s.utf8.count > 200 { let e = (s as NSString).pathExtension; let b = (s as NSString).deletingPathExtension
        if b.count < 2 { s = String(s.prefix(40)); break }
        s = e.isEmpty ? String(b.dropLast()) : String(b.dropLast()) + "." + e }
    return s.isEmpty ? "File from phone" : s
}

private func file(_ l: Link, _ id: UInt64, _ rawName: String, _ size: UInt64?) -> Bool {
    let fm = FileManager.default, name = safeName(rawName)
    if let size, let free = try? downloads.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey]).volumeAvailableCapacityForImportantUsage,
       free < 0 || size > UInt64(free) { log("refused a file: not enough space"); _ = l.send("X", Data("Not enough space on your Mac".utf8)); return false }
    let part = downloads.appendingPathComponent(".copysync-\(id).part")
    guard fm.createFile(atPath: part.path, contents: nil), let h = try? FileHandle(forWritingTo: part) else {
        log("could not write to Downloads (permission?)")
        _ = l.send("X", Data("Your Mac did not allow saving to Downloads".utf8)); return false
    }
    defer { try? fm.removeItem(at: part) }   // gone already if the file was completed
    var got: UInt64 = 0
    let ok = pieces(l) { d in got += UInt64(d.count); return (size == nil || got <= size!) && (try? h.write(contentsOf: d)) != nil }
    guard (try? h.close()) != nil, ok else { log("a file from the phone did not arrive fully"); return false }
    // like AirDrop, mark it as received so macOS checks it before it is opened
    let mark = String(format: "0081;%08x;Uniflow Clipboard;", Int(Date().timeIntervalSince1970))
    setxattr(part.path, "com.apple.quarantine", mark, mark.utf8.count, 0, 0)
    let base = (name as NSString).deletingPathExtension, ext = (name as NSString).pathExtension
    for n in 1...999 {
        let to = downloads.appendingPathComponent(n == 1 ? name : ext.isEmpty ? "\(base) \(n)" : "\(base) \(n).\(ext)")
        // never replaces an existing file
        if renamex_np(part.path, to.path, UInt32(RENAME_EXCL)) == 0 {
            log("saved a file (\(got / 1024) KB) to Downloads")
            DispatchQueue.main.sync { sync.lastFile = to; arrived.file(to); model.play(.toMac) }
            DistributedNotificationCenter.default().post(name: .init("com.apple.DownloadFileFinished"), object: to.path)
            return l.send("A", be(id))
        }
        if errno != EEXIST { break }
    }
    log("could not save the file"); _ = l.send("X", Data("Your Mac could not save the file".utf8))
    return false
}
