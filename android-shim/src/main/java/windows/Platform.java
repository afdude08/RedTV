package windows;

/** Which desktop system this is, and the few facts about it that differ between Windows and macOS. */
public final class Platform {
    private Platform() {
    }

    private static final String OS = System.getProperty("os.name", "");
    public static final boolean WINDOWS = OS.startsWith("Windows");
    public static final boolean MAC = OS.startsWith("Mac");

    private static volatile String computerName;

    /** This computer's name as people know it (Windows: COMPUTERNAME; macOS: the name in Sharing settings), or null. */
    public static String computerName() {
        String name = computerName;
        if (name != null) return name.isEmpty() ? null : name;
        name = null;
        if (WINDOWS) {
            name = System.getenv("COMPUTERNAME");
        } else if (MAC) {
            try {
                Process p = new ProcessBuilder("scutil", "--get", "ComputerName").redirectErrorStream(true).start();
                String out = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
                if (p.waitFor() == 0) name = out;
            } catch (Exception ignored) {
                // fall back to the host name
            }
        }
        if (name == null || name.isEmpty()) {
            try {
                name = java.net.InetAddress.getLocalHost().getHostName();
                if (name.endsWith(".local")) name = name.substring(0, name.length() - ".local".length());
            } catch (Exception ignored) {
                name = null;
            }
        }
        computerName = name == null ? "" : name;
        return name == null || name.isEmpty() ? null : name;
    }
}
