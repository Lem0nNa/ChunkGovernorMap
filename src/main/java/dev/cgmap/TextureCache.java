package dev.cgmap;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

final class TextureCache {
    private static final long BUDGET = 64L << 20;
    private static final int ENTRY_LIMIT = 1024;
    private static final int UPLOAD_LIMIT = 4;

    record Key(RegionStore.Key region, int lod) { }

    private static final class Entry {
        final Identifier id;
        final DynamicTexture texture;
        final long[] tiles = new long[1024];
        long regionStamp;
        long version = -1;
        long frame;

        Entry(Identifier id, DynamicTexture texture) {
            this.id = id;
            this.texture = texture;
        }
    }

    private final Map<Key, Entry> entries = new LinkedHashMap<>(128, 0.75f, true);
    private final Map<Key, Long> retry = new HashMap<>();
    private long nextTexture;
    private long frame;
    private long bytes;
    private int uploads;
    private int pending;

    void beginFrame() {
        RenderSystem.assertOnRenderThread();
        frame++;
        pending = 0;
        uploads = 0;
        retry.values().removeIf(time -> time <= System.currentTimeMillis());
    }

    Identifier texture(Key key, MapRegion region) {
        Entry entry = entries.get(key);
        if (entry != null) {
            entry.frame = frame;
        }
        if (region == null || region.tiles.isEmpty()
                || (entry != null && entry.regionStamp == region.stamp && entry.version == region.version)) {
            return entry == null ? null : entry.id;
        }
        if (uploads >= UPLOAD_LIMIT || retry.containsKey(key)) {
            pending++;
            return entry == null ? null : entry.id;
        }
        int size = MapRegion.BLOCKS >> key.lod();
        long footprint = 4L * size * size;
        if (entry == null && !makeRoom(footprint)) {
            pending++;
            return null;
        }
        uploads++;
        try {
            if (entry == null) {
                entry = create(size);
                entry.frame = frame;
                entries.put(key, entry);
                bytes += footprint;
            }
            update(entry, region, key.lod());
            return entry.id;
        } catch (RuntimeException exception) {
            if (entry != null) {
                entries.remove(key);
                release(entry);
                bytes -= footprint;
            }
            retry.put(key, System.currentTimeMillis() + 2000);
            CgMapClient.LOGGER.warn("Map texture upload failed for {}", key, exception);
            pending++;
            return null;
        }
    }

    private Entry create(int size) {
        var id = Identifier.fromNamespaceAndPath("cgmap", "terrain/" + nextTexture++);
        var image = new NativeImage(NativeImage.Format.RGBA, size, size, true);
        DynamicTexture texture;
        try {
            texture = new DynamicTexture(() -> id.toString(), image);
        } catch (RuntimeException exception) {
            image.close();
            throw exception;
        }
        try {
            Minecraft.getInstance().getTextureManager().register(id, texture);
        } catch (RuntimeException exception) {
            texture.close();
            throw exception;
        }
        return new Entry(id, texture);
    }

    private static void update(Entry entry, MapRegion region, int lod) {
        int size = MapRegion.BLOCKS >> lod;
        int tileSize = 16 >> lod;
        NativeImage image = entry.texture.getPixels();
        var gpu = entry.texture.getTexture();
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        boolean full = entry.regionStamp != region.stamp;
        if (full) {
            Arrays.fill(entry.tiles, 0);
            image.fillRect(0, 0, size, size, 0);
        }
        int minX = size;
        int minZ = size;
        int maxX = 0;
        int maxZ = 0;
        for (var slot : region.tiles.entrySet()) {
            MapRegion.Tile tile = slot.getValue();
            int index = slot.getKey();
            if (entry.tiles[index] == tile.stamp()) {
                continue;
            }
            int x = (index & 31) * tileSize;
            int z = (index >> 5) * tileSize;
            for (int dz = 0; dz < tileSize; dz++) {
                for (int dx = 0; dx < tileSize; dx++) {
                    image.setPixel(x + dx, z + dz, tile.lodColor(lod, dx, dz));
                }
            }
            entry.tiles[index] = tile.stamp();
            minX = Math.min(minX, x);
            minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x + tileSize);
            maxZ = Math.max(maxZ, z + tileSize);
        }
        if (full) {
            encoder.writeToTexture(gpu, image);
        } else if (maxX > minX) {
            encoder.writeToTexture(gpu, image, 0, 0, minX, minZ, maxX - minX, maxZ - minZ, minX, minZ);
        }
        entry.regionStamp = region.stamp;
        entry.version = region.version;
    }

    private boolean makeRoom(long added) {
        var it = entries.entrySet().iterator();
        while ((bytes + added > BUDGET || entries.size() >= ENTRY_LIMIT) && it.hasNext()) {
            var item = it.next();
            if (item.getValue().frame == frame) {
                continue;
            }
            int size = MapRegion.BLOCKS >> item.getKey().lod();
            bytes -= size * size * 4L;
            release(item.getValue());
            it.remove();
        }
        return bytes + added <= BUDGET && entries.size() < ENTRY_LIMIT;
    }

    private static void release(Entry entry) {
        Minecraft.getInstance().getTextureManager().release(entry.id);
    }

    void clear() {
        if (!entries.isEmpty()) {
            RenderSystem.assertOnRenderThread();
            entries.values().forEach(TextureCache::release);
        }
        entries.clear();
        retry.clear();
        bytes = 0;
    }

    long bytes() { return bytes; }
    int pending() { return pending; }
}
