import AppKit
import WebKit

final class Tab: NSObject, WKWebExtensionTab {
    let web: WKWebView
    unowned let shell: Shell
    init(_ web: WKWebView, _ shell: Shell) {
        self.web = web
        self.shell = shell
    }
    func window(for context: WKWebExtensionContext) -> (any WKWebExtensionWindow)? { shell }
    func webView(for context: WKWebExtensionContext) -> WKWebView? { web }
    func url(for context: WKWebExtensionContext) -> URL? { web.url }
    func title(for context: WKWebExtensionContext) -> String? { web.title }
    func isSelected(for context: WKWebExtensionContext) -> Bool { shell.tabs.first === self }
    func loadURL(_ url: URL, for context: WKWebExtensionContext) async throws {
        shell.say(["loads": url.absoluteString])
        web.load(URLRequest(url: url))
    }
}

final class Shell: NSObject, WKWebExtensionWindow, WKWebExtensionControllerDelegate, WKNavigationDelegate {
    var tabs: [Tab] = []
    var controller: WKWebExtensionController!
    var context: WKWebExtensionContext!
    var frame: NSWindow!
    var popup: WKWebView?

    func say(_ body: [String: Any]) {
        let data = try! JSONSerialization.data(withJSONObject: body, options: [.sortedKeys, .fragmentsAllowed])
        FileHandle.standardOutput.write(data + Data([10]))
    }

    func tabs(for context: WKWebExtensionContext) -> [any WKWebExtensionTab] { tabs }
    func activeTab(for context: WKWebExtensionContext) -> (any WKWebExtensionTab)? { tabs.first }
    func windowType(for context: WKWebExtensionContext) -> WKWebExtension.WindowType { .normal }
    func windowState(for context: WKWebExtensionContext) -> WKWebExtension.WindowState { .normal }
    func isPrivate(for context: WKWebExtensionContext) -> Bool { false }
    func webExtensionController(_ controller: WKWebExtensionController, openWindowsFor context: WKWebExtensionContext) -> [any WKWebExtensionWindow] { [self] }
    func webExtensionController(_ controller: WKWebExtensionController, focusedWindowFor context: WKWebExtensionContext) -> (any WKWebExtensionWindow)? { self }
    func webExtensionController(_ controller: WKWebExtensionController, openNewTabUsing configuration: WKWebExtension.TabConfiguration, for context: WKWebExtensionContext) async throws -> (any WKWebExtensionTab)? {
        say(["opens": configuration.url?.absoluteString ?? ""])
        return nil
    }
    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        say(["loaded": webView.url?.absoluteString ?? ""])
    }

    func start(_ folder: URL, _ store: UUID) async {
        do {
            let made = try await WKWebExtension(resourceBaseURL: folder)
            let settings = WKWebExtensionController.Configuration(identifier: store)
            controller = WKWebExtensionController(configuration: settings)
            controller.delegate = self
            context = WKWebExtensionContext(for: made)
            context.uniqueIdentifier = "pl.adixlink.spectra.test"
            context.isInspectable = true
            for one in made.requestedPermissions { context.setPermissionStatus(.grantedExplicitly, for: one) }
            for one in made.allRequestedMatchPatterns { context.setPermissionStatus(.grantedExplicitly, for: one) }
            let page = WKWebViewConfiguration()
            page.webExtensionController = controller
            page.websiteDataStore = WKWebsiteDataStore(forIdentifier: store)
            let web = WKWebView(frame: NSRect(x: 0, y: 0, width: 900, height: 620), configuration: page)
            web.navigationDelegate = self
            tabs = [Tab(web, self)]
            frame = NSWindow(contentRect: web.frame, styleMask: [.borderless], backing: .buffered, defer: false)
            frame.contentView = NSView(frame: web.frame)
            frame.contentView!.addSubview(web)
            frame.setFrameOrigin(NSPoint(x: -4000, y: -4000))
            frame.orderBack(nil)
            controller.didOpenWindow(self)
            try controller.load(context)
            controller.didOpenTab(tabs[0])
            controller.didFocusWindow(self)
            try await context.loadBackgroundContent()
            say(["ready": true, "errors": (made.errors + context.errors).map(\.localizedDescription)])
        } catch {
            say(["failed": "\(error)"])
        }
        while let line = await next() {
            guard let given = try? JSONSerialization.jsonObject(with: Data(line.utf8)) as? [String: Any] else { continue }
            await run(given)
        }
        exit(0)
    }

    func next() async -> String? { await Task.detached { readLine() }.value }

    func run(_ given: [String: Any]) async {
        let web = given["in"] as? String == "popup" ? popup : tabs[0].web
        switch given["do"] as? String {
        case "page":
            let url = URL(string: given["url"] as! String)!
            tabs[0].web.loadSimulatedRequest(URLRequest(url: url), responseHTML: given["html"] as! String)
        case "open":
            tabs[0].web.load(URLRequest(url: URL(string: given["url"] as! String)!))
        case "popup":
            popup?.removeFromSuperview()
            let view = WKWebView(frame: NSRect(x: 0, y: 0, width: given["wide"] as? Int ?? 360, height: given["high"] as? Int ?? 580), configuration: context.webViewConfiguration!)
            view.navigationDelegate = self
            frame.contentView!.addSubview(view)
            view.load(URLRequest(url: URL(string: given["path"] as? String ?? "popup.html", relativeTo: context.baseURL)!))
            popup = view
        case "close":
            popup?.removeFromSuperview()
            popup = nil
            say(["closed": true])
        case "js":
            do {
                let value = try await web!.callAsyncJavaScript(given["code"] as! String, arguments: [:], in: nil, contentWorld: .page)
                say(["value": value ?? NSNull()])
            } catch {
                say(["error": "\((error as NSError).userInfo["WKJavaScriptExceptionMessage"] ?? error)"])
            }
        case "click":
            let x = given["x"] as! Double, y = given["y"] as! Double
            let point = web!.convert(NSPoint(x: x, y: web!.isFlipped ? y : web!.bounds.height - y), to: nil)
            for kind in [NSEvent.EventType.leftMouseDown, .leftMouseUp] {
                let event = NSEvent.mouseEvent(with: kind, location: point, modifierFlags: [], timestamp: ProcessInfo.processInfo.systemUptime, windowNumber: frame.windowNumber, context: nil, eventNumber: 0, clickCount: 1, pressure: 1)!
                kind == .leftMouseDown ? web!.mouseDown(with: event) : web!.mouseUp(with: event)
            }
            say(["clicked": true])
        case "shot":
            let image = try? await web!.takeSnapshot(configuration: nil)
            let data = image?.tiffRepresentation.flatMap(NSBitmapImageRep.init(data:))?.representation(using: .png, properties: [:])
            try? data?.write(to: URL(fileURLWithPath: given["path"] as! String))
            say(["shot": data != nil])
        case "errors":
            say(["errors": context.errors.map(\.localizedDescription)])
        default:
            exit(0)
        }
    }
}

let app = NSApplication.shared
app.setActivationPolicy(.prohibited)
let shell = Shell()
let folder = URL(fileURLWithPath: CommandLine.arguments[1])
let store = UUID(uuidString: CommandLine.arguments[2])!
Task { @MainActor in await shell.start(folder, store) }
app.run()
