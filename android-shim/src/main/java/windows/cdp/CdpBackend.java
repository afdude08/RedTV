package windows.cdp;

import android.webkit.ConsoleMessage;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;

import windows.webview.WebViewBackend;

/** Fallback backend: a tab of a hidden headless Edge driven over the DevTools protocol ({@link EdgeBrowser}). */
public final class CdpBackend implements WebViewBackend {
    private static final String BRIDGE = "__smarttubeBridge";
    private static final Gson GSON = new Gson();

    private final Listener listener;
    private final EdgeBrowser browser;
    private final String targetId;
    private final String sessionId;
    private volatile String pendingUrl;
    private volatile String pendingHtml;
    private volatile boolean blockNetwork;
    private volatile boolean destroyed;

    public CdpBackend(Listener listener) throws IOException {
        this.listener = listener;
        browser = EdgeBrowser.get();
        String[] ids = browser.newTab(this::onEvent);
        targetId = ids[0];
        sessionId = ids[1];
        browser.call(sessionId, "Runtime.enable", null);
        browser.call(sessionId, "Page.enable", null);
        browser.call(sessionId, "Inspector.enable", null);
        JsonObject bind = new JsonObject();
        bind.addProperty("name", BRIDGE);
        browser.call(sessionId, "Runtime.addBinding", bind);
        JsonObject fetch = new JsonObject();
        JsonArray patterns = new JsonArray();
        JsonObject all = new JsonObject();
        all.addProperty("urlPattern", "*");
        all.addProperty("requestStage", "Request");
        patterns.add(all);
        fetch.add("patterns", patterns);
        browser.call(sessionId, "Fetch.enable", fetch);
    }

    @Override
    public String bridgeCall(String json) {
        return BRIDGE + "(" + json + ")";
    }

    @Override
    public void addScript(String script) {
        if (destroyed) return;
        JsonObject p = new JsonObject();
        p.addProperty("source", script);
        browser.send(sessionId, "Page.addScriptToEvaluateOnNewDocument", p);
        evaluate(script);
    }

    @Override
    public void loadHtml(String url, String html, boolean block) {
        pendingUrl = url;
        pendingHtml = html;
        blockNetwork = block;
        navigateTo(url);
    }

    @Override
    public void navigate(String url) {
        pendingUrl = null;
        pendingHtml = null;
        navigateTo(url);
    }

    private void navigateTo(String url) {
        if (destroyed) return;
        JsonObject p = new JsonObject();
        p.addProperty("url", url);
        browser.send(sessionId, "Page.navigate", p);
    }

    @Override
    public CompletableFuture<String> evaluate(String script) {
        if (destroyed) return CompletableFuture.completedFuture("null");
        JsonObject p = new JsonObject();
        p.addProperty("expression", script);
        p.addProperty("returnByValue", true);
        return browser.send(sessionId, "Runtime.evaluate", p).handle((res, err) -> {
            if (res == null || !res.has("result")) return "null";
            JsonObject r = res.getAsJsonObject("result");
            JsonElement v = r.has("value") ? r.get("value") : JsonNull.INSTANCE;
            return GSON.toJson(v);
        });
    }

    @Override
    public void setUserAgent(String userAgent) {
        if (userAgent == null || destroyed) return;
        JsonObject p = new JsonObject();
        p.addProperty("userAgent", userAgent);
        browser.send(sessionId, "Emulation.setUserAgentOverride", p);
    }

    private void onEvent(JsonObject msg) {
        String method = msg.has("method") ? msg.get("method").getAsString() : "";
        JsonObject params = msg.has("params") ? msg.getAsJsonObject("params") : new JsonObject();
        switch (method) {
            case "Fetch.requestPaused": onRequestPaused(params); break;
            case "Runtime.bindingCalled":
                if (BRIDGE.equals(params.get("name").getAsString())) listener.onBridge(params.get("payload").getAsString());
                break;
            case "Runtime.consoleAPICalled": onConsole(params); break;
            case "Runtime.exceptionThrown": onException(params); break;
            case "Inspector.targetCrashed": listener.onCrashed(); break;
            case "Page.loadEventFired": listener.onLoaded(); break;
            default: break;
        }
    }

    private void onRequestPaused(JsonObject params) {
        String requestId = params.get("requestId").getAsString();
        String url = params.getAsJsonObject("request").get("url").getAsString();
        JsonObject p = new JsonObject();
        p.addProperty("requestId", requestId);
        String html = pendingHtml;
        if (html != null && url.equals(pendingUrl)) {
            p.addProperty("responseCode", 200);
            JsonArray headers = new JsonArray();
            JsonObject ct = new JsonObject();
            ct.addProperty("name", "Content-Type");
            ct.addProperty("value", "text/html; charset=utf-8");
            headers.add(ct);
            p.add("responseHeaders", headers);
            p.addProperty("body", Base64.getEncoder().encodeToString(html.getBytes(StandardCharsets.UTF_8)));
            browser.send(sessionId, "Fetch.fulfillRequest", p);
        } else if (blockNetwork) {
            p.addProperty("errorReason", "BlockedByClient");
            browser.send(sessionId, "Fetch.failRequest", p);
        } else {
            browser.send(sessionId, "Fetch.continueRequest", p);
        }
    }

    private void onConsole(JsonObject params) {
        StringBuilder text = new StringBuilder();
        for (JsonElement a : params.getAsJsonArray("args")) {
            JsonObject arg = a.getAsJsonObject();
            if (text.length() > 0) text.append(' ');
            if (arg.has("value")) text.append(arg.get("value").isJsonPrimitive() ? arg.get("value").getAsString() : arg.get("value").toString());
            else if (arg.has("description")) text.append(arg.get("description").getAsString());
        }
        String type = params.get("type").getAsString();
        ConsoleMessage.MessageLevel level = "error".equals(type) ? ConsoleMessage.MessageLevel.ERROR
                : "warning".equals(type) ? ConsoleMessage.MessageLevel.WARNING : ConsoleMessage.MessageLevel.LOG;
        listener.onConsole(new ConsoleMessage(text.toString(), "", 0, level));
    }

    private void onException(JsonObject params) {
        JsonObject d = params.getAsJsonObject("exceptionDetails");
        String text = d.has("text") ? d.get("text").getAsString() : "Uncaught";
        String desc = d.has("exception") && d.getAsJsonObject("exception").has("description")
                ? d.getAsJsonObject("exception").get("description").getAsString().split("\n")[0] : "";
        String source = d.has("url") ? d.get("url").getAsString() : "";
        int line = d.has("lineNumber") ? d.get("lineNumber").getAsInt() + 1 : 0;
        listener.onConsole(new ConsoleMessage((text + " " + desc).trim(), source, line, ConsoleMessage.MessageLevel.ERROR));
    }

    @Override
    public void destroy() {
        if (destroyed) return;
        destroyed = true;
        browser.closeTab(targetId, sessionId);
    }
}
