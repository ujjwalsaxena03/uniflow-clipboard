// The newest photo from the phone, kept as a private file while it is on the clipboard.
import Foundation

enum PhotoFile {
    private static let folder = dir.appendingPathComponent("photo")

    static func save(_ d: Data) -> URL? {
        let own = folder.appendingPathComponent(UUID().uuidString), to = own.appendingPathComponent("Photo from phone.jpg")
        do {
            try FileManager.default.createDirectory(at: own, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
            try d.write(to: to)
            return to
        } catch { log("could not keep the photo as a file"); return nil }   // it can still be pasted as a picture
    }

    private static func all() -> [URL] { (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? [] }

    /// At the start: deletes what an earlier run left, except a photo that is still on the clipboard.
    static func clear(keep: String?) {
        for u in all() where keep?.contains(u.lastPathComponent) != true { try? FileManager.default.removeItem(at: u) }
    }
    /// Deletes the photos that exist now, a little later.
    static func clear(after s: Double) {
        let old = all()
        guard !old.isEmpty else { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + s) { for u in old { try? FileManager.default.removeItem(at: u) } }
    }
}
