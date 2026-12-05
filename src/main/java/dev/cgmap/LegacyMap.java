package dev.cgmap;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipException;

final class LegacyMap {
    private static final int MAGIC = 0x43475232;

    private LegacyMap() { }

    static String view(String layer) {
        if (layer.startsWith("slice_")) {
            return "y" + layer.substring(6);
        }
        return "surface".equals(layer) || "roof".equals(layer) ? layer : null;
    }

    static Path directory(Path config, Path save, String optedInSave, String address, String dimension, String layer) {
        String view = view(layer);
        if (view == null || dimension.contains("/")) {
            return null;
        }
        String world;
        if (save != null) {
            try {
                if (optedInSave == null || !save.equals(Path.of(optedInSave).toAbsolutePath().normalize())) {
                    return null;
                }
            } catch (InvalidPathException ignored) {
                return null;
            }
            world = "singleplayer";
        } else {
            if (address == null || address.isBlank()) {
                return null;
            }
            StringBuilder encoded = new StringBuilder("s_");
            for (int i = 0; i < address.length(); i++) {
                char c = address.charAt(i);
                encoded.append(Character.isLetterOrDigit(c) || c == '.' || c == '-' || c == '_' ? c : '_');
            }
            world = encoded.toString();
        }
        Path base = config.resolve("map").resolve(world).resolve(dimension.replace(':', '_'));
        return "surface".equals(view) ? base : base.resolve(view);
    }

    static Map<Integer, MapRegion.Tile> read(Path file, String view) throws IOException {
        if (view == null) {
            return Map.of();
        }
        try (var input = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))) {
            if (input.readInt() != MAGIC || input.readInt() != 2) {
                return Map.of();
            }
            byte[] stamp = view.getBytes(StandardCharsets.UTF_8);
            if (input.readInt() != stamp.length || !Arrays.equals(stamp, input.readNBytes(stamp.length))) {
                return Map.of();
            }
            int[] regionColors = new int[MapRegion.BLOCKS * MapRegion.BLOCKS];
            short[] regionHeights = new short[regionColors.length];
            for (int i = 0; i < regionColors.length; i++) {
                regionColors[i] = input.readInt();
            }
            for (int i = 0; i < regionHeights.length; i++) {
                regionHeights[i] = input.readShort();
            }
            if (input.read() != -1) {
                return Map.of();
            }
            return tiles(regionColors, regionHeights, view.startsWith("y") ? Integer.parseInt(view.substring(1)) : null);
        } catch (NoSuchFileException | EOFException | ZipException ignored) {
            return Map.of();
        }
    }

    private static Map<Integer, MapRegion.Tile> tiles(int[] regionColors, short[] regionHeights, Integer slice) {
        Map<Integer, MapRegion.Tile> result = new HashMap<>();
        for (int slot = 0; slot < MapRegion.CHUNKS * MapRegion.CHUNKS; slot++) {
            int[] colors = new int[256];
            int[] heights = new int[256];
            Arrays.fill(heights, ChunkSnapshot.UNKNOWN);
            boolean populated = false;
            for (int pixel = 0; pixel < colors.length; pixel++) {
                int x = (slot & 31) * 16 + (pixel & 15);
                int z = (slot >> 5) * 16 + (pixel >> 4);
                int offset = z * MapRegion.BLOCKS + x;
                int height = regionHeights[offset] - 1;
                // Old slices could show a lower block when the actual plane was air.
                if (regionColors[offset] != 0 && (slice == null || slice == height)) {
                    colors[pixel] = regionColors[offset];
                    heights[pixel] = height;
                    populated = true;
                }
            }
            if (populated) {
                result.put(slot, new MapRegion.Tile(colors, heights, false));
            }
        }
        return result;
    }
}
