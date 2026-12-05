package dev.cgmap;

import java.util.Arrays;
import java.util.Locale;

/** Opt-in in-game telemetry. The normal client does not time or allocate samples. */
final class MapPerformance {
    private static final boolean ENABLED = Boolean.getBoolean("cgmap.map.profile");
    private static final int WINDOW = 120;
    private static final long[] frameIntervals = new long[WINDOW];
    private static final long[] cpuDrawTimes = new long[WINDOW];
    private static long openedAt;
    private static long previousFrame;
    private static long lastZoom;
    private static double scale;
    private static int samples;
    private static boolean waitingForTerrain;

    private MapPerformance() {
    }

    static long begin() { return ENABLED ? System.nanoTime() : 0; }

    static void closeScreen() {
        openedAt = 0;
        previousFrame = 0;
        lastZoom = 0;
        samples = 0;
    }

    static void frame(long started, MapViewport viewport, boolean terrainVisible, int regions) {
        if (started == 0) {
            return;
        }
        long ended = System.nanoTime();
        if (openedAt == 0 || (previousFrame != 0 && started - previousFrame > 1_000_000_000L)) {
            openedAt = started;
            waitingForTerrain = terrainVisible;
            previousFrame = started;
            scale = viewport.scale();
            samples = 0;
        }
        if (scale != viewport.scale()) {
            lastZoom = started;
            scale = viewport.scale();
        }
        if (waitingForTerrain && regions > 0) {
            waitingForTerrain = false;
            CgMapClient.LOGGER.info("[cgmap/profile] first terrain ms={} {}", ms(ended - openedAt), MapStore.debugStats());
        }
        if (started > previousFrame) {
            frameIntervals[samples] = started - previousFrame;
            cpuDrawTimes[samples] = ended - started;
            samples++;
            if (samples == WINDOW) {
                report(viewport, started);
                samples = 0;
            }
        }
        previousFrame = started;
    }

    private static void report(MapViewport view, long now) {
        long total = 0;
        for (long duration : frameIntervals) {
            total += duration;
        }
        Arrays.sort(frameIntervals);
        Arrays.sort(cpuDrawTimes);
        CgMapClient.LOGGER.info("[cgmap/profile] mode={} canvas={}x{} scale={} meanFps={} frameP95ms={} drawP95ms={} {}",
                now - lastZoom < total ? "zoom" : "steady", view.width(), view.height(), view.scale(),
                String.format(Locale.ROOT, "%.1f", 1e9 * WINDOW / total),
                ms(frameIntervals[113]), ms(cpuDrawTimes[113]), MapStore.debugStats());
    }

    private static String ms(long nanos) { return String.format(Locale.ROOT, "%.2f", nanos / 1e6); }
}
