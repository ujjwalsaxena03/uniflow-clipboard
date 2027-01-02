// Files from the Mac to the phone: the switch, Finder's right-click item, and the sending window.
//   Mac (main link): F id size name        phone (own connection): G id, or X id reason
//   Mac: D…, E total                       phone: A id, or X id reason
import AppKit

private final class Outgoing {
    let id = UInt64.random(in: 1...UInt64.max), source: URL
    var file: URL, name: String, size: UInt64 = 0, temp: URL?
    var ready = false, started = false, cancelled = false
    init(_ u: URL) { source = u; file = u; name = u.lastPathComponent.precomposedStringWithCanonicalMapping }   // é as one character, as phones expect
}

private func short(_ n: String) -> String { n.count <= 40 ? n : n.prefix(22) + "…" + n.suffix(16) }

/// State lives on the main queue. One file is offered at a time.
final class Outbox: NSObject, NSWindowDelegate, NSDraggingDestination {
    private var queue: [Outgoing] = [], now: Outgoing?, done = 0, total = 0
    private let window = SendWindow()
    private let prep = DispatchQueue(label: "prepare")

    // MARK: the switch
    var on: Bool { UserDefaults.standard.bool(forKey: "sendFiles") }
    func set(_ v: Bool) {
        UserDefaults.standard.set(v, forKey: "sendFiles")
        log("sending files to the phone is \(v ? "on" : "off")")
        apply()
    }
    /// Makes Finder's menu and the menu bar icon match the switch.
    func apply() {
        if on { sync.item?.button?.window?.registerForDraggedTypes([.fileURL]) }
        else { sync.item?.button?.window?.unregisterDraggedTypes() }
        model.sendFiles = on
        sync.item?.button?.window?.delegate = on ? self : nil
        do { try QuickAction.set(on) } catch { log("could not change Finder's menu: \(error.localizedDescription)") }
    }

    // MARK: dropping on the menu bar icon
    func draggingEntered(_ i: NSDraggingInfo) -> NSDragOperation { on ? .copy : [] }
    func performDragOperation(_ i: NSDraggingInfo) -> Bool {
        let u = i.draggingPasteboard.readObjects(forClasses: [NSURL.self], options: [.urlReadingFileURLsOnly: true]) as? [URL] ?? []
        add(u)
        return !u.isEmpty
    }

    // MARK: sending
    func add(_ urls: [URL]) {
        let files = urls.filter(\.isFileURL)
        guard on, !files.isEmpty else { return }
        if now == nil { done = 0; total = 0 }
        total += files.count
        queue += files.map(Outgoing.init)
        if now == nil { next() }
    }

    private func next() {
        guard !queue.isEmpty else {
            now = nil
            window.finished(done == 1 ? "Sent. It's in your phone's Downloads folder." : "\(done) files sent. They're in your phone's Downloads folder.")
            return
        }
        let o = queue.removeFirst()
        now = o
        window.show("Getting \(short(o.name)) ready…") { [weak self] in self?.cancel() }
        if sync.paused { fail(o, "Uniflow Clipboard is paused"); return }
        prep.async { [self] in
            let problem = Self.prepare(o)
            DispatchQueue.main.async { [self] in
                guard now === o else { Self.clean(o); return }   // cancelled meanwhile
                if let problem { fail(o, problem); return }
                o.ready = true
                window.show("Looking for your phone…") { [weak self] in self?.cancel() }
                offer()
                DispatchQueue.main.asyncAfter(deadline: .now() + 20) { [self] in
                    if now === o, !o.started { fail(o, "Can't reach your phone. Check that both are on the same Wi-Fi or hotspot") }
                }
            }
        }
    }

