package android.webkit;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import windows.cdp.CdpBackend;
import windows.webview.WebView2Backend;
import windows.webview.WebView2Host;
import windows.webview.WebViewBackend;

/**
 * Android's WebView on the desktop. Windows: backed by a genuine embedded Microsoft Edge WebView2 when the
 * SmartTubeWebView2Host helper is available, otherwise by a tab of a hidden headless Edge. macOS: a genuine
 * WKWebView in the RedTVWebKitHost helper (there is no fallback: YouTube doesn't trust headless browsers).
 * Covers what SmartTube's BotGuard/PoToken generators use: loadDataWithBaseURL, evaluateJavascript,
 * addJavascriptInterface, console errors and renderer crashes.
 */
public class WebView {
    private static final String TAG = "WebView";
    private static volatile boolean loggedBackend;
    /** @JavascriptInterface methods run off the main thread, as on Android ("JavaBridge" thread). */
    private static final ExecutorService JAVA_BRIDGE = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "JavaBridge");
        t.setDaemon(true);
        return t;
    });

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final WebSettings settings = new WebSettings(this);
    private final Map<String, Object> jsInterfaces = new ConcurrentHashMap<>();
    private final WebViewBackend backend;
    private volatile WebChromeClient chromeClient;
    private volatile WebViewClient viewClient;
    private volatile String currentUrl;
    private volatile boolean destroyed;

    public WebView(Context context) {
        WebViewBackend.Listener listener = new WebViewBackend.Listener() {
            @Override public void onBridge(String payload) { WebView.this.onBridge(payload); }
            @Override public void onConsole(ConsoleMessage message) { deliverConsole(message); }
            @Override public void onLoaded() { onPageLoaded(); }
            @Override public void onCrashed() { onRendererCrashed(); }
        };
        try {
            WebViewBackend b = null;
            if (WebView2Host.findExe() != null) {
                try {
                    b = new WebView2Backend(listener);
                } catch (IOException | RuntimeException e) {
                    if (windows.Platform.MAC) throw new IOException("the WebKit helper didn't start: " + e.getMessage(), e);
                    Log.w(TAG, "WebView2 unavailable, using headless Edge: " + e.getMessage());
                }
            } else if (windows.Platform.MAC) {
                throw new IOException("the WebKit helper (RedTVWebKitHost) is missing");
            }
            backend = b != null ? b : new CdpBackend(listener);
        } catch (IOException e) {
            throw new IllegalStateException("WebView unavailable: " + e.getMessage(), e);
        }
        if (!loggedBackend) {
            loggedBackend = true;
            Log.i(TAG, "Using " + (backend instanceof WebView2Backend
                    ? (windows.Platform.MAC ? "WebKit (WKWebView)" : "Microsoft Edge WebView2") : "headless Edge (DevTools)"));
        }
    }

    public WebSettings getSettings() { return settings; }
    public void setWebChromeClient(WebChromeClient client) { chromeClient = client; }
    public WebChromeClient getWebChromeClient() { return chromeClient; }
    public void setWebViewClient(WebViewClient client) { viewClient = client; }
    public WebViewClient getWebViewClient() { return viewClient; }

    void applyUserAgent(String ua) {
        if (ua != null && !destroyed) backend.setUserAgent(ua);
    }

    public void addJavascriptInterface(Object object, String name) {
        jsInterfaces.put(name, object);
        if (!destroyed) backend.addScript(interfaceScript(object, name));
    }

    public void removeJavascriptInterface(String name) { jsInterfaces.remove(name); }

    private String interfaceScript(Object object, String name) {
        StringBuilder sb = new StringBuilder("(function(){var o={};");
        for (Method m : object.getClass().getMethods()) {
            if (!m.isAnnotationPresent(JavascriptInterface.class)) continue;
            String payload = "JSON.stringify({o:'" + name + "',m:'" + m.getName() + "',a:Array.prototype.slice.call(arguments)})";
            sb.append("o['").append(m.getName()).append("']=function(){").append(backend.bridgeCall(payload)).append(";};");
        }
        sb.append("window['").append(name).append("']=o;})();");
        return sb.toString();
    }

    /** Loads the HTML as if it came from baseUrl (same origin, cookies, fetch rules). */
    public void loadDataWithBaseURL(String baseUrl, String data, String mimeType, String encoding, String historyUrl) {
        String url = baseUrl == null || baseUrl.isEmpty() ? "about:blank" : baseUrl;
        if (url.matches("https?://[^/]+")) url += "/";
        currentUrl = url;
        if (!destroyed) backend.loadHtml(url, data, settings.getBlockNetworkLoads());
    }

    public void loadData(String data, String mimeType, String encoding) {
        loadDataWithBaseURL("about:blank", data, mimeType, encoding, null);
    }

    public void loadUrl(String url) {
        if (url.startsWith("javascript:")) { evaluateJavascript(url.substring("javascript:".length()), null); return; }
        currentUrl = url;
        if (!destroyed) backend.navigate(url);
    }

    public void evaluateJavascript(String script, ValueCallback<String> resultCallback) {
        if (destroyed) return;
        backend.evaluate(script).whenComplete((json, err) -> {
            if (resultCallback == null) return;
            String result = json == null ? "null" : json;
            mainHandler.post(() -> resultCallback.onReceiveValue(result));
        });
    }

    private void onPageLoaded() {
        WebViewClient c = viewClient;
        if (c != null) mainHandler.post(() -> c.onPageFinished(this, currentUrl));
    }

    private void onBridge(String payload) {
        JsonObject call = JsonParser.parseString(payload).getAsJsonObject();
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

    private void deliverConsole(ConsoleMessage message) {
        Log.d(TAG, "console: " + message.message());
        WebChromeClient c = chromeClient;
        if (c != null) mainHandler.post(() -> c.onConsoleMessage(message));
    }

    private void onRendererCrashed() {
        Log.e(TAG, "WebView renderer crashed");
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
        backend.destroy();
    }
}
