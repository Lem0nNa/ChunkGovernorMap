package dev.cgmap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.NavigableSet;
import java.util.TreeSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipException;

final class RegionStore {
    private static final Logger LOG = LoggerFactory.getLogger("cgmap/store");
    private static final int FORMAT = 4;
    private static final int LEGACY_FORMAT = 3;
    private static final int MAGIC = 0x43474d50;
    private static final int LIMIT = 32;
    private static final long BUDGET = 64L << 20;
    private static final long REGION_RESERVE = 8L << 20;
    private static final int MAX_READS = 4;
    private static final int MAX_WRITES = 8;

    record Key(Path directory, int x, int z, boolean persistent) {
        Key(Path directory, int x, int z) { this(directory, x, z, true); }

        Path file() { return directory.resolve(x + "_" + z + ".cgm"); }
        long position() { return MapRegion.key(x, z); }
        String layerName() {
            Path name = directory.getFileName();
            return name == null ? "" : name.toString();
        }

        boolean biome() { return "biome".equals(layerName()); }
    }

    private final Map<Key, MapRegion> regions = new LinkedHashMap<>(128, 0.75f, true);
    private static final class DiskIndex {
        final NavigableSet<Long> positions = new TreeSet<>(
                java.util.Comparator.<Long>comparingInt(MapRegion::z).thenComparingInt(MapRegion::x));
        boolean ready;
        boolean scanning;
        long retryAfter;
    }

    private final Map<Path, DiskIndex> known = new LinkedHashMap<>(16, 0.75f, true);
    private final ConcurrentLinkedQueue<Runnable> completions = new ConcurrentLinkedQueue<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor(task ->
            Thread.ofPlatform().daemon().name("cgmap-disk").unstarted(task));
    private int pending;
    private int reads;
    private int writes;
    private long residentBytes;
    private Path activeDirectory;
    private Path legacyDirectory;

    void setLegacyDirectory(Path directory, Path legacy) {
        activeDirectory = directory;
        legacyDirectory = legacy;
    }

    private Path legacyFor(Path directory) {
        return directory.equals(activeDirectory) ? legacyDirectory : null;
    }

    Set<Long> known(Path directory) { return requestIndex(directory).positions; }

    void visibleDiskRegions(Path directory, ChunkSamplingScheduler.Bounds bounds, Set<Long> visible) {
        var positions = requestIndex(directory).positions;
        Long row = positions.ceiling(MapRegion.key(Integer.MIN_VALUE, bounds.z0()));
        while (row != null) {
            int z = MapRegion.z(row);
            if (z > bounds.z1()) {
                return;
            }
            visible.addAll(positions.subSet(MapRegion.key(bounds.x0(), z), true,
                    MapRegion.key(bounds.x1(), z), true));
            if (z == Integer.MAX_VALUE) {
                return;
            }
            row = positions.ceiling(MapRegion.key(Integer.MIN_VALUE, z + 1));
        }
    }

    private DiskIndex requestIndex(Path directory) {
        DiskIndex index = index(directory);
        if (index.ready || index.scanning || pending >= LIMIT || index.retryAfter > System.currentTimeMillis()) {
            return index;
        }
        index.scanning = true;
        Path legacy = legacyFor(directory);
        submit(() -> {
            Set<Long> discovered = new HashSet<>();
            try {
                discover(directory, ".cgm", discovered);
                if (legacy != null) {
                    discover(legacy, ".cgz", discovered);
                }
            } catch (IOException | UncheckedIOException ex) {
                LOG.warn("Unable to index map directory {}", directory, ex);
                return () -> {
                    index.scanning = false;
                    index.retryAfter = System.currentTimeMillis() + 5000;
                };
            }
            return () -> {
                index.positions.addAll(discovered);
                index.ready = true;
                index.scanning = false;
            };
        });
        return index;
    }

