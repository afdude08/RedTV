package windows.webview;

import android.webkit.ConsoleMessage;

import java.util.concurrent.CompletableFuture;

/** The browser behind one android.webkit.WebView: genuine WebView2 or (fallback) a headless Edge tab. */
public interface WebViewBackend {
    /** Callbacks from the page; called on backend threads. */
    interface Listener {
        /** A JS-interface call: JSON text {"o":object,"m":method,"a":[args]}. */
        void onBridge(String payload);
        void onConsole(ConsoleMessage message);
        void onLoaded();
        void onCrashed();
    }

    /** JS that hands the string expression {@code json} to {@link Listener#onBridge}. */
    String bridgeCall(String json);

    /** Runs the script now and at the start of every new document. */
    void addScript(String script);

    /** Serves html at url and navigates there; with block set, all other http(s) requests fail. */
    void loadHtml(String url, String html, boolean block);

    void navigate(String url);

    /** Evaluates the script; completes with the result as JSON text ("null" when there is none). */
    CompletableFuture<String> evaluate(String script);

    void setUserAgent(String userAgent);

    void destroy();
}
