package windows.webview;

import android.content.Context;
import android.util.Log;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * The web view helper: one process hosting genuine web views, driven with JSON lines over its stdin/stdout.
 * <ul>
 * <li>Windows: SmartTubeWebView2Host.exe (webview2-host/), Microsoft Edge WebView2. Profile: {@code <home>/webview2}.</li>
 * <li>macOS: RedTVWebKitHost (webkit-host/main.swift), WKWebView (Safari's engine), same protocol.</li>
 * </ul>
 */
public final class WebView2Host {
    private static final String TAG = "WebView2Host";
    private static final boolean MAC = windows.Platform.MAC;
    private static final String EXE = MAC ? "RedTVWebKitHost" : "SmartTubeWebView2Host.exe";
    /** The helper's folder in the app's resources, and its profile folder in the data folder. */
    private static final String DIR = MAC ? "webkit" : "webview2";
    /** The page's way to post a message to the helper (WebView2's, or a WKWebView message handler named "redtv"). */
    public static final String POST = MAC ? "window.webkit.messageHandlers.redtv.postMessage" : "chrome.webview.postMessage";
    private static volatile WebView2Host instance;

    private final Process process;
    private final OutputStream stdin;
    private final AtomicInteger nextId = new AtomicInteger(1);
    private final Map<Integer, CompletableFuture<JsonObject>> pending = new ConcurrentHashMap<>();
    private final Map<Integer, Consumer<JsonObject>> viewListeners = new ConcurrentHashMap<>();
    private final CompletableFuture<String> ready = new CompletableFuture<>();

    /** The helper, or null when it isn't installed or turned off with -Dsmarttube.webview=edge. */
    public static File findExe() {
        if ("edge".equalsIgnoreCase(System.getProperty("smarttube.webview"))) return null;
        String explicit = System.getProperty("smarttube.webview2.host");
        if (explicit != null) return new File(explicit).isFile() ? new File(explicit) : null;
        // Shipped with the installed app (its resources folder)
        String resources = System.getProperty("compose.application.resources.dir");
        if (resources != null) {
            File shipped = new File(resources, DIR + "/" + EXE);
            if (shipped.isFile()) return shipped;
        }
        String[] relative = MAC ? new String[] {
                "app/build/webkit-host/" + EXE,                                 // development build (gradlew :app:buildWebKitHost)
        } : new String[] {
                "webview2/" + EXE,                                              // packaged next to the app
                "webview2-host/bin/Release/net10.0-windows/" + EXE,             // development build
        };
        for (File dir = new File(System.getProperty("user.dir")).getAbsoluteFile(); dir != null; dir = dir.getParentFile()) {
            for (String r : relative) {
                File f = new File(dir, r);
                if (f.isFile()) return f;
            }
        }
        return null;
    }

    public static WebView2Host get() throws IOException {
        WebView2Host h = instance;
        if (h != null && h.process.isAlive()) return h;
        synchronized (WebView2Host.class) {
            if (instance == null || !instance.process.isAlive()) {
                File exe = findExe();
                if (exe == null) throw new IOException(EXE + " not found");
                instance = new WebView2Host(exe);
            }
            return instance;
        }
    }

    private WebView2Host(File exe) throws IOException {
        File userData = new File(Context.homeDir(), DIR);
        process = new ProcessBuilder(exe.getAbsolutePath(), "--user-data", userData.getAbsolutePath())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        stdin = process.getOutputStream();
        Thread reader = new Thread(this::readLoop, "WebView2Host");
        reader.setDaemon(true);
        reader.start();
        Runtime.getRuntime().addShutdownHook(new Thread(process::destroy));
        try {
            String version = ready.get(30, TimeUnit.SECONDS);
            Log.i(TAG, (MAC ? "WebKit " : "WebView2 runtime ") + version);
        } catch (Exception e) {
            process.destroy();
            throw new IOException(EXE + " didn't start: " + e.getMessage(), e);
        }
    }

    private void readLoop() {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                JsonObject msg;
                try {
                    msg = JsonParser.parseString(line).getAsJsonObject();
                } catch (RuntimeException e) {
                    continue;
                }
                if (msg.has("re")) {
                    CompletableFuture<JsonObject> f = pending.remove(msg.get("re").getAsInt());
                    if (f != null) {
                        if (msg.has("error")) f.completeExceptionally(new IOException(msg.get("error").getAsString()));
                        else f.complete(msg);
                    }
                } else if (msg.has("ev")) {
                    String ev = msg.get("ev").getAsString();
                    if ("ready".equals(ev)) ready.complete(msg.get("version").getAsString());
                    else if ("fatal".equals(ev)) ready.completeExceptionally(new IOException(msg.get("error").getAsString()));
                    else if (msg.has("view")) {
                        Consumer<JsonObject> l = viewListeners.get(msg.get("view").getAsInt());
                        if (l != null) l.accept(msg);
                    }
                }
            }
        } catch (IOException ignored) {
        }
        IOException gone = new IOException(EXE + " exited");
        ready.completeExceptionally(gone);
        pending.values().forEach(f -> f.completeExceptionally(gone));
        pending.clear();
        for (Consumer<JsonObject> l : viewListeners.values()) {
            JsonObject crash = new JsonObject();
            crash.addProperty("ev", "crashed");
            crash.addProperty("kind", "HostExited");
            l.accept(crash);
        }
    }

    public CompletableFuture<JsonObject> send(String op, JsonObject params) {
        int id = nextId.getAndIncrement();
        JsonObject req = params == null ? new JsonObject() : params.deepCopy();
        req.addProperty("id", id);
        req.addProperty("op", op);
        CompletableFuture<JsonObject> f = new CompletableFuture<>();
        pending.put(id, f);
        byte[] line = (req + "\n").getBytes(StandardCharsets.UTF_8);
        try {
            synchronized (stdin) {
                stdin.write(line);
                stdin.flush();
            }
        } catch (IOException e) {
            pending.remove(id);
            f.completeExceptionally(e);
        }
        return f;
    }

    /** Creates a view and routes its events to the listener. */
    public int createView(Consumer<JsonObject> listener) {
        try {
            int view = send("create", null).get(30, TimeUnit.SECONDS).get("view").getAsInt();
            viewListeners.put(view, listener);
            return view;
        } catch (Exception e) {
            throw new IllegalStateException("WebView2 view creation failed: " + e.getMessage(), e);
        }
    }

    public void removeView(int view) {
        viewListeners.remove(view);
    }
}