    /// Folders are zipped, because a phone cannot receive them as they are. Returns a problem, if any.
    private static func prepare(_ o: Outgoing) -> String? {
        let fm = FileManager.default; var isDir: ObjCBool = false
        guard fm.fileExists(atPath: o.source.path, isDirectory: &isDir) else { return "\(short(o.name)) is no longer there" }
        if isDir.boolValue {
            let d = fm.temporaryDirectory.appendingPathComponent("copysync-\(o.id)")
            guard (try? fm.createDirectory(at: d, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])) != nil else { return "Could not prepare \(short(o.name))" }
            o.temp = d; o.name += ".zip"; o.file = d.appendingPathComponent("a.zip")
            let p = Process()
            p.executableURL = URL(fileURLWithPath: "/usr/bin/ditto")
            p.arguments = ["-c", "-k", "--sequesterRsrc", "--keepParent", o.source.path, o.file.path]
            p.standardError = FileHandle.nullDevice
            guard (try? p.run()) != nil else { return "Could not prepare \(short(o.name))" }
            while p.isRunning {
                if DispatchQueue.main.sync(execute: { o.cancelled }) { p.terminate() }
                usleep(50_000)
            }
            guard p.terminationStatus == 0 else { return "Could not prepare \(short(o.name))" }
        }
        // opening it here also lets macOS ask for permission before the phone is involved
        guard let h = try? FileHandle(forReadingFrom: o.file), let n = try? h.seekToEnd() else { return "macOS did not allow reading \(short(o.name))" }
        try? h.close()
        o.size = n
        return nil
    }
    private static func clean(_ o: Outgoing) { if let t = o.temp { try? FileManager.default.removeItem(at: t) } }

    /// Called for a new file, and again whenever the phone connects.
    func offer() {
        guard let o = now, o.ready, !o.started, let l = sync.link, !l.near else { return }
        guard l.peer == "3" else { fail(o, "Update Uniflow Clipboard on your phone to receive files"); return }
        sync.reply(l, "F", be(o.id) + be(o.size) + Data(o.name.utf8))
    }

    private func finish(_ o: Outgoing) { Self.clean(o); if now === o { now = nil } }

    private func fail(_ o: Outgoing, _ why: String) {
        guard now === o else { return }
        o.cancelled = true
        finish(o); queue = []
        log("a file was not sent to the phone")
        window.failed(why + "." + (total > 1 ? " \(done) of \(total) files were sent." : ""))
    }
    private func cancel() {
        guard let o = now else { window.close(); return }
        o.cancelled = true
        // a running transfer notices and cleans up by itself
        if !o.started { finish(o) }
        now = nil; queue = []
        log("sending to the phone was cancelled")
        window.close()
    }
    func stop() { if now != nil { cancel() } }

    /// The phone asked for a file. Runs on that connection's own thread.
    func send(_ l: Link, _ id: UInt64) {
        let found: (Outgoing, String)? = DispatchQueue.main.sync {
            guard let o = now, o.id == id, !o.started else { return nil }
            o.started = true
            let t = "Sending \(short(o.name))" + (total > 1 ? " (\(done + 1) of \(total))" : "")
            window.show(t) { [weak self] in self?.cancel() }
            return (o, t)
        }
        guard let (o, _) = found else { return }
        let why = stream(l, o)
        DispatchQueue.main.sync {
            if let why { Self.clean(o); fail(o, why) } else {
                finish(o)
                if !o.cancelled { done += 1; log("sent a file (\(o.size / 1024) KB) to the phone"); model.play(.toPhone); next() }
            }
        }
    }

    private func stream(_ l: Link, _ o: Outgoing) -> String? {
        let stopped = "Sending stopped before it finished"
        guard let h = try? FileHandle(forReadingFrom: o.file) else { return "Could not read \(short(o.name))" }
        defer { try? h.close() }
        var n: UInt64 = 0, shown = Date.distantPast
        while true {
            var part: Data?
            do { part = try autoreleasepool { try h.read(upToCount: chunk) } } catch { return "Could not read \(short(o.name))" }
            guard let d = part, !d.isEmpty else { break }
            guard l.send("D", d) else { return stopped }
            n += UInt64(d.count)
            if Date().timeIntervalSince(shown) > 0.1 {
                shown = Date()
                let quit = DispatchQueue.main.sync { () -> Bool in
                    if !o.cancelled { window.progress(Double(n) / Double(max(o.size, 1))) }
                    return o.cancelled
                }
                if quit { return stopped }
            }
        }
        guard l.send("E", be(n)), let (t, d) = l.receive(limit: 4096, Date() + 30) else { return stopped }
        if t == "X", d.count > 8 { return String(decoding: d.dropFirst(8), as: UTF8.self) }
        return t == "A" ? nil : stopped
    }

    /// The phone said no before starting, for example because it is full.
    func refused(_ d: Data) {
        guard d.count > 8 else { return }
        DispatchQueue.main.sync {
            if let o = now, o.id == num(d.prefix(8)) { fail(o, String(decoding: d.dropFirst(8).prefix(200), as: UTF8.self)) }
        }
    }
}

