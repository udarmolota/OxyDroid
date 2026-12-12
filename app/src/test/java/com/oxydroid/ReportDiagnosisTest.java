package com.oxydroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class ReportDiagnosisTest {

    private static boolean has(List<String> findings, String part) {
        for (String f : findings) if (f.contains(part)) return true;
        return false;
    }

    @Test
    public void nothingFound() {
        List<String> f = ReportDiagnosis.diagnoseText(null, null, "all quiet");
        assertTrue(f.isEmpty());
        assertEquals("Diagnosis: nothing known found\n", ReportDiagnosis.format(f));
    }

    @Test
    public void browseFolderButton() {
        String log = "android.os.FileUriExposedException: file:///data/user/0/com.oxydroid/files/instances/ONI/"
                + "unity3d/Klei/Oxygen%20Not%20Included/save_files exposed beyond app through Intent.getData()";
        assertTrue(has(ReportDiagnosis.diagnoseText(null, null, log), "Browse"));
    }

    @Test
    public void failedModsAreNamed() {
        String log = "[15:35:46.117] [1] [INFO] Failed to load mod Fast Track...disabling\n"
                + "HarmonyLib.HarmonyException: Patching exception in method null";
        List<String> f = ReportDiagnosis.diagnoseText(null, null, log);
        assertTrue(has(f, "Fast Track"));
        assertTrue(!has(f, "failed to patch"));   // the named finding replaces Harmony's line
    }

    @Test
    public void missingSimulationWithWindowsFiles() {
        ReportDiagnosis.State s = new ReportDiagnosis.State();
        s.simulation = "MISSING (no macos/SimDLL)";
        s.windowsFiles = true;
        List<String> f = ReportDiagnosis.diagnoseText(s, null, "");
        assertEquals(1, f.size());
        assertTrue(has(f, "Proton"));
    }

    @Test
    public void killedOnScreenIsMemory() {
        ReportDiagnosis.LastExit e = new ReportDiagnosis.LastExit("2026-12-06 23:43:23", "SIGNALED", 9, true,
                3507113, null);
        assertTrue(has(ReportDiagnosis.diagnoseText(null, e, ""), "for memory"));
    }

    @Test
    public void killedInBackgroundIsNotACrash() {
        ReportDiagnosis.LastExit e = new ReportDiagnosis.LastExit("2026-12-06 23:44:08", "OTHER", 0, false, 0,
                "[KILL PID] ZuiMemoryCleaner[Aggressive-SwapFreeCritical]");
        assertTrue(has(ReportDiagnosis.diagnoseText(null, e, ""), "Not a crash"));
    }

    @Test
    public void kleiMetricsIsMarkedHarmless() {
        String log = "[WARNING] 03:02:35 KleiMetrics: Exception (retrying in 64 seconds)";
        assertTrue(has(ReportDiagnosis.diagnoseText(null, null, log), "(harmless)"));
    }

    @Test
    public void oldGameVersionIsNotMemory() {
        String log = "E Unity   : Invalid serialized file version. File: \"/data/user/0/com.oxydroid/files/instances/ONI/"
                + "native_engine/data.zip/assets/bin/Data/globalgamemanagers\". Expected version: 6000.3.17f1. Actual version: 2020.3.30f1.";
        ReportDiagnosis.LastExit kill = new ReportDiagnosis.LastExit("2026-12-12 19:28:07", "SIGNALED", 9, true, 0, null);
        List<String> f = ReportDiagnosis.diagnoseText(null, kill, log);
        assertTrue(has(f, "older than U58 (Unity 2020.3.30f1)"));
        assertTrue(!has(f, "memory"));
    }

    @Test
    public void unityMajorVersion() {
        assertTrue(com.oxydroid.game.GameInventory.isTooOld("2020.3.30f1"));
        assertTrue(!com.oxydroid.game.GameInventory.isTooOld("6000.3.17f1"));
        assertTrue(!com.oxydroid.game.GameInventory.isTooOld(null));
    }
}
