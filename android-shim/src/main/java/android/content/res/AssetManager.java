package android.content.res;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URL;
import java.util.Enumeration;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/** Android "assets" are bundled as classpath resources on Windows. */
public final class AssetManager {
    public static final int ACCESS_STREAMING = 2;

    public InputStream open(String fileName) throws IOException {
        InputStream in = AssetManager.class.getClassLoader().getResourceAsStream(strip(fileName));
        if (in == null) throw new FileNotFoundException(fileName);
        return in;
    }

    public InputStream open(String fileName, int accessMode) throws IOException { return open(fileName); }

    public String[] list(String path) throws IOException {
        String dir = strip(path);
        TreeSet<String> names = new TreeSet<>();
        Enumeration<URL> urls = AssetManager.class.getClassLoader().getResources(dir.isEmpty() ? "" : dir + "/");
        while (urls.hasMoreElements()) {
            URL url = urls.nextElement();
            if ("file".equals(url.getProtocol())) {
                String[] files = new File(url.getPath().replace("%20", " ")).list();
                if (files != null) for (String f : files) names.add(f);
            } else if ("jar".equals(url.getProtocol())) {
                JarFile jar = ((JarURLConnection) url.openConnection()).getJarFile();
                String prefix = dir.isEmpty() ? "" : dir + "/";
                for (Enumeration<JarEntry> e = jar.entries(); e.hasMoreElements(); ) {
                    String n = e.nextElement().getName();
                    if (n.startsWith(prefix) && n.length() > prefix.length()) {
                        String rest = n.substring(prefix.length());
                        int slash = rest.indexOf('/');
                        names.add(slash < 0 ? rest : rest.substring(0, slash));
                    }
                }
            }
        }
        return names.toArray(new String[0]);
    }

    private static String strip(String p) {
        while (p.startsWith("/")) p = p.substring(1);
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        return p;
    }
}