/// A small window that never takes the keyboard away from the app in front.
private final class SendWindow: NSObject {
    private var panel: NSPanel?, label = NSTextField(wrappingLabelWithString: ""), bar = NSProgressIndicator(), button = NSButton()
    private var onButton: () -> Void = {}, turn = 0

    private func make() {
        let p = NSPanel(contentRect: NSRect(x: 0, y: 0, width: 360, height: 120), styleMask: [.titled, .nonactivatingPanel, .utilityWindow], backing: .buffered, defer: true)
        p.title = "Send to your phone"; p.level = .floating; p.isReleasedWhenClosed = false; p.hidesOnDeactivate = false
        p.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
        label.preferredMaxLayoutWidth = 328
        label.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        bar.minValue = 0; bar.maxValue = 1; bar.style = .bar
        button.bezelStyle = .rounded; button.target = self; button.action = #selector(press)
        let v = NSView()
        for x in [label, bar, button] as [NSView] { x.translatesAutoresizingMaskIntoConstraints = false; v.addSubview(x) }
        NSLayoutConstraint.activate([
            v.widthAnchor.constraint(equalToConstant: 360),
            label.topAnchor.constraint(equalTo: v.topAnchor, constant: 14),
            label.leadingAnchor.constraint(equalTo: v.leadingAnchor, constant: 16), label.widthAnchor.constraint(equalToConstant: 328),
            bar.topAnchor.constraint(equalTo: label.bottomAnchor, constant: 10),
            bar.leadingAnchor.constraint(equalTo: label.leadingAnchor), bar.widthAnchor.constraint(equalTo: label.widthAnchor),
            button.topAnchor.constraint(equalTo: bar.bottomAnchor, constant: 10),
            button.trailingAnchor.constraint(equalTo: label.trailingAnchor),
            button.bottomAnchor.constraint(equalTo: v.bottomAnchor, constant: -14),
        ])
        p.contentView = v
        panel = p
    }
    @objc private func press() { onButton() }

    private func put(_ t: String, _ b: String, _ act: @escaping () -> Void) {
        guard sync.item != nil else { return }   // running without a screen
        turn += 1
        if panel == nil { make() }
        label.stringValue = t; button.title = b; onButton = act
        guard let p = panel, let v = p.contentView else { return }
        p.setContentSize(v.fittingSize)
        if !p.isVisible, let a = NSScreen.main?.visibleFrame { p.setFrameTopLeftPoint(NSPoint(x: a.maxX - p.frame.width - 16, y: a.maxY - 12)) }
        p.orderFrontRegardless()
    }
    func show(_ t: String, _ cancel: @escaping () -> Void) {
        bar.isHidden = false; bar.isIndeterminate = true; bar.startAnimation(nil)
        put(t, "Cancel", cancel)
    }
    func progress(_ f: Double) { bar.isIndeterminate = false; bar.doubleValue = f }
    func finished(_ t: String) {
        bar.stopAnimation(nil); bar.isIndeterminate = false; bar.doubleValue = 1
        put(t, "Done") { [weak self] in self?.close() }
        let mine = turn
        DispatchQueue.main.asyncAfter(deadline: .now() + 3) { [self] in if turn == mine { close() } }
    }
    func failed(_ t: String) {
        bar.stopAnimation(nil); bar.isHidden = true
        put(t, "OK") { [weak self] in self?.close() }
    }
    func close() { turn += 1; panel?.orderOut(nil) }
}

/// Finder's right-click item. It exists only while the switch is on.
enum QuickAction {
    static let title = opt("--action-name") ?? "Send to Phone"
    static var url: URL { FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent("Library/Services/\(title).workflow") }
    private static let marker = "CopySyncApp"

