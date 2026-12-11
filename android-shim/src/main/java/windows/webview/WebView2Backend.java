package windows.webview;

import android.util.Log;
import android.webkit.ConsoleMessage;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;

/**
 * A genuine embedded web view through {@link WebView2Host}: Microsoft Edge WebView2 on Windows, WKWebView on macOS.
 * It keeps its real identity: user-agent overrides (the generators ask for Fire TV or macOS) are ignored unless
 * -Dsmarttube.webview.userAgent=app.
 */
public final class WebView2Backend implements WebViewBackend {
    private static final String TAG = "WebView2";
    /** Reports uncaught errors as Android's console messages would ("Uncaught ..."), without DevTools. */
    private static final String ERROR_REPORTER =
            "(function(){if(window.__smarttubeErrors)return;window.__smarttubeErrors=1;" +
            "function post(m,s,l){try{" + WebView2Host.POST + "({t:'error',m:String(m),s:String(s||''),l:l|0});}catch(e){}}" +
            "addEventListener('error',function(e){var m=e.message||String(e.error);" +
            "post(m.indexOf('Uncaught')===0?m:'Uncaught '+m,e.filename,e.lineno);});" +
            "addEventListener('unhandledrejection',function(e){post('Uncaught (in promise) '+e.reason,'',0);});})();";

    private final WebView2Host host;
    private final Listener listener;
    private final int view;
    private volatile boolean destroyed;

    public WebView2Backend(Listener listener) throws IOException {
        this.listener = listener;
        host = WebView2Host.get();
        view = host.createView(this::onEvent);
        addScript(ERROR_REPORTER);
    }

    @Override
    public String bridgeCall(String json) {
        return WebView2Host.POST + "({t:'bridge',p:" + json + "})";
    }

    private JsonObject params() {
        JsonObject p = new JsonObject();
        p.addProperty("view", view);
        return p;
    }

    private void fireAndLog(String op, JsonObject p) {
        if (destroyed) return;
        host.send(op, p).whenComplete((r, e) -> {
            if (e != null && !destroyed) Log.w(TAG, op + " failed: " + e.getMessage());
        });
    }

    @Override
    public void addScript(String script) {
        JsonObject p = params();
        p.addProperty("script", script);
        fireAndLog("addScript", p);
    }

    @Override
    public void loadHtml(String url, String html, boolean block) {
        JsonObject p = params();
        p.addProperty("url", url);
        p.addProperty("html", html);
        p.addProperty("block", block);
        fireAndLog("loadHtml", p);
    }

    @Override
    public void navigate(String url) {
        JsonObject p = params();
        p.addProperty("url", url);
        fireAndLog("navigate", p);
    }

    @Override
    public CompletableFuture<String> evaluate(String script) {
        if (destroyed) return CompletableFuture.completedFuture("null");
        JsonObject p = params();
        p.addProperty("script", script);
        return host.send("eval", p).handle((r, e) -> {
            if (e != null || r == null || !r.has("result")) return "null";
            return r.get("result").getAsString();
        });
    }

    @Override
    public void setUserAgent(String userAgent) {
        if (!"app".equalsIgnoreCase(System.getProperty("smarttube.webview.userAgent"))) {
            Log.d(TAG, "Keeping the web view's own user agent (asked for: " + userAgent + ")");
            return;
        }
        JsonObject p = params();
        p.addProperty("ua", userAgent);
        fireAndLog("userAgent", p);
    }

    private void onEvent(JsonObject msg) {
        switch (msg.get("ev").getAsString()) {
            case "message": {
                JsonElement data = msg.get("data");
                if (data == null || !data.isJsonObject()) return;
                JsonObject d = data.getAsJsonObject();
                String t = d.has("t") ? d.get("t").getAsString() : "";
                if ("bridge".equals(t)) {
                    listener.onBridge(d.get("p").getAsString());
                } else if ("error".equals(t)) {
                    listener.onConsole(new ConsoleMessage(d.get("m").getAsString(), d.get("s").getAsString(),
                            d.get("l").getAsInt(), ConsoleMessage.MessageLevel.ERROR));
                }
                break;
            }
            case "loaded": listener.onLoaded(); break;
            case "crashed":
                Log.e(TAG, "Web view process failed: " + (msg.has("kind") ? msg.get("kind").getAsString() : "?"));
                if (!destroyed) listener.onCrashed();
                break;
            default: break;
        }
    }

    @Override
    public void destroy() {
        if (destroyed) return;
        destroyed = true;
        host.removeView(view);
        host.send("destroy", params());
    }
}
