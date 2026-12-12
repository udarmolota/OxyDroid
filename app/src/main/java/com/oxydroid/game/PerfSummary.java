package com.oxydroid.game;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The "Performance" block of report.txt: where the last run lost its frames, summarised from the
 * OXYPERF lines the Vulkan shim logs every 10 s (unity/src/main/cpp/vkshim/perf.c), as they appear
 * in native_engine.log (logcat format). Ported from Zomdroid's PerfSummary. Free of Android, so it
 * can be tested on plain strings.
 */
public final class PerfSummary {

    /** The message part of a logcat line from the OXYPERF tag. */
    private static final Pattern TAG = Pattern.compile("\\bOXYPERF\\s*: (.*)$");
    private static final Pattern PERF = Pattern.compile(
            "^(\\d\\d:\\d\\d:\\d\\d) fps=([0-9.]+)(?: ms p50=(\\d+) p95=(\\d+) p99=(\\d+) max=(\\d+) >50=(\\d+) >100=(\\d+))?(.*)$");
    private static final Pattern CPU = Pattern.compile(" (\\S+):(\\d+)%@(-?\\d+)([LMB?])");
    private static final Pattern SWAP = Pattern.compile("swapin=(\\d+)MB swapout=(\\d+)MB");
    private static final Pattern PSS = Pattern.compile("pss=(\\d+)MB");
    private static final Pattern THERM = Pattern.compile("therm=(\\d+)");
    private static final Pattern SPIKE = Pattern.compile("^spike (\\d\\d:\\d\\d:\\d\\d) frame=(\\d+)ms");

    private PerfSummary() {}

    public static String format(File nativeLog) {
        return format(readLines(nativeLog));
    }

