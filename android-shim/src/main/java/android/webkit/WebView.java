package android.webkit;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import windows.cdp.EdgeBrowser;

/**
 * Android's WebView on Windows: a tab of a hidden Microsoft Edge (see {@link EdgeBrowser}).
 * Covers what SmartTube's BotGuard/PoToken generators use: loadDataWithBaseURL, evaluateJavascript,
 * addJavascriptInterface, console messages and renderer crashes.
 */
public class WebView {
    private static final String TAG = "WebView";
    private static final String BRIDGE = "__smarttubeBridge";
    private static final Gson GSON = new Gson();
    /** @JavascriptInterface methods run off the main thread, as on Android ("JavaBridge" thread). */
    private static final ExecutorService JAVA_BRIDGE = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "JavaBridge");
        t.setDaemon(true);
        return t;
    });

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final WebSettings settings = new WebSettings(this);
    private final Map<String, Object> jsInterfaces = new ConcurrentHashMap<>();
    private final EdgeBrowser browser;
    private final String targetId;
    private final String sessionId;
    private volatile WebChromeClient chromeClient;
    private volatile WebViewClient viewClient;
    private volatile String pendingUrl;
    private volatile String pendingHtml;
    private volatile boolean destroyed;

    public WebView(Context context) {
        try {
            browser = EdgeBrowser.get();
        } catch (java.io.IOException e) {
            throw new IllegalStateException("WebView unavailable: " + e.getMessage(), e);
        }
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

    public WebSettings getSettings() { return settings; }
    public void setWebChromeClient(WebChromeClient client) { chromeClient = client; }
    public WebChromeClient getWebChromeClient() { return chromeClient; }
    public void setWebViewClient(WebViewClient client) { viewClient = client; }
    public WebViewClient getWebViewClient() { return viewClient; }

    void applyUserAgent(String ua) {
        if (ua == null || destroyed) return;
        JsonObject p = new JsonObject();
        p.addProperty("userAgent", ua);
        browser.send(sessionId, "Emulation.setUserAgentOverride", p);
    }

    public void addJavascriptInterface(Object object, String name) {
        jsInterfaces.put(name, object);
        String script = interfaceScript(object, name);
        JsonObject p = new JsonObject();
        p.addProperty("source", script);
        browser.send(sessionId, "Page.addScriptToEvaluateOnNewDocument", p);
        evaluate(script, null);
    }

    public void removeJavascriptInterface(String name) { jsInterfaces.remove(name); }

    private static String interfaceScript(Object object, String name) {
        StringBuilder sb = new StringBuilder("(function(){var o={};");
        for (Method m : object.getClass().getMethods()) {
            if (!m.isAnnotationPresent(JavascriptInterface.class)) continue;
            sb.append("o['").append(m.getName()).append("']=function(){")
              .append(BRIDGE).append("(JSON.stringify({o:'").append(name).append("',m:'").append(m.getName())
              .append("',a:Array.prototype.slice.call(arguments)}));};");
        }
        sb.append("window['").append(name).append("']=o;})();");
        return sb.toString();
    }

    /** Loads the HTML as if it came from baseUrl (same origin, cookies, fetch rules). */
    public void loadDataWithBaseURL(String baseUrl, String data, String mimeType, String encoding, String historyUrl) {
        String url = baseUrl == null || baseUrl.isEmpty() ? "about:blank" : baseUrl;
        if (url.matches("https?://[^/]+")) url += "/";
        pendingUrl = url;
        pendingHtml = data;
        navigate(url);
    }

    public void loadData(String data, String mimeType, String encoding) {
        loadDataWithBaseURL("about:blank", data, mimeType, encoding, null);
    }

    public void loadUrl(String url) {
        if (url.startsWith("javascript:")) { evaluate(url.substring("javascript:".length()), null); return; }
        pendingUrl = null;
        pendingHtml = null;
        navigate(url);
    }

    private void navigate(String url) {
        if (destroyed) return;
        JsonObject p = new JsonObject();
        p.addProperty("url", url);
        browser.send(sessionId, "Page.navigate", p);
    }

    public void evaluateJavascript(String script, ValueCallback<String> resultCallback) {
        evaluate(script, resultCallback);
    }

    private void evaluate(String script, ValueCallback<String> callback) {
        if (destroyed) return;
        JsonObject p = new JsonObject();
        p.addProperty("expression", script);
        p.addProperty("returnByValue", true);
        browser.send(sessionId, "Runtime.evaluate", p).whenComplete((res, err) -> {
            if (callback == null) return;
            String json = "null";
            if (res != null && res.has("result")) {
                JsonObject r = res.getAsJsonObject("result");
                JsonElement v = r.has("value") ? r.get("value") : JsonNull.INSTANCE;
                json = GSON.toJson(v);
            }
            String result = json;
            mainHandler.post(() -> callback.onReceiveValue(result));
        });
    }

    private void onEvent(JsonObject msg) {
        String method = msg.has("method") ? msg.get("method").getAsString() : "";
        JsonObject params = msg.has("params") ? msg.getAsJsonObject("params") : new JsonObject();
        switch (method) {
            case "Fetch.requestPaused": onRequestPaused(params); break;
            case "Runtime.bindingCalled": onBindingCalled(params); break;
            case "Runtime.consoleAPICalled": onConsole(params); break;
            case "Runtime.exceptionThrown": onException(params); break;
            case "Inspector.targetCrashed": onCrashed(); break;
            case "Page.loadEventFired": {
                WebViewClient c = viewClient;
                if (c != null) mainHandler.post(() -> c.onPageFinished(this, pendingUrl));
                break;
            }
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
        } else if (settings.getBlockNetworkLoads()) {
            p.addProperty("errorReason", "BlockedByClient");
            browser.send(sessionId, "Fetch.failRequest", p);
        } else {
            browser.send(sessionId, "Fetch.continueRequest", p);
        }
    }

    private void onBindingCalled(JsonObject params) {
        if (!BRIDGE.equals(params.get("name").getAsString())) return;
        JsonObject call = JsonParser.parseString(params.get("payload").getAsString()).getAsJsonObject();
        Object target = jsInterfaces.get(call.get("o").getAsString());
        if (target == null) return;
        String methodName = call.get("m").getAsString();
        JsonArray args = call.getAsJsonArray("a");
        JAVA_BRIDGE.execute(() -> invoke(target, methodName, args));
    }

    private static void invoke(Object target, String methodName, JsonArray args) {
        for (Method m : target.getClass().getMethods()) {
            if (!m.getName().equals(methodName) || !m.isAnnotationPresent(JavascriptInterface.class)) continue;
            Class<?>[] types = m.getParameterTypes();
            if (types.length != args.size()) continue;
            Object[] values = new Object[types.length];
            for (int i = 0; i < types.length; i++) values[i] = convert(args.get(i), types[i]);
            try {
                m.invoke(target, values);
            } catch (Exception e) {
                Log.e(TAG, "JS interface " + methodName + " failed: " + e);
            }
            return;
        }
        Log.w(TAG, "No JS interface method " + methodName + "/" + args.size());
    }

    private static Object convert(JsonElement v, Class<?> type) {
        boolean isNull = v == null || v.isJsonNull();
        if (type == String.class) return isNull ? null : v.isJsonPrimitive() ? v.getAsString() : v.toString();
        if (type == long.class || type == Long.class) return isNull ? 0L : (long) v.getAsDouble();
        if (type == int.class || type == Integer.class) return isNull ? 0 : (int) v.getAsDouble();
        if (type == double.class || type == Double.class) return isNull ? 0d : v.getAsDouble();
        if (type == float.class || type == Float.class) return isNull ? 0f : (float) v.getAsDouble();
        if (type == boolean.class || type == Boolean.class) return !isNull && v.getAsBoolean();
        return isNull ? null : v.toString();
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
        deliverConsole(new ConsoleMessage(text.toString(), "", 0, level));
    }

    private void onException(JsonObject params) {
        JsonObject d = params.getAsJsonObject("exceptionDetails");
        String text = d.has("text") ? d.get("text").getAsString() : "Uncaught";
        String desc = d.has("exception") && d.getAsJsonObject("exception").has("description")
                ? d.getAsJsonObject("exception").get("description").getAsString().split("\n")[0] : "";
        String source = d.has("url") ? d.get("url").getAsString() : "";
        int line = d.has("lineNumber") ? d.get("lineNumber").getAsInt() + 1 : 0;
        deliverConsole(new ConsoleMessage((text + " " + desc).trim(), source, line, ConsoleMessage.MessageLevel.ERROR));
    }

    private void deliverConsole(ConsoleMessage message) {
        Log.d(TAG, "console: " + message.message());
        WebChromeClient c = chromeClient;
        if (c != null) mainHandler.post(() -> c.onConsoleMessage(message));
    }

    private void onCrashed() {
        Log.e(TAG, "Edge tab crashed");
        WebViewClient c = viewClient;
        if (c != null) mainHandler.post(() -> c.onRenderProcessGone(this, new RenderProcessGoneDetail(true)));
    }

    public void clearHistory() { }
    public void clearCache(boolean includeDiskFiles) { }
    public void onPause() { }
    public void onResume() { }
    public void removeAllViews() { }
    public void stopLoading() { }

    public void destroy() {
        if (destroyed) return;
        destroyed = true;
        jsInterfaces.clear();
        browser.closeTab(targetId, sessionId);
    }
}