    static func set(_ on: Bool) throws {
        let fm = FileManager.default, info = url.appendingPathComponent("Contents/Info.plist")
        let app = Bundle.main.bundlePath
        let old = NSDictionary(contentsOf: info)
        // never touch a workflow of the same name that someone else made
        if fm.fileExists(atPath: url.path), old?[marker] == nil {
            if on { throw NSError(domain: "CopySync", code: 1, userInfo: [NSLocalizedDescriptionKey: "another \(title) action already exists"]) }
            return
        }
        if on ? old?[marker] as? String == app : old == nil { return }
        if fm.fileExists(atPath: url.path) { try fm.removeItem(at: url) }
        if on {
            guard app.hasSuffix(".app") else { return }
            try fm.createDirectory(at: info.deletingLastPathComponent(), withIntermediateDirectories: true)
            try write(workflow(app), url.appendingPathComponent("Contents/document.wflow"))
            try write([marker: app, "NSServices": [[
                "NSMenuItem": ["default": title], "NSMessage": "runWorkflowAsService",
                "NSRequiredContext": ["NSApplicationIdentifier": "com.apple.finder"], "NSSendFileTypes": ["public.item"],
            ] as [String: Any]]], info)
        }
        NSUpdateDynamicServices()
        let p = Process()   // makes Finder notice sooner
        p.executableURL = URL(fileURLWithPath: "/System/Library/CoreServices/pbs"); p.arguments = ["-update"]
        p.standardError = FileHandle.nullDevice; p.standardOutput = FileHandle.nullDevice
        try? p.run()
    }
    private static func write(_ d: [String: Any], _ u: URL) throws {
        try PropertyListSerialization.data(fromPropertyList: d, format: .xml, options: 0).write(to: u)
    }
    /// An Automator quick action that opens the chosen files with this app.
    private static func workflow(_ app: String) -> [String: Any] {
        let command = "/usr/bin/open -a '" + app.replacingOccurrences(of: "'", with: "'\\''") + "' \"$@\""
        let types = ["com.apple.cocoa.string"]
        let action: [String: Any] = [
            "AMAccepts": ["Container": "List", "Optional": true, "Types": types] as [String: Any],
            "AMActionVersion": "2.0.3", "AMApplication": ["Automator"],
            "AMParameterProperties": ["COMMAND_STRING": [String: Any](), "CheckedForUserDefaultShell": [String: Any](), "inputMethod": [String: Any](), "shell": [String: Any](), "source": [String: Any]()],
            "AMProvides": ["Container": "List", "Types": types] as [String: Any],
            "ActionBundlePath": "/System/Library/Automator/Run Shell Script.action", "ActionName": "Run Shell Script",
            "ActionParameters": ["COMMAND_STRING": command, "CheckedForUserDefaultShell": true, "inputMethod": 1, "shell": "/bin/sh", "source": ""] as [String: Any],
            "BundleIdentifier": "com.apple.RunShellScript", "CFBundleVersion": "2.0.3", "CanShowSelectedItemsWhenRun": false,
            "CanShowWhenRun": true, "Category": ["AMCategoryUtilities"], "Class Name": "RunShellScriptAction",
            "InputUUID": UUID().uuidString, "OutputUUID": UUID().uuidString, "UUID": UUID().uuidString, "UnlocalizedApplications": ["Automator"],
        ]
        return ["AMApplicationBuild": "523", "AMApplicationVersion": "2.10", "AMDocumentVersion": "2",
                "actions": [["action": action, "isViewVisible": 1] as [String: Any]], "connectors": [String: Any](),
                "workflowMetaData": ["applicationBundleID": "com.apple.finder", "inputTypeIdentifier": "com.apple.Automator.fileSystemObject",
                    "outputTypeIdentifier": "com.apple.Automator.nothing", "presentationMode": 15, "processesInput": false,
                    "serviceApplicationBundleID": "com.apple.finder", "serviceInputTypeIdentifier": "com.apple.Automator.fileSystemObject",
                    "serviceOutputTypeIdentifier": "com.apple.Automator.nothing", "serviceProcessesInput": false,
                    "workflowTypeIdentifier": "com.apple.Automator.servicesMenu"] as [String: Any]]
    }
}

/// Receives files that Finder's right-click item opens with this app.
final class Opener: NSObject, NSApplicationDelegate {
    func application(_ a: NSApplication, open urls: [URL]) { outbox.add(urls) }
    func applicationShouldHandleReopen(_ a: NSApplication, hasVisibleWindows: Bool) -> Bool { window.show(); return true }   // opened from Finder
}
