package dev.cgmap;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

final class MapRegion {
    static final int BLOCKS = 512;
    static final int CHUNKS = 32;
    static final int BASE_TILE_BYTES = 2496;
    private static final int MAX_BIOME_PALETTE_BYTES = 5120;
    private static final java.util.concurrent.atomic.AtomicLong STAMPS = new java.util.concurrent.atomic.AtomicLong();
    final long stamp = STAMPS.incrementAndGet();

    /** Immutable sparse CPU tile. A missing chunk differs from a sampled transparent pixel. */
    static final class Tile {
        private final int[] colors;
        private final int[] heights;
        private final short[] biomeIndices;
        private final String[] biomePalette;
        private final int bytes;
        private final int[] lodColors = new int[85];
        private final long stamp = STAMPS.incrementAndGet();

        Tile(int[] colors, int[] heights, boolean categorical) {
            this(colors, heights, null, categorical);
        }

        Tile(int[] colors, int[] heights, String[] biomes, boolean categorical) {
            this.colors = colors.clone();
            this.heights = heights.clone();
            var palette = new LinkedHashMap<String, Short>();
            biomeIndices = biomes == null ? null : new short[256];
            int footprint = BASE_TILE_BYTES;
            if (biomes != null) {
                footprint += 544;
                for (int pixel = 0; pixel < biomeIndices.length; pixel++) {
                    String biome = biomes[pixel];
                    if (biome == null || biome.length() > 512) {
                        continue;
                    }
                    Short index = palette.get(biome);
                    if (index == null) {
                        int added = 56 + biome.length() * 2;
                        if (footprint + added > BASE_TILE_BYTES + 544 + MAX_BIOME_PALETTE_BYTES) {
                            continue;
                        }
                        index = (short) (palette.size() + 1);
                        palette.put(biome, index);
                        footprint += added;
                    }
                    biomeIndices[pixel] = index;
                }
            }
            biomePalette = palette.isEmpty() ? null : palette.keySet().toArray(String[]::new);
            bytes = footprint;
            int[] counts = categorical ? new int[palette.size() + 1] : null;
            int[] representatives = counts == null ? null : new int[counts.length];
            int offset = 0;
            for (int lod = 1; lod <= 4; lod++) {
                int side = 16 >> lod;
                for (int z = 0; z < side; z++) {
                    for (int x = 0; x < side; x++) {
                        lodColors[offset++] = counts == null
                                ? reduce(x << lod, z << lod, 1 << lod)
                                : dominantBiome(x << lod, z << lod, 1 << lod, counts, representatives);
                    }
                }
            }
        }

        Tile keepCurrentColumns(java.util.BitSet mask, Tile current, boolean categorical) {
            int[] updatedColors = colors.clone();
            int[] updatedHeights = heights.clone();
            String[] biomes = categorical ? new String[256] : null;
            if (biomes != null) {
                for (int pixel = 0; pixel < biomes.length; pixel++) {
                    biomes[pixel] = biome(pixel);
                }
            }
            for (int pixel = mask.nextSetBit(0); pixel >= 0; pixel = mask.nextSetBit(pixel + 1)) {
                updatedColors[pixel] = current == null ? 0 : current.color(pixel);
                updatedHeights[pixel] = current == null ? ChunkSnapshot.UNKNOWN : current.height(pixel);
                if (biomes != null) {
                    biomes[pixel] = current == null ? null : current.biome(pixel);
                }
            }
            return new Tile(updatedColors, updatedHeights, biomes, categorical);
        }

