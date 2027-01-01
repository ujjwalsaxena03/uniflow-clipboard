// Tells the person when a file from the phone has been saved. Clicking the notification shows it in Finder.
import AppKit
import UserNotifications

final class Arrived: NSObject, UNUserNotificationCenterDelegate {
    private var files: [URL] = [], last = Date.distantPast, batch = ""
    // only the real app can notify, not the one run without a screen for tests
    private var center: UNUserNotificationCenter? { Bundle.main.bundleIdentifier != nil && sync.item != nil ? .current() : nil }

    func start() { center?.delegate = self }

    func file(_ u: URL) {
        guard let center else { return }
        // files sent together share one notification
        if Date().timeIntervalSince(last) > 15 { files = []; batch = UUID().uuidString }
        files.append(u); last = Date()
        let c = UNMutableNotificationContent(), all = files, id = batch
        c.title = "Received from \(model.phone.isEmpty ? "your phone" : model.phone)"
        c.body = all.count == 1 ? "\(u.lastPathComponent) is in Downloads." : "\(all.count) files are in Downloads."
        if all.count == 1 { c.sound = .default }
        c.userInfo = ["files": all.map(\.path)]
        // macOS asks the person the first time only
        center.requestAuthorization(options: [.alert, .sound]) { ok, _ in
            guard ok else { log("no notification: not allowed in System Settings"); return }
            center.add(UNNotificationRequest(identifier: id, content: c, trigger: nil)) { e in if let e { log("no notification: \(e.localizedDescription)") } }
        }
    }
    func userNotificationCenter(_ c: UNUserNotificationCenter, willPresent n: UNNotification, withCompletionHandler done: @escaping (UNNotificationPresentationOptions) -> Void) { done([.banner, .list, .sound]) }
    func userNotificationCenter(_ c: UNUserNotificationCenter, didReceive r: UNNotificationResponse, withCompletionHandler done: @escaping () -> Void) {
        let paths = r.notification.request.content.userInfo["files"] as? [String] ?? []
        NSWorkspace.shared.activateFileViewerSelecting(paths.map { URL(fileURLWithPath: $0) })
        done()
    }
}