    private DiskIndex index(Path path) {
        DiskIndex index = known.computeIfAbsent(path, ignored -> new DiskIndex());
        if (known.size() > 32) {
            known.remove(known.keySet().iterator().next());
        }
        return index;
    }

    private static void discover(Path directory, String extension, Set<Long> discovered) throws IOException {
        try (var paths = Files.list(directory)) {
            paths.forEach(path -> {
                Path name = path.getFileName();
                if (name != null) {
                    addFilePosition(name.toString(), extension, discovered);
                }
            });
        } catch (NoSuchFileException ignored) {
            // The first sample may create the directory.
        }
    }

    private static void addFilePosition(String name, String extension, Set<Long> positions) {
        if (!name.endsWith(extension)) {
            return;
        }
        String[] tokens = name.substring(0, name.length() - 4).split("_", -1);
        if (tokens.length == 2) {
            try {
                positions.add(MapRegion.key(Integer.parseInt(tokens[0]), Integer.parseInt(tokens[1])));
            } catch (NumberFormatException ignored) {
                // Unrelated file.
            }
        }
    }

    Set<Long> cachePositions(Path directory, boolean persistent) {
        Set<Long> positions = new HashSet<>();
        if (persistent) {
            DiskIndex disk = requestIndex(directory);
            if (!disk.ready) {
                return null;
            }
            positions.addAll(disk.positions);
        }
        for (Key key : regions.keySet()) {
            if (key.directory().equals(directory)) {
                positions.add(key.position());
            }
        }
        return positions;
    }

    void remove(Key key, MapRegion region, int slot) {
        long before = region.bytes();
        region.removeTile(slot);
        long removed = before - region.bytes();
        if (removed != 0) {
            residentBytes -= removed;
            region.version++;
            if (!key.persistent()) {
                region.saved = region.version;
            }
        }
    }

    Set<Key> resident() {
        return regions.keySet();
    }

    MapRegion get(Key key) {
        return regions.get(key);
    }

    MapRegion request(Key key) {
        MapRegion region = regions.get(key);
        if (region == null && regions.size() < 1024 && (key.persistent() ? canRead() : residentBytes < BUDGET)) {
            region = new MapRegion();
            regions.put(key, region);
            residentBytes += region.bytes();
            if (key.persistent()) {
                read(key, region);
            } else {
                region.read = true;
            }
        }
        return region;
    }

    boolean put(Key key, int slot, MapRegion.Tile tile) {
        MapRegion region = request(key);
        if (region == null) {
            return false;
        }
        var previous = region.tiles.get(slot);
        long growth = tile.bytes() - (previous == null ? 0 : previous.bytes());
        if (growth > 0 && (residentBytes + reads * REGION_RESERVE + growth > BUDGET
                || region.bytes() + growth > REGION_RESERVE)) {
            return false;
        }
        region.putTile(slot, tile);
        residentBytes += growth;
        region.version++;
        if (!key.persistent()) {
            region.saved = region.version;
        }
        return true;
    }

