package dev.cgmap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class ChunkSamplingScheduler {
    private static final int WORK_LIMIT = 16;
    private static final long CAPTURE_BUDGET = 2_500_000;
    private final ExecutorService colors = Executors.newSingleThreadExecutor(task ->
            Thread.ofPlatform().daemon().name("cgmap-colors").unstarted(task));
    private final ConcurrentLinkedQueue<Result> results = new ConcurrentLinkedQueue<>();
    private final MapChangeTracker tracker = new MapChangeTracker();
    private final java.util.Set<Long> queued = new java.util.HashSet<>();
    private int inFlight;
    private long epoch;

    record Bounds(int x0, int z0, int x1, int z1) {
        boolean contains(int x, int z) { return x >= x0 && z >= z0 && x <= x1 && z <= z1; }
    }

    private record Result(long epoch, long position, MapChangeTracker.Chunk chunk, long revision,
                          RegionStore.Key key, int slot, boolean categorical, MapRegion.Tile tile) { }

    MapChangeTracker tracker() { return tracker; }

    void invalidate(boolean clear) {
        epoch++;
        queued.clear();
        if (clear) {
            tracker.clear();
        } else {
            tracker.refresh();
        }
    }

    void commit(RegionStore store) {
        Result result;
        while ((result = results.poll()) != null) {
            inFlight--;
            if (result.epoch() != epoch) {
                continue;
            }
            queued.remove(result.position());
            var chunk = tracker.get(result.position());
            if (chunk != result.chunk() || chunk.revision != result.revision()) {
                continue;
            }
            chunk.capturing = false;
            BitSet remaining = chunk.changedDuringCapture;
            MapRegion.Tile tile = result.tile();
            if (tile == null) {
                failed(chunk);
                continue;
            }
            if (!remaining.isEmpty()) {
                if (remaining.cardinality() == 256) {
                    continue;
                }
                MapRegion region = store.get(result.key());
                MapRegion.Tile current = region == null ? null : region.tiles.get(result.slot());
                tile = tile.keepCurrentColumns(remaining, current, result.categorical());
            }
            if (store.put(result.key(), result.slot(), tile)) {
                tracker.completed(result.position(), chunk, remaining);
            } else {
                chunk.retryAt = System.currentTimeMillis() + 100;
            }
        }
    }

    private static void failed(MapChangeTracker.Chunk chunk) {
        chunk.failures++;
        chunk.retryAt = System.currentTimeMillis() + Math.min(5000, 250L * chunk.failures);
    }

    void tick(Minecraft client, ClientLevel level, RegionStore store, java.nio.file.Path directory,
              MapLayerRegistry layer, int slice, boolean persistent, MapViewport.VisibleArea visible) {
        if (client.player == null || inFlight >= WORK_LIMIT) {
            return;
        }
        int playerX = client.player.chunkPosition().x;
        int playerZ = client.player.chunkPosition().z;
        var candidates = new ArrayList<Candidate>();
        long now = System.currentTimeMillis();
        for (var entry : tracker.dirtyEntries()) {
            var state = entry.getValue();
            long position = entry.getKey();
            if (state.columns.isEmpty() || state.retryAt > now || queued.contains(position)) {
                continue;
            }
            int x = MapRegion.x(position);
            int z = MapRegion.z(position);
            int distance = Math.max(Math.abs(x - playerX), Math.abs(z - playerZ));
            int rank = distance + (distance <= 3 ? 0 : 40)
                    - (visible != null && visible.containsChunk(x, z) ? 25 : 0) - (state.changed ? 20 : 0);
            candidates.add(new Candidate(position, state, rank));
        }
        candidates.sort(Comparator.comparingInt(Candidate::rank));
        long deadline = System.nanoTime() + CAPTURE_BUDGET;
        for (Candidate candidate : candidates) {
            if (inFlight >= WORK_LIMIT || System.nanoTime() > deadline) {
                break;
            }
            capture(level, store, directory, layer, slice, persistent, candidate);
        }
    }

    private record Candidate(long position, MapChangeTracker.Chunk state, int rank) { }

    private void capture(ClientLevel level, RegionStore store, java.nio.file.Path directory,
                         MapLayerRegistry layer, int slice, boolean persistent, Candidate candidate) {
        int x = MapRegion.x(candidate.position());
        int z = MapRegion.z(candidate.position());
        var chunk = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
        if (chunk == null) {
            tracker.unload(candidate.position());
            return;
        }
        var key = new RegionStore.Key(directory, x >> 5, z >> 5, persistent);
        int slot = MapRegion.slot(x, z);
        MapRegion region = store.get(key);
        MapRegion.Tile prior = region == null ? null : region.tiles.get(slot);
        var mask = (BitSet) candidate.state().columns.clone();
        if (prior == null || !candidate.state().sampled) {
            mask.set(0, 256);
        }
        ChunkSnapshot snapshot;
        try {
            snapshot = ChunkSnapshot.capture(level, chunk, layer, slice, mask);
        } catch (RuntimeException exception) {
            if (candidate.state().failures == 0) {
                CgMapClient.LOGGER.warn("Map sampling failed for {},{}", x, z, exception);
            }
            failed(candidate.state());
            return;
        }
        long generation = epoch;
        long revision = candidate.state().revision;
        inFlight++;
        queued.add(candidate.position());
        candidate.state().changedDuringCapture.clear();
        candidate.state().capturing = true;
        colors.execute(() -> {
            MapRegion.Tile rendered = null;
            try {
                rendered = snapshot.render(prior);
            } catch (RuntimeException exception) {
                CgMapClient.LOGGER.warn("Map color processing failed for {},{}", x, z, exception);
            }
            results.add(new Result(generation, candidate.position(), candidate.state(), revision, key, slot,
                    layer == MapLayerRegistry.BIOME, rendered));
        });
    }

    int pending() { return tracker.pending(); }

    void stop() {
        colors.shutdown();
        try {
            while (!colors.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS)) {
                // Commit completed snapshots before the disk store closes.
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
