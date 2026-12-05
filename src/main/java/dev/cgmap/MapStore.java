package dev.cgmap;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Locale;

final class MapStore {
    private static final RegionStore STORE = new RegionStore();
    private static final TextureCache TEXTURES = new TextureCache();
    private static final ChunkSamplingScheduler SCHEDULER = new ChunkSamplingScheduler();

    private static ClientLevel activeLevel;
    private static String scope;
    private static Path directory;
    private static long session;
    private static boolean persistent;
    private static Path saveRoot;
    private static String serverAddress;
    private static MapViewport.VisibleArea visible;
    private static long visibleAt;
    private static long nextSave;
    private static boolean bootstrap;
    private static boolean flush;
    private static int lastVisible;
    private static int lastDrawn;
    private static int overlayCells;
    private static int overlayLookups;
    private static boolean closed;
    private static boolean refreshCache;
    private static java.util.ArrayDeque<Long> cacheRefreshQueue;

    private MapStore() {
    }

    static void tick(ClientLevel level) {
        if (closed) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        changeLevel(level);
        long now = System.currentTimeMillis();
        boolean autoSave = now >= nextSave;
        if (autoSave) {
            nextSave = now + 5000;
        }
        STORE.tick(flush || autoSave || level == null);
        flush = false;
        SCHEDULER.commit(STORE);
        if (directory == null || level == null) {
            return;
        }
        if (bootstrap && client.player != null) {
            bootstrap = false;
            int px = client.player.chunkPosition().x;
            int pz = client.player.chunkPosition().z;
            int radius = client.options.getEffectiveRenderDistance() + 3;
            for (int z = pz - radius; z <= pz + radius; z++) {
                for (int x = px - radius; x <= px + radius; x++) {
                    if (level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false) != null) {
                        SCHEDULER.tracker().load(MapRegion.key(x, z));
                    }
                }
            }
        }
        if (now - visibleAt > 1000) {
            visible = null;
        }
        refreshCacheStep(level);
        SCHEDULER.tick(client, level, STORE, directory, MapView.layer(), MapView.sliceY(), persistent, visible);
    }

    private static void changeLevel(ClientLevel level) {
        if (activeLevel == level) {
            if (level != null && (scope == null || !persistent)) {
                setDirectory(level);
            }
            return;
        }
        SCHEDULER.commit(STORE);
        if (!persistent && directory != null) {
            STORE.discardTransient(directory);
        }
        cancelCacheRefresh();
        session++;
        activeLevel = level;
        scope = null;
        directory = null;
        STORE.setLegacyDirectory(null, null);
        SCHEDULER.invalidate(true);
        TEXTURES.clear();
        visible = null;
        lastVisible = 0;
        lastDrawn = 0;
        flush = true;
        bootstrap = level != null;
        if (level != null) {
            setDirectory(level);
        }
    }

    private static void setDirectory(ClientLevel level) {
        Minecraft client = Minecraft.getInstance();
        var integrated = client.getSingleplayerServer();
        var remote = client.getCurrentServer();
        saveRoot = null;
        serverAddress = null;
        String identity = null;
        if (integrated != null) {
            saveRoot = integrated.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            identity = "save/" + saveRoot;
        } else if (remote != null && remote.ip != null) {
            var address = ServerAddress.parseString(remote.ip);
            if (!address.getHost().isBlank()) {
                serverAddress = remote.ip;
                identity = remoteIdentity(address.getHost(), address.getPort());
            }
        }
        String dimension = level.dimension().identifier().toString();
        String next = (identity == null ? "session-" + session : hash(identity)) + "/" + hash(dimension);
        if (next.equals(scope)) {
            return;
        }
        boolean discard = !persistent && directory != null && identity != null;
        Path previous = discard ? directory : null;
        scope = next;
        persistent = identity != null;
        MapView.onDimension(level, scope, persistent);
        reloadView();
        if (previous != null) {
            STORE.discardTransient(previous);
        }
    }

    static String remoteIdentity(String host, int port) {
        return "server/" + host.toLowerCase(Locale.ROOT) + "/" + port;
    }

    static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    static String scope() { return scope; }
    static boolean persistsView() { return persistent; }

    static void reloadView() {
        if (scope == null) {
            return;
        }
        Path config = FabricLoader.getInstance().getConfigDir().resolve("cgmap");
        Path next = config.resolve("map2")
                .resolve("v3").resolve(scope).resolve(MapView.viewId());
        if (next.equals(directory)) {
            return;
        }
        SCHEDULER.commit(STORE);
        if (!persistent && directory != null) {
            STORE.discardTransient(directory);
        }
        cancelCacheRefresh();
        directory = next;
        Path legacy = persistent ? LegacyMap.directory(config, saveRoot,
                System.getProperty("cgmap.legacySingleplayerSave"), serverAddress,
                activeLevel.dimension().identifier().toString(), MapView.viewId()) : null;
        STORE.setLegacyDirectory(next, legacy);
        SCHEDULER.invalidate(false);
        flush = true;
    }

    static void onChunkLoad(ClientLevel level, int x, int z) {
        if (!closed && Minecraft.getInstance().level == level) {
            changeLevel(level);
            SCHEDULER.tracker().load(MapRegion.key(x, z));
            if (MapView.layer() == MapLayerRegistry.SURFACE) {
                SCHEDULER.tracker().adjacentEdges(x, z);
            }
        }
    }

    static void onChunkUnload(ClientLevel level, int x, int z) {
        if (activeLevel == level) {
            SCHEDULER.tracker().unload(MapRegion.key(x, z));
            if (MapView.layer() == MapLayerRegistry.SURFACE) {
                SCHEDULER.tracker().adjacentEdges(x, z);
            }
        }
    }

    static void onBlockChange(ClientLevel level, BlockPos pos) {
        if (activeLevel == level && !closed) {
            SCHEDULER.tracker().block(pos.getX(), pos.getY(), pos.getZ(), MapView.layer(), MapView.sliceY());
        }
    }

    static void onBiomesChanged(ClientLevel level, int x, int z) {
        if (activeLevel == level && !closed) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    SCHEDULER.tracker().refresh(MapRegion.key(x + dx, z + dz));
                }
            }
        }
    }

    static void onLightChanged(ClientLevel level, SectionPos section) {
        if (activeLevel == level && !closed) {
            SCHEDULER.tracker().light(section.x(), section.y(), section.z(), MapView.layer(),
                    Math.min(level.getMaxY(), MapView.sliceY() + 1));
        }
    }

    static void resourcesReloaded() {
        if (!closed) {
            TEXTURES.clear();
            SCHEDULER.invalidate(false);
        }
    }

    static void stop() {
        if (closed) {
            return;
        }
        closed = true;
        SCHEDULER.stop();
        SCHEDULER.commit(STORE);
        STORE.close();
        TEXTURES.clear();
    }

    static boolean refreshCache() {
        if (closed || directory == null || activeLevel != Minecraft.getInstance().level || refreshCache) {
            return false;
        }
        refreshCache = true;
        return true;
    }

    static boolean refreshingCache() {
        return refreshCache;
    }

    private static void cancelCacheRefresh() {
        refreshCache = false;
        cacheRefreshQueue = null;
    }

    private static void refreshCacheStep(ClientLevel level) {
        if (!refreshCache) {
            return;
        }
        if (cacheRefreshQueue == null) {
            var positions = STORE.cachePositions(directory, persistent);
            if (positions == null) {
                return;
            }
            cacheRefreshQueue = new java.util.ArrayDeque<>(positions);
        }
        Long position = cacheRefreshQueue.peekFirst();
        if (position == null) {
            cancelCacheRefresh();
            return;
        }
        int x = MapRegion.x(position);
        int z = MapRegion.z(position);
        var key = new RegionStore.Key(directory, x, z, persistent);
        var region = STORE.request(key);
        if (region == null) {
            return;
        }
        if (!region.read) {
            if (!region.reading && region.retryAfter > System.currentTimeMillis()) {
                cacheRefreshQueue.removeFirst();
            }
            return;
        }
        for (int slot : new ArrayList<>(region.tiles.keySet())) {
            int cx = (x << 5) + (slot & 31);
            int cz = (z << 5) + (slot >> 5);
            long chunk = MapRegion.key(cx, cz);
            var tracker = SCHEDULER.tracker();
            if (level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false) == null) {
                tracker.unload(chunk);
                STORE.remove(key, region, slot);
                flush = true;
            } else if (tracker.get(chunk) == null) {
                tracker.load(chunk);
            } else {
                tracker.refresh(chunk);
            }
        }
        cacheRefreshQueue.removeFirst();
    }

    static void flushAll() { flush = true; }

    static void prioritizeViewport(MapViewport viewport, java.util.List<MapViewport.ScreenRect> obstacles) {
        visible = new MapViewport.VisibleArea(viewport, obstacles);
        visibleAt = System.currentTimeMillis();
    }

    static void clearPriority() { visible = null; }

    static void hiddenTerrain() {
        lastVisible = 0;
        lastDrawn = 0;
        TEXTURES.beginFrame();
    }

    static void draw(GuiGraphics graphics, MapViewport viewport) {
        graphics.fill(viewport.x(), viewport.y(), viewport.x() + viewport.width(), viewport.y() + viewport.height(),
                0xff121a24);
        lastVisible = 0;
        lastDrawn = 0;
        overlayCells = 0;
        overlayLookups = 0;
        TEXTURES.beginFrame();
        if (directory == null) {
            return;
        }
        int x0 = viewport.chunkX(viewport.x()) >> 5;
        int z0 = viewport.chunkZ(viewport.y()) >> 5;
        int x1 = viewport.chunkX(Math.nextDown((double) viewport.x() + viewport.width())) >> 5;
        int z1 = viewport.chunkZ(Math.nextDown((double) viewport.y() + viewport.height())) >> 5;
        var bounds = new ChunkSamplingScheduler.Bounds(x0, z0, x1, z1);
        var positions = new HashSet<Long>();
        if (persistent) {
            STORE.visibleDiskRegions(directory, bounds, positions);
        }
        for (var key : STORE.resident()) {
            if (key.directory().equals(directory) && bounds.contains(key.x(), key.z())) {
                positions.add(key.position());
            }
        }
        lastVisible = positions.size();
        var prioritized = new ArrayList<>(positions);
        double centerX = viewport.centerX() / MapRegion.BLOCKS - 0.5;
        double centerZ = viewport.centerZ() / MapRegion.BLOCKS - 0.5;
        prioritized.sort(Comparator.comparingDouble(key ->
                Math.abs(MapRegion.x(key) - centerX) + Math.abs(MapRegion.z(key) - centerZ)));
        int diskRequests = 0;
        int lod = viewport.lod();
        for (long position : prioritized) {
            int rx = MapRegion.x(position);
            int rz = MapRegion.z(position);
            int left = (int) Math.round(viewport.screenX((double) rx * MapRegion.BLOCKS));
            int top = (int) Math.round(viewport.screenZ((double) rz * MapRegion.BLOCKS));
            int right = (int) Math.round(viewport.screenX((rx + 1.0) * MapRegion.BLOCKS));
            int bottom = (int) Math.round(viewport.screenZ((rz + 1.0) * MapRegion.BLOCKS));
            if (right <= left || bottom <= top) {
                continue;
            }
            var key = new RegionStore.Key(directory, rx, rz, persistent);
            var textureKey = new TextureCache.Key(key, lod);
            MapRegion region = STORE.get(key);
            var texture = TEXTURES.texture(textureKey, region);
            if (persistent && region == null && texture == null && diskRequests < 4) {
                STORE.request(key);
                diskRequests++;
            }
            if (texture != null) {
                graphics.blit(texture, left, top, right, bottom, 0f, 1f, 0f, 1f);
                lastDrawn++;
            }
        }
    }

    private static MapRegion.Tile tile(int bx, int bz) {
        if (directory == null) {
            return null;
        }
        var region = STORE.get(new RegionStore.Key(directory, bx >> 9, bz >> 9, persistent));
        return region == null ? null : region.tiles.get(MapRegion.slot(bx >> 4, bz >> 4));
    }

    static int colorAt(int bx, int bz) {
        var tile = tile(bx, bz);
        return tile == null ? 0 : tile.color((bx & 15) | ((bz & 15) << 4));
    }

    private static int pixel(int x, int z) { return (x & 15) | ((z & 15) << 4); }

    static boolean hasData(int bx, int bz) {
        var tile = tile(bx, bz);
        return tile != null && tile.height(pixel(bx, bz)) != ChunkSnapshot.UNKNOWN;
    }

    static String biomeAt(int bx, int bz) {
        var tile = tile(bx, bz);
        return tile == null ? null : tile.biome(pixel(bx, bz));
    }

    static String sampleStatus(int bx, int bz) {
        var chunk = SCHEDULER.tracker().get(MapRegion.key(bx >> 4, bz >> 4));
        if (chunk != null && chunk.failures > 0) {
            return "采样失败，等待重试";
        }
        var tile = tile(bx, bz);
        int height = tile == null ? ChunkSnapshot.UNKNOWN : tile.height(pixel(bx, bz));
        if (height == ChunkSnapshot.UNKNOWN) {
            return chunk == null ? "区块未加载" : "等待地形数据";
        }
        if (height == ChunkSnapshot.EMPTY) {
            return isLive(bx, bz) ? "已确认空列" : "已确认空列（缓存）";
        }
        return isLive(bx, bz) ? "实时采样" : "本地缓存";
    }

    static boolean isLive(int bx, int bz) {
        var chunk = SCHEDULER.tracker().get(MapRegion.key(bx >> 4, bz >> 4));
        return chunk != null && chunk.sampled && !chunk.columns.get(pixel(bx, bz)) && hasData(bx, bz);
    }

    static int blockHeight(int x, int z) {
        var tile = tile(x, z);
        int height = tile == null ? ChunkSnapshot.UNKNOWN : tile.height(pixel(x, z));
        return height == ChunkSnapshot.UNKNOWN ? ChunkSnapshot.EMPTY : height;
    }

    static int chunkHeight(int x, int z) {
        return blockHeight((x << 4) + 8, (z << 4) + 8);
    }

    static int sampledChunks() { return SCHEDULER.tracker().sampled(); }
    static int regionCount() { return STORE.size(); }
    static int drawnRegions() { return lastDrawn; }

    static void overlayCells(int lookups, int drawn) {
        overlayLookups = lookups;
        overlayCells = drawn;
    }

    static String debugStats() {
        return "cpuBytes=" + STORE.bytes() + " reservedReadBytes=" + STORE.reservedReadBytes() + " gpuBytes=" + TEXTURES.bytes()
                + " visibleRegions=" + lastVisible + " drawnRegions=" + lastDrawn
                + " overlayLookups=" + overlayLookups + " overlayCells=" + overlayCells + " sampleQueue=" + SCHEDULER.pending()
                + " uploadQueue=" + TEXTURES.pending() + " ioQueue=" + STORE.pending()
                + " stagingTextureBytes=" + TEXTURES.bytes()
                + " fps=" + Minecraft.getInstance().getFps();
    }

    static String debugArea(int radius) {
        return debugStats() + " loadedSampled=" + sampledChunks();
    }
}