    void discardTransient(Path directory) {
        var iterator = regions.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (!entry.getKey().persistent() && entry.getKey().directory().equals(directory)) {
                residentBytes -= entry.getValue().bytes();
                iterator.remove();
            }
        }
    }

    private boolean canRead() {
        return pending < LIMIT && reads < MAX_READS && residentBytes + (reads + 1) * REGION_RESERVE < BUDGET;
    }

    private void read(Key key, MapRegion region) {
        region.reading = true;
        reads++;
        Path legacy = legacyFor(key.directory());
        region.legacyBacked = legacy != null;
        submit(() -> {
            try {
                boolean fromLegacy = legacy != null && Files.notExists(key.file());
                Map<Integer, MapRegion.Tile> loaded = fromLegacy
                        ? LegacyMap.read(legacy.resolve(key.x() + "_" + key.z() + ".cgz"), LegacyMap.view(key.layerName()))
                        : readFile(key);
                return () -> {
                    reads--;
                    region.reading = false;
                    region.read = true;
                    long before = region.bytes();
                    region.mergeMissing(loaded, key.biome());
                    residentBytes += region.bytes() - before;
                    region.version++;
                    if (!fromLegacy || loaded.isEmpty()) {
                        region.saved++;
                    }
                };
            } catch (IOException ex) {
                LOG.warn("Unable to read map region {}", key.file(), ex);
                return () -> {
                    reads--;
                    region.reading = false;
                    region.retryAfter = System.currentTimeMillis() + 5000;
                };
            }
        });
    }

    void tick(boolean flush) {
        Runnable completion;
        while ((completion = completions.poll()) != null) {
            pending--;
            completion.run();
        }
        var iterator = regions.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            MapRegion region = entry.getValue();
            boolean pressure = residentBytes + reads * REGION_RESERVE >= BUDGET - 2 * REGION_RESERVE
                    || regions.size() >= 960;
            if (pending < LIMIT && !region.reading && !region.writing
                    && (region.dirty() || !region.read) && region.retryAfter <= System.currentTimeMillis()) {
                if (!region.read && canRead() && (region.dirty() || !pressure)) {
                    read(entry.getKey(), region);
                } else if (region.read && writes < MAX_WRITES && (flush || pressure)) {
                    save(entry.getKey(), region);
                }
            }
            if (pressure && !region.dirty() && !region.reading && !region.writing) {
                residentBytes -= region.bytes();
                iterator.remove();
            }
        }
    }

    private void save(Key key, MapRegion region) {
        Map<Integer, MapRegion.Tile> snapshot = Map.copyOf(region.tiles);
        long version = region.version;
        boolean keepFile = !snapshot.isEmpty() || region.legacyBacked;
        region.writing = true;
        writes++;
        submit(() -> {
            try {
                saveSnapshot(key, snapshot, keepFile);
                return () -> {
                    writes--;
                    region.writing = false;
                    region.saved = version;
                    if (keepFile) {
                        index(key.directory()).positions.add(key.position());
                    } else {
                        index(key.directory()).positions.remove(key.position());
                    }
                };
            } catch (IOException ex) {
                LOG.warn("Unable to save map region {}", key.file(), ex);
                return () -> {
                    writes--;
                    region.writing = false;
                    region.retryAfter = System.currentTimeMillis() + 5000;
                };
            }
        });
    }

    private void submit(java.util.function.Supplier<Runnable> work) {
        pending++;
        io.execute(() -> completions.add(work.get()));
    }

    int size() { return regions.size(); }
    int pending() { return pending; }
    long bytes() { return residentBytes; }
    long reservedReadBytes() { return reads * REGION_RESERVE; }

    void close() {
        io.shutdown();
        try {
            while (!io.awaitTermination(1, TimeUnit.SECONDS)) {
                // Drain queued writes before flushing their newer revisions.
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            LOG.error("Interrupted while flushing the map cache", ex);
            return;
        }
        Runnable completion;
        while ((completion = completions.poll()) != null) {
            completion.run();
        }
        for (var entry : regions.entrySet()) {
            MapRegion region = entry.getValue();
            if (region.dirty()) {
                try {
                    if (!region.read) {
                        region.mergeMissing(readFile(entry.getKey()), entry.getKey().biome());
                    }
                    saveSnapshot(entry.getKey(), region.tiles, !region.tiles.isEmpty() || region.legacyBacked);
                } catch (IOException ex) {
                    LOG.error("Final save failed for map region {}", entry.getKey().file(), ex);
                }
            }
        }
    }

    static Map<Integer, MapRegion.Tile> readFile(Key key) throws IOException {
        try (var raw = Files.newInputStream(key.file());
             var input = new DataInputStream(new java.io.BufferedInputStream(new GZIPInputStream(raw)))) {
            if (input.readInt() != MAGIC) {
                return Map.of();
            }
            int version = input.readInt();
            if ((version != FORMAT && version != LEGACY_FORMAT) || input.readInt() != key.x()
                    || input.readInt() != key.z() || !input.readUTF().equals(key.layerName())) {
                return Map.of();
            }
            int count = input.readInt();
            if (count < 0 || count > 1024) {
                return Map.of();
            }
            Map<Integer, MapRegion.Tile> tiles = new HashMap<>();
            boolean biome = key.biome();
            long bytes = 128;
            for (int i = 0; i < count; i++) {
                int slot = input.readUnsignedShort();
                if (slot >= 1024 || tiles.containsKey(slot)) {
                    return Map.of();
                }
                int[] colors = new int[256];
                int[] heights = new int[256];
                for (int pixel = 0; pixel < colors.length; pixel++) {
                    colors[pixel] = input.readInt();
                    heights[pixel] = input.readInt();
                }
                String[] biomes = version == FORMAT && biome ? readBiomes(input) : null;
                var tile = new MapRegion.Tile(colors, heights, biomes, biome);
                bytes += tile.bytes();
                if (bytes > REGION_RESERVE) {
                    return Map.of();
                }
                tiles.put(slot, tile);
            }
            return input.read() == -1 ? tiles : Map.of();
        } catch (NoSuchFileException | EOFException | ZipException | java.io.UTFDataFormatException ex) {
            return Map.of();
        }
    }

    private static String[] readBiomes(DataInputStream input) throws IOException {
        int count = input.readUnsignedShort();
        if (count == 0) {
            return null;
        }
        if (count > 256) {
            throw new ZipException("Invalid map biome palette");
        }
        String[] palette = new String[count + 1];
        for (int i = 1; i <= count; i++) {
            palette[i] = input.readUTF();
            if (palette[i].isBlank() || palette[i].length() > 512) {
                throw new ZipException("Invalid map biome ID");
            }
        }
        String[] biomes = new String[256];
        for (int pixel = 0; pixel < biomes.length; pixel++) {
            int id = input.readUnsignedShort();
            if (id > count) {
                throw new ZipException("Invalid map biome index");
            }
            biomes[pixel] = palette[id];
        }
        return biomes;
    }

    private static void writeBiomes(DataOutputStream output, MapRegion.Tile tile) throws IOException {
        int count = tile.biomeCount();
        output.writeShort(count);
        if (count > 0) {
            for (int i = 0; i < count; i++) {
                output.writeUTF(tile.biomeName(i));
            }
            for (int pixel = 0; pixel < 256; pixel++) {
                output.writeShort(tile.biomeIndex(pixel));
            }
        }
    }

    private static void saveSnapshot(Key key, Map<Integer, MapRegion.Tile> tiles, boolean keepFile) throws IOException {
        if (keepFile) {
            writeFile(key, tiles);
        } else {
            Files.deleteIfExists(key.file());
        }
    }

    static void writeFile(Key key, Map<Integer, MapRegion.Tile> tiles) throws IOException {
        Files.createDirectories(key.directory());
        Path temp = Files.createTempFile(key.directory(), "region-", ".tmp");
        try {
            try (var raw = Files.newOutputStream(temp);
                 var output = new DataOutputStream(new java.io.BufferedOutputStream(new GZIPOutputStream(raw)))) {
                output.writeInt(MAGIC);
                output.writeInt(key.biome() ? FORMAT : LEGACY_FORMAT);
                output.writeInt(key.x());
                output.writeInt(key.z());
                output.writeUTF(key.layerName());
                output.writeInt(tiles.size());
                for (var tile : tiles.entrySet()) {
                    output.writeShort(tile.getKey());
                    for (int pixel = 0; pixel < 256; pixel++) {
                        output.writeInt(tile.getValue().color(pixel));
                        output.writeInt(tile.getValue().height(pixel));
                    }
                    if (key.biome()) {
                        writeBiomes(output, tile.getValue());
                    }
                }
            }
            Files.move(temp, key.file(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
