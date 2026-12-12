package com.oxydroid;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The "Diagnosis:" block at the top of report.txt: known failure signatures found in the logs the
 * report collects and in the state of the instance, each with one line saying what it means. Every
 * rule here is a case once worked out by hand from a player's report (the model is Zomdroid's
 * ReportDiagnosis). It only points: the logs are still in the zip, and no finding means "nothing
 * known", not "nothing wrong".
 *
 * <p>Free of Android so the rules can be tested on plain strings.
 */
public final class ReportDiagnosis {
    /** Only the end of each log is read: failures are at the end, and logs can be large. */
    private static final int TAIL_BYTES = 2 * 1024 * 1024;

    /** A signature in the logs and what it means. */
    private static final class Rule {
        final Pattern pattern;
        final String finding;
        Rule(String regex, String finding) {
            this.pattern = Pattern.compile(regex);
            this.finding = finding;
        }
    }

    private static final Rule[] LOG_RULES = {
            // 2026-12-06: the game's "Browse Save Files/Logs Folder" buttons call App.OpenWebURL with a
            // local path, which Android refuses with FileUriExposedException; the game shows its
            // error screen.
            new Rule("exposed beyond app through Intent\\.getData|FileUriExposedException",
                    "A \"Browse ... Folder\" button in the game was pressed: Android does not let the game open"
                            + " a folder, and the game shows its error screen. Nothing is broken; saves and mods"
                            + " are added through the launcher."),
            // 2026-11-26, Mali-G615 with PanVK: the driver renders but cannot import the gralloc buffers.
            new Rule("GetMemoryFdPropertiesKHR failed",
                    "The custom Vulkan driver cannot import the screen buffers (GetMemoryFdPropertiesKHR):"
                            + " no picture with it on this phone. Use the System driver."),
            new Rule("VK_ERROR_DEVICE_LOST",
                    "The Vulkan driver crashed (device lost): try the System driver, or another one."),
            new Rule("System\\.OutOfMemoryException",
                    "The game ran out of managed memory (System.OutOfMemoryException)."),
            new Rule("KleiMetrics: Exception",
                    "(harmless) KleiMetrics network warnings: Klei's statistics upload failed. Not a cause."),
    };

    /** Lines whose text is worth quoting: the first one of each kind is shown in the finding. */
    private static final Rule[] QUOTED_RULES = {
            new Rule("DllNotFoundException[^\\n]*",
                    "A native library the game asked for is missing: "),
            new Rule("EntryPointNotFoundException[^\\n]*",
                    "A native library lacks a function the game calls (wrong library version?): "),
    };

    /** "Failed to load mod Fast Track...disabling" in the game's log. */
    private static final Pattern MOD_FAILED = Pattern.compile("Failed to load mod (.+?)\\.\\.\\.disabling");
    /** Harmony's own line, which names the mod's namespace: "... Null method for PeterHan.FastTrack". */
    private static final Pattern HARMONY = Pattern.compile("HarmonyException: Patching exception[^\\n]*");

    /** The newest exit of the game's process, as LogExporter reads it from ApplicationExitInfo. */
    public static final class LastExit {
        /** ApplicationExitInfo reason as LogExporter names it: "SIGNALED", "CRASH_NATIVE", "LOW_MEMORY (LMK)"... */
        public final String reason;
        /** Signal or exit status (9 = SIGKILL). */
        public final int status;
        /** On screen (importance visible or better) when it ended. */
        public final boolean onScreen;
        public final long pssKb;
        public final String when;
        /** The system's description, e.g. a vendor memory cleaner's "[KILL PID] ZuiMemoryCleaner[...]". */
        public final String description;

        public LastExit(String when, String reason, int status, boolean onScreen, long pssKb, String description) {
            this.when = when;
            this.reason = reason;
            this.status = status;
            this.onScreen = onScreen;
            this.pssKb = pssKb;
            this.description = description;
        }
    }

    /** The instance's state that rules look at besides the logs; any field may be null. */
    public static final class State {
        /** GameInventory.simulation(): starts with "native", "emulated" or "MISSING". */
        public String simulation;
        /** Windows game files found in the instance (OxygenNotIncluded.exe, UnityPlayer.dll, SimDLL.dll). */
        public boolean windowsFiles;
        /** The APK's signer is not the release key (a repack from an APK site). */
        public String foreignSigner;
        public boolean adoptableStorage;
        /** The Unity version of game files older than GameInventory.MIN_GAME_VERSION; null if not. */
        public String oldGameUnity;
    }

    // Unity refusing the game's data: built with another Unity major version (an old game version).
    private static final Pattern WRONG_DATA_VERSION =
            Pattern.compile("Invalid serialized file version\\.[^\\n]*?Actual version: ([0-9]{4}\\.[0-9]+\\.[0-9]+[a-z][0-9]+)");

    private ReportDiagnosis() {}

    /** Findings for a report from the given logs (missing ones are skipped). */
    public static List<String> diagnose(State state, LastExit lastExit, List<File> logs) {
        StringBuilder text = new StringBuilder();
        for (File log : logs) {
            if (log == null || !log.isFile()) continue;
            try {
                text.append(tail(log)).append('\n');
            } catch (IOException ignored) {
                // An unreadable log just adds nothing.
            }
        }
        return diagnoseText(state, lastExit, text.toString());
    }

