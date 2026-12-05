package dev.cgmap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;

final class MapView {
    static final int NOTHING = ChunkSnapshot.EMPTY;

    private static MapLayerRegistry layer = MapLayerRegistry.SURFACE;
    private static String scope;
    private static boolean persistent;
    private static int minY;
    private static int maxY;
    private static int slice;

    private MapView() {
    }

    static MapLayerRegistry layer() { return layer; }
    static int sliceY() { return slice; }
    static int minY() { return minY; }
    static int maxY() { return maxY; }

    static boolean setSlice(int y) {
        if (layer != MapLayerRegistry.Y_SLICE || y < minY || y > maxY) {
            return false;
        }
        slice = y;
        remember();
        return true;
    }
    static String viewId() { return layer.cacheId(slice); }
    static String label() { return layer == MapLayerRegistry.Y_SLICE ? layer.label + " " + slice : layer.label; }

    static void onDimension(ClientLevel level, String next, boolean storePreferences) {
        minY = level.getMinY();
        maxY = level.getMaxY();
        if (next.equals(scope)) {
            slice = clamp(slice);
            return;
        }
        scope = next;
        persistent = storePreferences;
        layer = level.dimensionType().hasCeiling() ? MapLayerRegistry.TOP_ROCK : MapLayerRegistry.SURFACE;
        slice = defaultSlice();
        String value = persistent ? MapPreferences.get("layer", scope) : null;
        if (value != null) {
            String[] fields = value.split(",");
            if (fields.length == 2) {
                try {
                    var savedLayer = MapLayerRegistry.valueOf(fields[0]);
                    int savedSlice = clamp(Integer.parseInt(fields[1]));
                    if (savedLayer.kind == MapLayerRegistry.Kind.TERRAIN) {
                        layer = savedLayer;
                        slice = savedSlice;
                    }
                } catch (IllegalArgumentException ignored) {
                    // Keep the default for invalid preferences.
                }
            }
        }
    }

    static void toggle() {
        select(switch (layer) {
            case SURFACE -> MapLayerRegistry.TOP_ROCK;
            case TOP_ROCK -> MapLayerRegistry.Y_SLICE;
            case Y_SLICE -> MapLayerRegistry.BIOME;
            default -> MapLayerRegistry.SURFACE;
        });
    }

    static void select(MapLayerRegistry selected) {
        if (selected.kind == MapLayerRegistry.Kind.TERRAIN) {
            layer = selected;
            remember();
        }
    }

    static void adjust(int delta) {
        if (layer != MapLayerRegistry.Y_SLICE) {
            slice = defaultSlice();
        }
        layer = MapLayerRegistry.Y_SLICE;
        slice = clamp(slice + delta);
        remember();
    }

    private static int defaultSlice() {
        var player = Minecraft.getInstance().player;
        return clamp(player == null ? 64 : player.blockPosition().getY());
    }

    private static int clamp(int y) { return Math.clamp(y, minY, maxY); }

    private static void remember() {
        if (persistent) {
            MapPreferences.put("layer", scope, layer.name() + "," + slice);
        }
    }
}
