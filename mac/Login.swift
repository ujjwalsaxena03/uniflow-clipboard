// What the app does for itself when it was not set up by install.sh: start at login and keep a log.
import AppKit
import ServiceManagement

enum Login {
    /// True for the downloaded app. install.sh starts the app itself, and tests pass options.
    static let own = isApp && !FileManager.default.fileExists(atPath: NSHomeDirectory() + "/Library/LaunchAgents/\(Bundle.main.bundleIdentifier!).plist")
    private static let isApp = Bundle.main.bundleIdentifier != nil && opt("--port") == nil && !CommandLine.arguments.contains("--headless")
    static var on: Bool { SMAppService.mainApp.status == .enabled }

    /// Runs first, before anything is created or opened.
    static func prepare() {
        guard isApp else { return }
        let path = Bundle.main.bundlePath
        // opened from the disk image, or from a download that macOS runs from a temporary place
        if own, path.hasPrefix("/Volumes/") || path.contains("/AppTranslocation/") {
            stop("Move Uniflow Clipboard to Applications first", "Drag it into your Applications folder, then open it from there.")
        }
        // also when install.sh set it up but the person quit it and opened it again by hand
        let file = NSHomeDirectory() + "/Library/Logs/\(Bundle.main.infoDictionary?["CFBundleName"] as? String ?? "Uniflow Clipboard").log"
        let size = (try? FileManager.default.attributesOfItem(atPath: file)[.size] as? Int) ?? 0
        freopen(file, size > 1_000_000 ? "w" : "a", stdout)
        setvbuf(stdout, nil, _IOLBF, 0)
    }
    /// Turned on once, at the first start. After that it is the person's choice.
    static func firstStart() {
        guard own, !UserDefaults.standard.bool(forKey: "loginSet") else { return }
        UserDefaults.standard.set(true, forKey: "loginSet")
        set(true)
    }
    static func set(_ yes: Bool) {
        do {
            if yes { try SMAppService.mainApp.register() } else { try SMAppService.mainApp.unregister() }
            log("open at login: \(yes ? "on" : "off")")
        } catch { log("could not change open at login: \(error.localizedDescription)") }
        if yes, SMAppService.mainApp.status == .requiresApproval { log("open at login needs approval in System Settings") }
    }
    static func stop(_ title: String, _ text: String) -> Never {
        let app = NSApplication.shared
        app.setActivationPolicy(.accessory)
        let a = NSAlert(); a.messageText = title; a.informativeText = text
        app.activate(ignoringOtherApps: true)
        a.runModal(); exit(0)
    }
}