    /** {@link #diagnose} on text already read. Package-private for tests. */
    static List<String> diagnoseText(State state, LastExit lastExit, String text) {
        Set<String> findings = new LinkedHashSet<>();
        // An old game version first: everything after it (a kill on screen, no frame) follows from it.
        String oldUnity = state != null ? state.oldGameUnity : null;
        Matcher wrong = WRONG_DATA_VERSION.matcher(text);
        if (oldUnity == null && wrong.find()) oldUnity = wrong.group(1);
        boolean oldGame = oldUnity != null;
        if (oldGame) {
            findings.add("The game files are an old version of Oxygen Not Included, older than "
                    + com.oxydroid.game.GameInventory.MIN_GAME_VERSION + " (Unity " + oldUnity + "). OxyDroid runs "
                    + com.oxydroid.game.GameInventory.MIN_GAME_VERSION + " (March 2026) and newer: the player needs"
                    + " the current version (in Steam: no beta branch), imported again. Old copies from other"
                    + " sources stay too old.");
        }
        if (state != null) {
            if (state.simulation != null && state.simulation.startsWith("MISSING")) {
                findings.add("No simulation library in the game folder: neither the macOS SimDLL nor the Linux"
                        + " OxygenNotIncluded_Data/Plugins/x86_64/libSimDLL.so. The game cannot start."
                        + (state.windowsFiles ? " Windows game files are in the instance: Steam on Linux"
                            + " with Proton downloads the Windows version, which has neither." : "")
                        + " See \"Game files\" below.");
            } else if (state.windowsFiles) {
                findings.add("Windows game files are in the instance (a Windows copy mixed in?). See \"Game files\" below.");
            }
            if (state.foreignSigner != null)
                findings.add("This APK is not the GitHub release, it was re-signed by " + state.foreignSigner
                        + ": a repack, possibly changed.");
            if (state.adoptableStorage)
                findings.add("The app lives on an SD card used as internal storage: slower, and long paths.");
        }
        if (lastExit != null) {
            String reason = lastExit.reason == null ? "" : lastExit.reason;
            long pssMb = lastExit.pssKb / 1024;
            String desc = lastExit.description == null ? "" : lastExit.description;
            if (reason.startsWith("CRASH_NATIVE")) {
                findings.add("The game's last exit (" + lastExit.when + ") was a native crash, signal "
                        + lastExit.status + ": the game's log stops without an error. See native_engine.log.");
            } else if (reason.startsWith("ANR")) {
                findings.add("The game's last exit (" + lastExit.when + ") was a hang (ANR): its stack is in exit_info.txt.");
            } else if (reason.startsWith("LOW_MEMORY")
                    || (!oldGame && lastExit.onScreen && reason.startsWith("SIGNALED") && lastExit.status == 9)) {
                findings.add("Android killed the game while it was on screen (" + lastExit.when
                        + (pssMb > 0 ? ", " + pssMb + " MB in use" : "")
                        + "), almost always for memory: close other apps, lower the render scale.");
            } else if (!lastExit.onScreen && (lastExit.status == 9 || desc.contains("KILL"))) {
                findings.add("The game was ended in the background (" + lastExit.when + (desc.isEmpty() ? "" : ", " + desc)
                        + "): the player had left it. Not a crash.");
            }
        }
        Set<String> mods = new LinkedHashSet<>();
        Matcher m = MOD_FAILED.matcher(text);
        while (m.find()) mods.add(m.group(1).trim());
        if (!mods.isEmpty()) {
            findings.add("The game switched off mods that failed to load: " + String.join(", ", mods)
                    + ". Usually the mod does not fit this game version: update it.");
        } else {
            m = HARMONY.matcher(text);
            if (m.find())
                findings.add("A mod failed to patch the game: " + clip(m.group()) + ".");
        }
        for (Rule rule : LOG_RULES) {
            if (rule.pattern.matcher(text).find()) findings.add(rule.finding);
        }
        for (Rule rule : QUOTED_RULES) {
            Matcher q = rule.pattern.matcher(text);
            if (q.find()) findings.add(rule.finding + clip(q.group()));
        }
        return new ArrayList<>(findings);
    }

    /** The block for report.txt. */
    public static String format(List<String> findings) {
        if (findings.isEmpty()) return "Diagnosis: nothing known found\n";
        StringBuilder sb = new StringBuilder("Diagnosis:\n");
        for (String f : findings) sb.append("  - ").append(f).append('\n');
        return sb.toString();
    }

    private static String clip(String s) {
        s = s.trim();
        return s.length() > 200 ? s.substring(0, 200) + "..." : s;
    }

    private static String tail(File file) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
            long len = f.length();
            long start = Math.max(0, len - TAIL_BYTES);
            byte[] buf = new byte[(int) (len - start)];
            f.seek(start);
            f.readFully(buf);
            return new String(buf, StandardCharsets.UTF_8);
        }
    }
}
