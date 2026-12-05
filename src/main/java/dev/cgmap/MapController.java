package dev.cgmap;

import java.util.LinkedHashSet;
import java.util.Set;

final class MapController {
    double centerBX;
    double centerBZ;
    double pxPerBlock = 1;
    boolean followPlayer = true;
    boolean showTerrain = true;
    boolean showRuntime;
    boolean showOwners = true;
    boolean heatOn;
    boolean showSelection = true;
    boolean hasSelection;
    int selX0;
    int selX1;
    int selZ0;
    int selZ1;
    private String scope;
    private boolean persistentScope;
    private boolean initialized;
    private final Set<Long> markers = new LinkedHashSet<>();

    void open(String world, boolean persistent, double playerX, double playerZ) {
        if (initialized && java.util.Objects.equals(world, scope)) {
            return;
        }
        save();
        initialized = true;
        scope = world;
        persistentScope = persistent;
        String view = persistent ? MapPreferences.get("camera", world) : null;
        String[] fields = view == null ? new String[0] : view.split(",");
        centerBX = playerX;
        centerBZ = playerZ;
        pxPerBlock = 1;
        followPlayer = true;
        showTerrain = true;
        showRuntime = false;
        showOwners = true;
        heatOn = false;
        showSelection = true;
        hasSelection = false;
        if (fields.length == 9) {
            try {
                double x = Double.parseDouble(fields[0]);
                double z = Double.parseDouble(fields[1]);
                double scale = Double.parseDouble(fields[2]);
                if (Double.isFinite(x) && Double.isFinite(z) && Double.isFinite(scale)) {
                    centerBX = Math.clamp(x, -30_000_000, 30_000_000);
                    centerBZ = Math.clamp(z, -30_000_000, 30_000_000);
                    pxPerBlock = Math.clamp(scale, 0.06, 6.0);
                    followPlayer = Boolean.parseBoolean(fields[3]);
                    showTerrain = Boolean.parseBoolean(fields[4]);
                    showRuntime = Boolean.parseBoolean(fields[5]);
                    showOwners = Boolean.parseBoolean(fields[6]);
                    heatOn = Boolean.parseBoolean(fields[7]);
                    showSelection = Boolean.parseBoolean(fields[8]);
                }
            } catch (NumberFormatException ignored) {
                // Leave defaults for unreadable camera data.
            }
        }
        markers.clear();
        String pins = persistent ? MapPreferences.get("markers", world) : null;
        if (pins != null) {
            for (String pin : pins.split(",", 257)) {
                try {
                    markers.add(Long.parseLong(pin));
                } catch (NumberFormatException ignored) {
                    // Skip an invalid marker.
                }
            }
        }
    }

    void save() {
        if (!persistentScope) {
            return;
        }
        MapPreferences.put("camera", scope,
                centerBX + "," + centerBZ + "," + pxPerBlock + "," + followPlayer + "," + showTerrain + ","
                        + showRuntime + "," + showOwners + "," + heatOn + "," + showSelection);
    }

    void toggleMarker(int x, int z) {
        long point = MapRegion.key(x, z);
        if (!markers.remove(point)) {
            if (markers.size() >= 256) {
                markers.remove(markers.iterator().next());
            }
            markers.add(point);
        }
        if (persistentScope) {
            MapPreferences.put("markers", scope, String.join(",", markers.stream().map(String::valueOf).toList()));
        }
    }

    boolean hasMarker(int x, int z) { return markers.contains(MapRegion.key(x, z)); }

    Iterable<Long> markers() { return markers; }

    void apply(MapViewport viewport) {
        centerBX = Math.clamp(viewport.centerX(), -30_000_000, 30_000_000);
        centerBZ = Math.clamp(viewport.centerZ(), -30_000_000, 30_000_000);
        pxPerBlock = viewport.scale();
        followPlayer = false;
    }

    MapViewport viewport(int x, int y, int width, int height) {
        return new MapViewport(x, y, width, height, centerBX, centerBZ, pxPerBlock);
    }
}
