package android.content;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** SharedPreferences stored in a .properties file (values prefixed with their type). */
final class FileSharedPreferences implements SharedPreferences {
    private static final Map<String, FileSharedPreferences> CACHE = new ConcurrentHashMap<>();
    private final File file;
    private final Map<String, Object> values = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<OnSharedPreferenceChangeListener> listeners = new CopyOnWriteArrayList<>();

    static FileSharedPreferences get(File file) {
        return CACHE.computeIfAbsent(file.getAbsolutePath(), k -> new FileSharedPreferences(file));
    }

    private FileSharedPreferences(File file) {
        this.file = file;
        load();
    }

    private void load() {
        if (!file.exists()) return;
        Properties p = new Properties();
        try (InputStreamReader r = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (IOException e) {
            return;
        }
        for (String k : p.stringPropertyNames()) {
            String v = p.getProperty(k);
            if (v.length() < 2) continue;
            String body = v.substring(2);
            switch (v.charAt(0)) {
                case 's': values.put(k, body); break;
                case 'i': values.put(k, Integer.parseInt(body)); break;
                case 'l': values.put(k, Long.parseLong(body)); break;
                case 'f': values.put(k, Float.parseFloat(body)); break;
                case 'b': values.put(k, Boolean.parseBoolean(body)); break;
                case 'S': {
                    Set<String> set = new HashSet<>();
                    for (String part : body.split("\u001F", -1)) if (!part.isEmpty()) set.add(part);
                    values.put(k, set);
                    break;
                }
                default: break;
            }
        }
    }

    private synchronized void save() {
        Properties p = new Properties();
        for (Map.Entry<String, Object> e : values.entrySet()) {
            Object v = e.getValue();
            String enc;
            if (v instanceof String) enc = "s:" + v;
            else if (v instanceof Integer) enc = "i:" + v;
            else if (v instanceof Long) enc = "l:" + v;
            else if (v instanceof Float) enc = "f:" + v;
            else if (v instanceof Boolean) enc = "b:" + v;
            else if (v instanceof Set) enc = "S:" + String.join("\u001F", (Set<String>) v);
            else continue;
            p.setProperty(e.getKey(), enc);
        }
        file.getParentFile().mkdirs();
        File tmp = new File(file.getPath() + ".tmp");
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            p.store(w, null);
        } catch (IOException e) {
            return;
        }
        file.delete();
        tmp.renameTo(file);
    }

    @Override public Map<String, ?> getAll() { return new HashMap<>(values); }
    @Override public String getString(String key, String def) { Object v = values.get(key); return v instanceof String ? (String) v : def; }
    @Override public Set<String> getStringSet(String key, Set<String> def) { Object v = values.get(key); return v instanceof Set ? new HashSet<>((Set<String>) v) : def; }
    @Override public int getInt(String key, int def) { Object v = values.get(key); return v instanceof Number ? ((Number) v).intValue() : def; }
    @Override public long getLong(String key, long def) { Object v = values.get(key); return v instanceof Number ? ((Number) v).longValue() : def; }
    @Override public float getFloat(String key, float def) { Object v = values.get(key); return v instanceof Number ? ((Number) v).floatValue() : def; }
    @Override public boolean getBoolean(String key, boolean def) { Object v = values.get(key); return v instanceof Boolean ? (Boolean) v : def; }
    @Override public boolean contains(String key) { return values.containsKey(key); }
    @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { listeners.add(l); }
    @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { listeners.remove(l); }

    @Override public Editor edit() {
        return new Editor() {
            private final Map<String, Object> changes = new HashMap<>();
            private final Set<String> removed = new HashSet<>();
            private boolean clear;
            private Editor put(String k, Object v) { if (v == null) return remove(k); changes.put(k, v); removed.remove(k); return this; }
            @Override public Editor putString(String k, String v) { return put(k, v); }
            @Override public Editor putStringSet(String k, Set<String> v) { return put(k, v == null ? null : new HashSet<>(v)); }
            @Override public Editor putInt(String k, int v) { return put(k, v); }
            @Override public Editor putLong(String k, long v) { return put(k, v); }
            @Override public Editor putFloat(String k, float v) { return put(k, v); }
            @Override public Editor putBoolean(String k, boolean v) { return put(k, v); }
            @Override public Editor remove(String k) { changes.remove(k); removed.add(k); return this; }
            @Override public Editor clear() { clear = true; return this; }
            @Override public boolean commit() {
                if (clear) values.clear();
                for (String k : removed) values.remove(k);
                values.putAll(changes);
                save();
                Set<String> keys = new HashSet<>(changes.keySet());
                keys.addAll(removed);
                for (OnSharedPreferenceChangeListener l : listeners) for (String k : keys) l.onSharedPreferenceChanged(FileSharedPreferences.this, k);
                return true;
            }
            @Override public void apply() { commit(); }
        };
    }
}
