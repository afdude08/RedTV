package android.net;

import java.io.File;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Lenient URI, enough for the engine (parsing YouTube/Google URLs). */
public class Uri {
    public static final Uri EMPTY = new Uri("");
    private final String str;
    private final java.net.URI uri;

    private Uri(String str) {
        this.str = str;
        java.net.URI u;
        try { u = new java.net.URI(str); } catch (Exception e) {
            try { u = new java.net.URI(str.replace(" ", "%20").replace("|", "%7C")); } catch (Exception e2) { u = null; }
        }
        this.uri = u;
    }

    public static Uri parse(String uriString) { return new Uri(uriString); }
    public static Uri fromFile(File file) { return new Uri(file.toURI().toString()); }
    public static String encode(String s) { return s == null ? null : URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20"); }
    public static String decode(String s) { return s == null ? null : URLDecoder.decode(s, StandardCharsets.UTF_8); }

    public String getScheme() { return uri != null ? uri.getScheme() : null; }
    public String getHost() { return uri != null ? uri.getHost() : null; }
    public int getPort() { return uri != null ? uri.getPort() : -1; }
    public String getPath() { return uri != null ? uri.getPath() : null; }
    public String getEncodedPath() { return uri != null ? uri.getRawPath() : null; }
    public String getQuery() { return uri != null ? uri.getQuery() : null; }
    public String getEncodedQuery() { return uri != null ? uri.getRawQuery() : null; }
    public String getFragment() { return uri != null ? uri.getFragment() : null; }
    public String getAuthority() { return uri != null ? uri.getAuthority() : null; }

    public List<String> getPathSegments() {
        String p = getPath();
        if (p == null) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        for (String s : p.split("/")) if (!s.isEmpty()) out.add(s);
        return out;
    }

    public String getLastPathSegment() {
        List<String> s = getPathSegments();
        return s.isEmpty() ? null : s.get(s.size() - 1);
    }

    public String getQueryParameter(String key) {
        List<String> all = getQueryParameters(key);
        return all.isEmpty() ? null : all.get(0);
    }

    public List<String> getQueryParameters(String key) {
        List<String> out = new ArrayList<>();
        String q = getEncodedQuery();
        if (q == null) return out;
        for (String pair : q.split("&")) {
            int i = pair.indexOf('=');
            String k = decode(i < 0 ? pair : pair.substring(0, i));
            if (k.equals(key)) out.add(i < 0 ? "" : decode(pair.substring(i + 1)));
        }
        return out;
    }

    public Set<String> getQueryParameterNames() {
        Set<String> out = new LinkedHashSet<>();
        String q = getEncodedQuery();
        if (q == null) return out;
        for (String pair : q.split("&")) {
            int i = pair.indexOf('=');
            out.add(decode(i < 0 ? pair : pair.substring(0, i)));
        }
        return out;
    }

    public boolean isAbsolute() { return getScheme() != null; }
    public boolean isRelative() { return !isAbsolute(); }

    public Builder buildUpon() { return new Builder(str); }

    @Override public String toString() { return str; }
    @Override public boolean equals(Object o) { return o instanceof Uri && ((Uri) o).str.equals(str); }
    @Override public int hashCode() { return str.hashCode(); }

    public static final class Builder {
        private final StringBuilder sb;
        public Builder() { sb = new StringBuilder(); }
        Builder(String base) { sb = new StringBuilder(base); }
        public Builder appendQueryParameter(String key, String value) {
            sb.append(sb.indexOf("?") < 0 ? '?' : '&').append(encode(key)).append('=').append(encode(value));
            return this;
        }
        public Builder appendPath(String segment) {
            if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '/') sb.append('/');
            sb.append(encode(segment));
            return this;
        }
        public Uri build() { return new Uri(sb.toString()); }
    }
}
