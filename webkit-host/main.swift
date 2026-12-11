// RedTVWebKitHost: genuine WKWebViews (Safari's engine) for the Java engine on macOS, which drives them as Android
// WebViews to run YouTube's BotGuard / PoToken check. The macOS counterpart of webview2-host/Program.cs, with the same
// protocol, so windows/webview/WebView2Host.java drives either. No automation, no DevTools, no disguise: each view is
// a plain WKWebView with its own default user agent, in a borderless window that can't be seen or clicked.
//
// Protocol: one JSON object per line.
//   stdin  {"id":1,"op":"create"}                                  -> {"re":1,"view":7}
//          {"id":2,"op":"addScript","view":7,"script":"..."}       -> {"re":2}  (runs now and on every new document)
//          {"id":3,"op":"loadHtml","view":7,"url":"https://www.youtube.com/","html":"...","block":true} -> {"re":3}
//          {"id":4,"op":"navigate","view":7,"url":"..."}          -> {"re":4}
//          {"id":5,"op":"eval","view":7,"script":"1+1"}           -> {"re":5,"result":"2"}  (result is JSON text)
//          {"id":6,"op":"userAgent","view":7,"ua":"..."}          -> {"re":6}
//          {"id":7,"op":"destroy","view":7}                       -> {"re":7}
//   stdout {"re":N,"error":"..."} on failure, and events:
//          {"ev":"ready","version":"..."}                      once it's up
//          {"ev":"message","view":7,"data":{...}}              window.webkit.messageHandlers.redtv.postMessage(data)
//          {"ev":"loaded","view":7,"ok":true}                  navigation completed
//          {"ev":"crashed","view":7,"kind":"WebContentProcessTerminated"}
//
// Build: swiftc -O -swift-version 5 -framework AppKit -framework WebKit -o RedTVWebKitHost main.swift
// (app/build.gradle.kts's buildWebKitHost task does this). --user-data <folder> is accepted for the same command line
// as the Windows helper; WebKit keeps this program's cookies and storage in its own default place.

import AppKit
import WebKit

// MARK: - Output

let outputLock = NSLock()

func emit(_ message: [String: Any]) {
    guard let data = try? JSONSerialization.data(withJSONObject: message, options: []) else { return }
    outputLock.lock()
    defer { outputLock.unlock() }
    FileHandle.standardOutput.write(data)
    FileHandle.standardOutput.write(Data([0x0A]))
}

/// A JavaScript result as JSON text, the way WebView2's ExecuteScriptAsync gives it ("null" for undefined / none).
func jsonText(_ value: Any?) -> String {
    guard let value = value, !(value is NSNull) else { return "null" }
    let wrapped: [Any] = [value]
    guard JSONSerialization.isValidJSONObject(wrapped),
          let data = try? JSONSerialization.data(withJSONObject: wrapped, options: []),
          let text = String(data: data, encoding: .utf8), text.count >= 2 else { return "null" }
    return String(text.dropFirst().dropLast()) // without the [ ]
}

// MARK: - Views

/// With the page's network loads blocked (Android's setBlockNetworkLoads): every http(s) subresource fails.
let blockRulesJson = """
[{"trigger":{"url-filter":"^https?://","resource-type":["image","style-sheet","script","font","raw","svg-document","media","popup"]},"action":{"type":"block"}}]
"""
var blockRules: WKContentRuleList?

/// WebKit slows down pages it thinks nobody can see. These views are never meant to be seen, but must run at full
/// speed, like an Android WebView: turn off WebKit's check of whether its window is covered (if this WebKit has it).
func keepRunningWhenHidden(_ web: WKWebView) {
    let selector = NSSelectorFromString("_setWindowOcclusionDetectionEnabled:")
    guard web.responds(to: selector), let implementation = web.method(for: selector) else { return }
    typealias Setter = @convention(c) (AnyObject, Selector, Bool) -> Void
    unsafeBitCast(implementation, to: Setter.self)(web, selector, false)
}

final class View: NSObject, WKNavigationDelegate, WKScriptMessageHandler {
    let id: Int
    let web: WKWebView
    private let window: NSWindow
    private var blocking = false

    init(id: Int) {
        self.id = id
        let frame = NSRect(x: 0, y: 0, width: 1280, height: 720)
        let config = WKWebViewConfiguration()
        config.websiteDataStore = WKWebsiteDataStore.default()
        web = WKWebView(frame: frame, configuration: config)
        // A real window, ordered in (so WebKit treats the page as shown) but fully transparent and click-through
        window = NSWindow(contentRect: frame, styleMask: [.borderless], backing: .buffered, defer: false)
        super.init()
        web.configuration.userContentController.add(self, name: "redtv")
        web.navigationDelegate = self
        keepRunningWhenHidden(web)
        window.isReleasedWhenClosed = false
        window.contentView = web
        window.alphaValue = 0
        window.isOpaque = false
        window.hasShadow = false
        window.ignoresMouseEvents = true
        window.level = .floating
        window.collectionBehavior = [.canJoinAllSpaces, .stationary, .ignoresCycle, .fullScreenAuxiliary]
        window.title = "RedTV WebView \(id)"
        window.orderFrontRegardless()
    }