        private int dominantBiome(int x, int z, int side, int[] counts, int[] representatives) {
            java.util.Arrays.fill(counts, 0);
            int best = 0;
            for (int dz = 0; dz < side; dz++) {
                for (int dx = 0; dx < side; dx++) {
                    int pixel = (z + dz) * 16 + x + dx;
                    if (colors[pixel] == 0) {
                        continue;
                    }
                    int index = biomeIndices == null ? 0 : biomeIndices[pixel];
                    if (counts[index]++ == 0) {
                        representatives[index] = colors[pixel];
                    }
                    if (index != 0 && (best == 0 || counts[index] > counts[best])) {
                        best = index;
                    }
                }
            }
            return counts[best] == 0 ? 0 : representatives[best];
        }

        private int reduce(int x, int z, int side) {
            int count = 0;
            int r = 0;
            int g = 0;
            int b = 0;
            for (int dz = 0; dz < side; dz++) {
                for (int dx = 0; dx < side; dx++) {
                    int color = colors[(z + dz) * 16 + x + dx];
                    if (color == 0) {
                        continue;
                    }
                    r += (color >> 16) & 255;
                    g += (color >> 8) & 255;
                    b += color & 255;
                    count++;
                }
            }
            return count == 0 ? 0 : 0xff000000 | ((r / count) << 16) | ((g / count) << 8) | (b / count);
        }

        long stamp() { return stamp; }

        int lodColor(int lod, int x, int z) {
            return switch (lod) {
                case 0 -> color(z * 16 + x);
                case 1 -> lodColors[z * 8 + x];
                case 2 -> lodColors[64 + z * 4 + x];
                case 3 -> lodColors[80 + z * 2 + x];
                default -> lodColors[84];
            };
        }

        int color(int pixel) { return colors[pixel]; }
        int height(int pixel) { return heights[pixel]; }
        int bytes() { return bytes; }

        boolean hasUnknownColumns() {
            for (int height : heights) {
                if (height == ChunkSnapshot.UNKNOWN) {
                    return true;
                }
            }
            return false;
        }

        Tile fillUnknownFrom(Tile persisted, boolean categorical) {
            var unknown = new java.util.BitSet(256);
            for (int pixel = 0; pixel < heights.length; pixel++) {
                if (heights[pixel] == ChunkSnapshot.UNKNOWN) {
                    unknown.set(pixel);
                }
            }
            return unknown.isEmpty() ? this : keepCurrentColumns(unknown, persisted, categorical);
        }

        String biome(int pixel) {
            int index = biomeIndices == null ? 0 : biomeIndices[pixel];
            return index == 0 || biomePalette == null ? null : biomePalette[index - 1];
        }

        int biomeCount() { return biomePalette == null ? 0 : biomePalette.length; }
        String biomeName(int index) { return java.util.Objects.requireNonNull(biomePalette)[index]; }
        int biomeIndex(int pixel) { return biomeIndices == null ? 0 : biomeIndices[pixel]; }
    }

    final Map<Integer, Tile> tiles = new HashMap<>();
    private int tileBytes;
    long version;
    long saved;
    boolean reading;
    boolean legacyBacked;
    boolean writing;
    boolean read;
    long retryAfter;

    static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    static int x(long key) { return (int) (key >> 32); }
    static int z(long key) { return (int) key; }

    static int slot(int cx, int cz) {
        return (cx & 31) | ((cz & 31) << 5);
    }

    boolean dirty() { return version != saved; }

    synchronized void removeTile(int slot) {
        Tile removed = tiles.remove(slot);
        if (removed != null) {
            tileBytes -= removed.bytes();
        }
    }

    synchronized void putTile(int slot, Tile tile) {
        Tile old = tiles.put(slot, tile);
        tileBytes += tile.bytes() - (old == null ? 0 : old.bytes());
    }

    void mergeMissing(Map<Integer, Tile> persisted, boolean categorical) {
        persisted.forEach((slot, tile) -> {
            Tile current = tiles.get(slot);
            if (current == null) {
                putTile(slot, tile);
            } else if (current.hasUnknownColumns()) {
                putTile(slot, current.fillUnknownFrom(tile, categorical));
            }
        });
    }

    synchronized long bytes() { return 128 + tileBytes; }
}
