package com.oxydroid.game;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class PerfSummaryTest {

    @Test
    public void noData() {
        assertTrue(PerfSummary.format(Collections.emptyList()).contains("no data"));
    }

    @Test
    public void summarisesOxyperfLines() {
        String out = PerfSummary.format(Arrays.asList(
                "11-26 20:28:42.187   545 12715 I OXYPERF : adpf created target=6944us tids=12615,12517",
                "11-26 20:28:42.308   545 12715 I OXYPERF : 20:28:42 fps=0 | cpu UnityMain:65%@7B pss=1270MB | therm=0 mhz=L1800/B2200",
                "11-26 20:28:52.430   545 12715 I OXYPERF : 20:28:52 fps=24.5 ms p50=40 p95=60 p99=90 max=17562 >50=2 >100=2"
                        + " | cpu UnityMain:77%@4B .oxydroid:unity:35%@5B | swapin=3MB swapout=1MB pss=1019MB | therm=1 mhz=L1800/B2200",
                "11-26 20:28:52.430   545 12715 I OXYPERF : spike 20:28:49 frame=17562ms",
                "11-26 20:28:52.430   545 12715 I OXYPERF : spike 20:28:49 frame=17562ms"));
        assertTrue(out, out.contains("FPS 24.5 median"));
        assertTrue(out, out.contains("ADPF (fast-core hint): on"));
        assertTrue(out, out.contains("Stalls >= 250 ms: 1,"));
        assertTrue(out, out.contains("UnityMain 71% big"));
        assertTrue(out, out.contains(".oxydroid:unity"));
        assertTrue(out, out.contains("PSS max 1270 MB"));
        assertTrue(out, out.contains("worst status 1"));
    }
}
