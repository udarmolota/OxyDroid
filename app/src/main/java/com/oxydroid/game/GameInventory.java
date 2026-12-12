package com.oxydroid.game;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * What was actually imported into an instance, for report.txt: the top of the game folder, the
 * native plugins, every file named like the simulation library, and which simulation the launch
 * would use. A player's description of their copy ("I am on Linux") is often not what arrived: Steam
 * on Linux with Proton downloads the Windows build, a zip tool can drop a folder, a GOG copy has its
 * own layout. The list answers that without a round trip.
 */
public final class GameInventory {
    private static final int MAX_ROOT = 60;
    private static final int MAX_PLUGINS = 60;
    private static final int MAX_FOUND = 20;
    /** Files looked at in the whole-folder search; the game has a few thousand, mods can add more. */
    private static final int MAX_VISITED = 50000;

    private GameInventory() {}

    /**
     * Which simulation library a launch would run: "native (macOS SimDLL ...)", "emulated (Linux
     * libSimDLL.so ...)" or "MISSING (...)". Same order as NativeEngine.prepare (without its
     * OXYDROID_SIMDLL=x86 test switch, which instance-settings.txt shows in "extra env").
     */
    public static String simulation(File gameDir, File dataDir) {
        File mac = NativeEngine.macSimDll(gameDir);
        File linux = NativeEngine.linuxSimDll(dataDir);
        if (mac.isFile()) return "native (macOS SimDLL, " + size(mac.length()) + ")";
        if (linux.isFile()) return "emulated (Linux libSimDLL.so under box64, " + size(linux.length()) + ")";
        return "MISSING (no macos/SimDLL, no " + dataDir.getName() + "/Plugins/x86_64/libSimDLL.so)";
    }

    /** Windows-only files of the game: their presence means a Windows copy, or one mixed in. */
    public static boolean hasWindowsFiles(File gameDir, File dataDir) {
        return new File(gameDir, "OxygenNotIncluded.exe").isFile()
                || new File(gameDir, "UnityPlayer.dll").isFile()
                || new File(dataDir, "Plugins/x86_64/SimDLL.dll").isFile()
                || new File(dataDir, "Plugins/SimDLL.dll").isFile();
    }

    /** The "Game files" block of report.txt. Never throws: a failing part says so in its line. */
    public static String describe(File gameDir, File dataDir) {
        StringBuilder sb = new StringBuilder("Game files (").append(gameDir.getName()).append("):\n");
        String pad = "           ";
        try {
            sb.append(pad).append("simulation: ").append(simulation(gameDir, dataDir)).append('\n');
            sb.append(pad).append("top of the game folder:\n");
            listDir(sb, gameDir, pad + "  ", MAX_ROOT);

            File plugins = new File(dataDir, "Plugins");
            sb.append(pad).append(dataDir.getName()).append("/Plugins (native libraries), recursively:\n");
            if (!plugins.isDirectory()) {
                sb.append(pad).append("  (absent)\n");
            } else {
                List<String> lines = new ArrayList<>();
                walk(plugins, plugins, lines, MAX_PLUGINS, null);
                if (lines.isEmpty()) sb.append(pad).append("  (empty)\n");
                for (String l : lines) sb.append(pad).append("  ").append(l).append('\n');
            }

            File managed = new File(dataDir, "Managed/Assembly-CSharp.dll");
            sb.append(pad).append("Managed/Assembly-CSharp.dll: ")
              .append(managed.isFile() ? size(managed.length()) : "(absent)").append('\n');
            File mono = new File(gameDir, "MonoBleedingEdge");
            sb.append(pad).append("MonoBleedingEdge: ").append(mono.isDirectory() ? "present" : "(absent)").append('\n');

            // Anywhere in the instance: a SimDLL in an unexpected place (another layout, a nested
            // copy) is exactly what the fixed paths above miss.
            List<String> found = new ArrayList<>();
            int visited = walk(gameDir, gameDir, found, MAX_FOUND, "simdll");
            sb.append(pad).append("files named like SimDLL anywhere in the instance")
              .append(visited >= MAX_VISITED ? " (search stopped after " + MAX_VISITED + " files)" : "")
              .append(":\n");
            if (found.isEmpty()) sb.append(pad).append("  (none)\n");
            for (String l : found) sb.append(pad).append("  ").append(l).append('\n');
        } catch (Throwable t) {
            sb.append(pad).append("listing failed: ").append(t).append('\n');
        }
        return sb.toString();
    }

    /** One directory's entries, directories first, then files with sizes. */
    private static void listDir(StringBuilder sb, File dir, String pad, int max) {
        File[] entries = dir.listFiles();
        if (entries == null) {
            sb.append(pad).append("(cannot list)\n");
            return;
        }
        Arrays.sort(entries, (a, b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            return a.getName().compareToIgnoreCase(b.getName());
        });
        int n = 0;
        for (File f : entries) {
            if (n++ >= max) {
                sb.append(pad).append("... ").append(entries.length - max).append(" more\n");
                break;
            }
            sb.append(pad).append(f.getName()).append(f.isDirectory() ? "/" : "  " + size(f.length())).append('\n');
        }
    }

    /**
     * Files under {@code dir} as "relative/path  size" lines, at most {@code max}; with {@code nameHas}
     * only those whose name contains it (case-insensitive). Returns the number of entries visited.
     */
    private static int walk(File base, File dir, List<String> out, int max, String nameHas) {
        ArrayDeque<File> todo = new ArrayDeque<>();
        todo.add(dir);
        int visited = 0;
        String basePath = base.getAbsolutePath();
        while (!todo.isEmpty() && out.size() < max && visited < MAX_VISITED) {
            File d = todo.poll();
            File[] entries = d.listFiles();
            if (entries == null) continue;
            Arrays.sort(entries, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            for (File f : entries) {
                visited++;
                boolean match = nameHas == null
                        || f.getName().toLowerCase(Locale.ROOT).contains(nameHas);
                if (f.isDirectory()) {
                    todo.add(f);
                    // A bundle directory (SimDLL.bundle) is a match too.
                    if (nameHas != null && match && out.size() < max)
                        out.add(relative(basePath, f) + "/");
                } else if (match && out.size() < max) {
                    out.add(relative(basePath, f) + "  " + size(f.length()));
                }
            }
        }
        return visited;
    }

    private static String relative(String basePath, File f) {
        String p = f.getAbsolutePath();
        return p.startsWith(basePath + File.separator) ? p.substring(basePath.length() + 1) : p;
    }

    private static String size(long bytes) {
        if (bytes >= 1024 * 1024) return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
        if (bytes >= 1024) return (bytes / 1024) + " KB";
        return bytes + " B";
    }
}
