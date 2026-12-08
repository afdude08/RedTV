package windows.cdp;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * One hidden (headless) Microsoft Edge for the whole app, driven over the Chrome DevTools Protocol.
 * It stands in for Android's System WebView: each {@link android.webkit.WebView} is a tab of it.
 * Edge ships with every Windows 10/11 PC; Chrome is used if Edge isn't found.
 */
public final class EdgeBrowser {
    private static final String TAG = "EdgeBrowser";
    private static EdgeBrowser sInstance;

    private final Process process;
    private final WebSocket socket;
    private final AtomicInteger nextId = new AtomicInteger(1);
    private final Map<Integer, CompletableFuture<JsonObject>> pending = new ConcurrentHashMap<>();
    private final Map<String, Consumer<JsonObject>> sessionListeners = new ConcurrentHashMap<>();

    public static synchronized EdgeBrowser get() throws IOException {
        if (sInstance == null || !sInstance.process.isAlive()) {
            sInstance = new EdgeBrowser();
        }
        return sInstance;
    }

    public static boolean isAvailable() { return findBrowser() != null; }

    private EdgeBrowser() throws IOException {
        File exe = findBrowser();
        if (exe == null) throw new IOException("Microsoft Edge (or Chrome) not found");

        File profile = new File(android.content.Context.homeDir(), "webview");
        profile.mkdirs();
        File portFile = new File(profile, "DevToolsActivePort");
        portFile.delete();

        List<String> cmd = new ArrayList<>(List.of(exe.getAbsolutePath(),
                "--headless=new", "--remote-debugging-port=0", "--user-data-dir=" + profile.getAbsolutePath(),
                "--no-first-run", "--no-default-browser-check", "--disable-extensions", "--disable-gpu",
                "--mute-audio", "--disable-background-networking", "--disable-sync", "--disable-features=Translate",
                "about:blank"));
        process = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown, "edge-shutdown"));

        String wsPath = null;
        int port = -1;
        long deadline = System.currentTimeMillis() + 20_000;
        while (System.currentTimeMillis() < deadline && process.isAlive()) {
            if (portFile.exists()) {
                List<String> lines = Files.readAllLines(portFile.toPath(), StandardCharsets.UTF_8);
                if (lines.size() >= 2) { port = Integer.parseInt(lines.get(0).trim()); wsPath = lines.get(1).trim(); break; }
            }
            try { Thread.sleep(50); } catch (InterruptedException e) { throw new IOException(e); }
        }
        if (wsPath == null) { shutdown(); throw new IOException("Edge didn't start its DevTools endpoint"); }

        socket = HttpClient.newHttpClient().newWebSocketBuilder()
                .buildAsync(URI.create("ws://127.0.0.1:" + port + wsPath), new Listener())
                .orTimeout(10, TimeUnit.SECONDS).join();
        android.util.Log.d(TAG, "Started " + exe.getName() + " on port " + port);
    }

    private static File findBrowser() {
        String pf86 = System.getenv("ProgramFiles(x86)"), pf = System.getenv("ProgramFiles"), local = System.getenv("LOCALAPPDATA");
        String[] candidates = {
                pf86 + "\\Microsoft\\Edge\\Application\\msedge.exe",
                pf + "\\Microsoft\\Edge\\Application\\msedge.exe",
                pf + "\\Google\\Chrome\\Application\\chrome.exe",
                pf86 + "\\Google\\Chrome\\Application\\chrome.exe",
                local + "\\Google\\Chrome\\Application\\chrome.exe",
        };
        for (String c : candidates) {
            File f = new File(c);
            if (f.isFile()) return f;
        }
        return null;
    }

    /** Sends a command (to the browser when sessionId is null, else to that tab). */
    public CompletableFuture<JsonObject> send(String sessionId, String method, JsonObject params) {
        int id = nextId.getAndIncrement();
        JsonObject msg = new JsonObject();
        msg.addProperty("id", id);
        msg.addProperty("method", method);
        msg.add("params", params != null ? params : new JsonObject());
        if (sessionId != null) msg.addProperty("sessionId", sessionId);
        CompletableFuture<JsonObject> f = new CompletableFuture<>();
        pending.put(id, f);
        synchronized (socket) {
            socket.sendText(msg.toString(), true).join();
        }
        return f;
    }

    public JsonObject call(String sessionId, String method, JsonObject params) {
        return send(sessionId, method, params).orTimeout(30, TimeUnit.SECONDS).join();
    }

    /** Opens a new tab and attaches to it; events of the tab go to the listener. */
    public String[] newTab(Consumer<JsonObject> listener) {
        JsonObject p = new JsonObject();
        p.addProperty("url", "about:blank");
        String targetId = call(null, "Target.createTarget", p).get("targetId").getAsString();
        JsonObject a = new JsonObject();
        a.addProperty("targetId", targetId);
        a.addProperty("flatten", true);
        String sessionId = call(null, "Target.attachToTarget", a).get("sessionId").getAsString();
        sessionListeners.put(sessionId, listener);
        return new String[]{targetId, sessionId};
    }

    public void closeTab(String targetId, String sessionId) {
        sessionListeners.remove(sessionId);
        JsonObject p = new JsonObject();
        p.addProperty("targetId", targetId);
        send(null, "Target.closeTarget", p);
    }

    private void onMessage(String text) {
        JsonObject msg = JsonParser.parseString(text).getAsJsonObject();
        if (msg.has("id")) {
            CompletableFuture<JsonObject> f = pending.remove(msg.get("id").getAsInt());
            if (f == null) return;
            if (msg.has("error")) f.completeExceptionally(new IOException(msg.get("error").toString()));
            else f.complete(msg.has("result") ? msg.getAsJsonObject("result") : new JsonObject());
        } else if (msg.has("sessionId")) {
            Consumer<JsonObject> l = sessionListeners.get(msg.get("sessionId").getAsString());
            if (l != null) l.accept(msg);
        }
    }

    private void shutdown() {
        if (process == null) return;
        process.descendants().forEach(ProcessHandle::destroy);
        process.destroy();
    }

    private final class Listener implements WebSocket.Listener {
        private final StringBuilder buffer = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                String text = buffer.toString();
                buffer.setLength(0);
                try {
                    onMessage(text);
                } catch (RuntimeException e) {
                    android.util.Log.e(TAG, "Bad DevTools message: " + e.getMessage());
                }
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            android.util.Log.e(TAG, "DevTools connection error: " + error.getMessage());
            pending.values().forEach(f -> f.completeExceptionally(error));
            pending.clear();
        }
    }
}