    func addScript(_ source: String, done: @escaping () -> Void) {
        web.configuration.userContentController.addUserScript(
            WKUserScript(source: source, injectionTime: .atDocumentStart, forMainFrameOnly: false))
        // And in the document there now; answer even if WebKit never does (a view that has loaded nothing yet)
        var answered = false
        let answer = { if !answered { answered = true; done() } }
        web.evaluateJavaScript(source) { _, _ in answer() }
        DispatchQueue.main.asyncAfter(deadline: .now() + 2, execute: answer)
    }

    func setBlocking(_ block: Bool) {
        guard let rules = blockRules, block != blocking else { return }
        let controller = web.configuration.userContentController
        if block { controller.add(rules) } else { controller.remove(rules) }
        blocking = block
    }

    /// Android's loadDataWithBaseURL: the page's HTML, as if it came from url (same origin, cookies, fetch rules).
    func loadHtml(url: String, html: String, block: Bool) {
        setBlocking(block)
        web.loadHTMLString(html, baseURL: URL(string: url))
    }

    func navigate(_ url: String) {
        guard let address = URL(string: url) else { return }
        web.load(URLRequest(url: address))
    }

    func close() {
        let controller = web.configuration.userContentController
        controller.removeScriptMessageHandler(forName: "redtv")
        controller.removeAllUserScripts()
        web.navigationDelegate = nil
        web.stopLoading()
        window.orderOut(nil)
        window.contentView = nil
        window.close()
    }

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        let body = message.body
        let data: Any = JSONSerialization.isValidJSONObject(body) ? body : ["t": "raw", "p": String(describing: body)]
        emit(["ev": "message", "view": id, "data": data])
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        emit(["ev": "loaded", "view": id, "ok": true])
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        emit(["ev": "loaded", "view": id, "ok": false, "status": error.localizedDescription])
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        emit(["ev": "loaded", "view": id, "ok": false, "status": error.localizedDescription])
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        emit(["ev": "crashed", "view": id, "kind": "WebContentProcessTerminated"])
    }
}

// MARK: - Requests (on the main thread)

var views: [Int: View] = [:]
var nextView = 1

func handle(_ request: [String: Any]) {
    let id = (request["id"] as? Int) ?? 0
    func send(_ extra: [String: Any] = [:]) {
        var reply: [String: Any] = ["re": id]
        for (key, value) in extra { reply[key] = value }
        emit(reply)
    }
    func text(_ key: String) -> String { (request[key] as? String) ?? "" }
    guard let op = request["op"] as? String else { send(["error": "no op"]); return }
    if op == "create" {
        let view = View(id: nextView)
        nextView += 1
        views[view.id] = view
        send(["view": view.id])
        return
    }
    guard let viewId = request["view"] as? Int, let view = views[viewId] else {
        send(["error": "no view \(request["view"] ?? "")"])
        return
    }
    switch op {
    case "addScript":
        view.addScript(text("script")) { send() }
    case "loadHtml":
        view.loadHtml(url: text("url"), html: text("html"), block: (request["block"] as? Bool) ?? false)
        send()
    case "navigate":
        view.navigate(text("url"))
        send()
    case "eval":
        view.web.evaluateJavaScript(text("script")) { result, error in
            send(["result": error == nil ? jsonText(result) : "null"])
        }
    case "userAgent":
        view.web.customUserAgent = text("ua")
        send()
    case "destroy":
        views[viewId] = nil
        view.close()
        send()
    default:
        send(["error": "unknown op \(op)"])
    }
}

// MARK: - Start

signal(SIGPIPE, SIG_IGN)
let app = NSApplication.shared
app.setActivationPolicy(.accessory) // no Dock icon, no menu bar, never takes the focus
// Not to be napped by macOS while the app waits for its answers
let activity = ProcessInfo.processInfo.beginActivity(
    options: .userInitiatedAllowingIdleSystemSleep, reason: "YouTube's check runs in this helper's web views")

let reader = Thread {
    while let line = readLine(strippingNewline: true) {
        if line.isEmpty { continue }
        guard let data = line.data(using: .utf8),
              let request = (try? JSONSerialization.jsonObject(with: data, options: [])) as? [String: Any] else { continue }
        DispatchQueue.main.async { handle(request) }
    }
    DispatchQueue.main.async { NSApp.terminate(nil) } // the engine went away
}
reader.name = "stdin"
reader.start()

DispatchQueue.main.async {
    let webKit = Bundle(for: WKWebView.self).infoDictionary?["CFBundleVersion"] as? String ?? "?"
    let version = "\(webKit) (macOS \(ProcessInfo.processInfo.operatingSystemVersionString))"
    guard let store = WKContentRuleListStore.default() else {
        emit(["ev": "ready", "version": version])
        return
    }
    store.compileContentRuleList(forIdentifier: "redtv-block-network", encodedContentRuleList: blockRulesJson) { list, error in
        blockRules = list
        if let error = error { FileHandle.standardError.write("block rules: \(error)\n".data(using: .utf8)!) }
        emit(["ev": "ready", "version": version])
    }
}

app.run()