    static String format(List<String> logLines) {
        // native_engine.log holds one run (NativeLog rotates it at every start).
        List<Double> fps = new ArrayList<>();
        List<Double> p95 = new ArrayList<>();
        int worstP99 = 0, longest = 0;
        String worstFpsAt = null;
        double worstFps = Double.MAX_VALUE;
        long swapIn = 0, swapOut = 0, worstSwapIn = 0;
        String worstSwapAt = null;
        int maxPss = 0, maxTherm = -1;
        Map<String, double[]> threads = new LinkedHashMap<>();   // name -> {sum%, samples, bigCount}
        Set<String> spikeSeen = new LinkedHashSet<>();
        List<String[]> spikes = new ArrayList<>();                 // {time, ms}
        int samples = 0;
        String adpf = null;

        for (String raw : logLines) {
            Matcher t = TAG.matcher(raw);
            if (!t.find()) continue;
            String line = t.group(1);
            if (line.startsWith("adpf ")) {
                String state = line.substring("adpf ".length()).split(" ")[0];
                if (state.equals("off")) adpf = "off (OXYDROID_ADPF=0)";
                else if (state.equals("unavailable")) adpf = "unavailable on this phone";
                else if (adpf == null) adpf = "on";
                continue;
            }
            Matcher m = SPIKE.matcher(line);
            if (m.find()) {
                // The same spike can be logged twice (two logcat buffers): count it once.
                if (spikeSeen.add(m.group(1) + " " + m.group(2))) spikes.add(new String[]{m.group(1), m.group(2)});
                continue;
            }
            m = PERF.matcher(line);
            if (!m.find()) continue;
            samples++;
            double f = Double.parseDouble(m.group(2));
            if (m.group(3) != null) {
                fps.add(f);
                p95.add((double) Integer.parseInt(m.group(4)));
                worstP99 = Math.max(worstP99, Integer.parseInt(m.group(5)));
                longest = Math.max(longest, Integer.parseInt(m.group(6)));
                if (f < worstFps) {
                    worstFps = f;
                    worstFpsAt = m.group(1);
                }
            }
            String rest = m.group(9);
            Matcher c = CPU.matcher(rest);
            while (c.find()) {
                double[] th = threads.computeIfAbsent(c.group(1), k -> new double[3]);
                th[0] += Integer.parseInt(c.group(2));
                th[1]++;
                if ("B".equals(c.group(4))) th[2]++;
            }
            Matcher s = SWAP.matcher(rest);
            if (s.find()) {
                long in = Long.parseLong(s.group(1));
                swapIn += in;
                swapOut += Long.parseLong(s.group(2));
                if (in > worstSwapIn) {
                    worstSwapIn = in;
                    worstSwapAt = m.group(1);
                }
            }
            Matcher p = PSS.matcher(rest);
            if (p.find()) maxPss = Math.max(maxPss, Integer.parseInt(p.group(1)));
            Matcher th = THERM.matcher(rest);
            if (th.find()) maxTherm = Math.max(maxTherm, Integer.parseInt(th.group(1)));
        }

        String pad = "           ";
        StringBuilder sb = new StringBuilder("Performance (last run, from native_engine.log):\n");
        if (samples == 0) {
            sb.append(pad).append("no data (the game did not reach a frame, or no native_engine.log)\n");
            return sb.toString();
        }
        if (!fps.isEmpty()) {
            sb.append(String.format(Locale.US,
                    "%sFPS %.1f median, worst 10 s %.1f at %s; frame p95 %d ms median, p99 worst %d ms, longest %d ms\n",
                    pad, median(fps), worstFps, worstFpsAt, (int) Math.round(median(p95)), worstP99, longest));
        }
        if (adpf != null) sb.append(pad).append("ADPF (fast-core hint): ").append(adpf).append('\n');
        if (!spikes.isEmpty()) {
            List<String[]> top = new ArrayList<>(spikes);
            top.sort((a, b) -> Integer.parseInt(b[1]) - Integer.parseInt(a[1]));
            sb.append(pad).append("Stalls >= 250 ms: ").append(spikes.size()).append(", longest:");
            for (int i = 0; i < Math.min(5, top.size()); i++)
                sb.append(' ').append(top.get(i)[0]).append(' ').append(top.get(i)[1]).append("ms");
            sb.append('\n');
        }
        if (!threads.isEmpty()) {
            List<Map.Entry<String, double[]>> list = new ArrayList<>(threads.entrySet());
            final int n = samples;
            list.sort((a, b) -> Double.compare(b.getValue()[0] / n, a.getValue()[0] / n));
            sb.append(pad).append("Busiest threads (avg % of a core):");
            int shown = Math.min(6, list.size());
            for (int i = 0; i < shown; i++) {
                double[] v = list.get(i).getValue();
                sb.append(String.format(Locale.US, " %s %.0f%%%s", list.get(i).getKey(), v[0] / n,
                        v[2] * 2 >= v[1] ? " big" : " small/mid"));
                if (i < shown - 1) sb.append(',');
            }
            sb.append('\n');
        }
        if (worstSwapAt != null || maxPss > 0) {
            sb.append(pad).append("Memory: swap in ").append(swapIn).append(" MB, out ").append(swapOut).append(" MB");
            if (worstSwapAt != null)
                sb.append(" (worst 10 s: in ").append(worstSwapIn).append(" MB at ").append(worstSwapAt).append(')');
            if (maxPss > 0) sb.append(", PSS max ").append(maxPss).append(" MB");
            sb.append('\n');
        }
        if (maxTherm >= 0) {
            sb.append(pad).append("Thermal: worst status ").append(maxTherm)
                    .append(" (0 none, 1 light, 2 moderate, 3 severe, 4 critical)\n");
        }
        return sb.toString();
    }

    private static double median(List<Double> values) {
        List<Double> s = new ArrayList<>(values);
        Collections.sort(s);
        return s.get(s.size() / 2);
    }

    private static List<String> readLines(File f) {
        List<String> out = new ArrayList<>();
        if (f == null || !f.isFile()) return out;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.contains("OXYPERF")) out.add(line);
            }
        } catch (Exception ignored) {
        }
        return out;
    }
}
