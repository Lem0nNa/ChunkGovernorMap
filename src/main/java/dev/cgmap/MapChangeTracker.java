package dev.cgmap;

import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

final class MapChangeTracker {
    static final class Chunk {
        final BitSet columns = new BitSet(256);
        final BitSet changedDuringCapture = new BitSet(256);
        boolean capturing;
        long revision;
        int failures;
        long retryAt;
        boolean sampled;
        boolean changed;
    }

    private final Map<Long, Chunk> loaded = new HashMap<>();
    private final Map<Long, Chunk> dirty = new LinkedHashMap<>();
    private int sampled;

    void load(long position) {
        unload(position);
        var chunk = new Chunk();
        loaded.put(position, chunk);
        refresh(position, chunk);
    }

    void unload(long position) {
        Chunk removed = loaded.remove(position);
        if (removed != null && removed.sampled) {
            sampled--;
        }
        dirty.remove(position);
    }

    void clear() {
        loaded.clear();
        dirty.clear();
        sampled = 0;
    }

    void refresh() { loaded.forEach(this::refresh); }

    void refresh(long position) {
        Chunk chunk = loaded.get(position);
        if (chunk != null) {
            refresh(position, chunk);
        }
    }

    private void refresh(long position, Chunk chunk) {
        if (chunk.sampled) {
            sampled--;
        }
        chunk.columns.set(0, 256);
        chunk.revision++;
        chunk.capturing = false;
        chunk.changedDuringCapture.clear();
        chunk.failures = 0;
        chunk.retryAt = 0;
        chunk.sampled = false;
        chunk.changed = false;
        dirty.put(position, chunk);
    }

    void completed(long position, Chunk chunk, BitSet remaining) {
        if (!chunk.sampled) {
            sampled++;
        }
        chunk.sampled = true;
        chunk.columns.clear();
        chunk.columns.or(remaining);
        chunk.failures = 0;
        chunk.retryAt = 0;
        chunk.changed = !remaining.isEmpty();
        if (remaining.isEmpty()) {
            dirty.remove(position);
        }
    }

    Chunk get(long position) { return loaded.get(position); }
    Set<Map.Entry<Long, Chunk>> dirtyEntries() { return dirty.entrySet(); }
    int pending() { return dirty.size(); }
    int sampled() { return sampled; }

    void block(int x, int y, int z, MapLayerRegistry layer, int slice) {
        if (layer.sampling == MapLayerRegistry.Sampling.PLANE && y != slice) {
            return;
        }
        mark(x, z);
        if (layer == MapLayerRegistry.SURFACE) {
            mark(x + 1, z);
            mark(x, z + 1);
        }
    }

    void adjacentEdges(int chunkX, int chunkZ) {
        long east = MapRegion.key(chunkX + 1, chunkZ);
        long south = MapRegion.key(chunkX, chunkZ + 1);
        markEdge(east, 16);
        markEdge(south, 1);
    }

    void light(int x, int sectionY, int z, MapLayerRegistry layer, int sliceLightY) {
        if (layer == MapLayerRegistry.BIOME
                || (layer == MapLayerRegistry.Y_SLICE && sectionY != (sliceLightY >> 4))) {
            return;
        }
        long position = MapRegion.key(x, z);
        Chunk chunk = loaded.get(position);
        if (chunk != null) {
            chunk.columns.set(0, 256);
            if (chunk.capturing) {
                chunk.changedDuringCapture.set(0, 256);
            }
            enqueue(position, chunk);
        }
    }

    private void markEdge(long position, int step) {
        Chunk chunk = loaded.get(position);
        if (chunk != null) {
            for (int i = 0; i < 16; i++) {
                markColumn(chunk, i * step);
            }
            enqueue(position, chunk);
        }
    }

    private void mark(int x, int z) {
        long position = MapRegion.key(x >> 4, z >> 4);
        Chunk chunk = loaded.get(position);
        if (chunk != null) {
            markColumn(chunk, (x & 15) | ((z & 15) << 4));
            enqueue(position, chunk);
        }
    }

    private void markColumn(Chunk chunk, int column) {
        chunk.columns.set(column);
        if (chunk.capturing) {
            chunk.changedDuringCapture.set(column);
        }
    }

    private void enqueue(long position, Chunk chunk) {
        chunk.changed = true;
        chunk.retryAt = 0;
        dirty.putIfAbsent(position, chunk);
    }
}
