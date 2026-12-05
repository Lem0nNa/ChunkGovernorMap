package dev.cgmap;

import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapCoreTest {
    @TempDir
    Path temp;

    @Test
    void importsLegacyPixelsWithoutInventingAirOrLowerSliceBlocks() throws Exception {
        Path old = temp.resolve("-1_0.cgz");
        try (var output = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(old)))) {
            byte[] view = "y0".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            output.writeInt(0x43475232);
            output.writeInt(2);
            output.writeInt(view.length);
            output.write(view);
            for (int i = 0; i < 512 * 512; i++) output.writeInt(i < 2 ? 0xff123456 : 0);
            for (int i = 0; i < 512 * 512; i++) output.writeShort(i == 0 ? 1 : 0);
        }
        var tile = LegacyMap.read(old, "y0").get(0);
        assertEquals(0xff123456, tile.color(0));
        assertEquals(0, tile.height(0));
        assertEquals(ChunkSnapshot.UNKNOWN, tile.height(1));
        assertTrue(LegacyMap.read(old, "surface").isEmpty());
        assertEquals(null, LegacyMap.directory(temp, temp.resolve("world"), null, null, "minecraft:overworld", "surface"));
        assertEquals(temp.resolve("map/singleplayer/minecraft_overworld/y0"),
                LegacyMap.directory(temp, temp.resolve("world"), temp.resolve("world").toString(),
                        null, "minecraft:overworld", "slice_0"));
        assertEquals(temp.resolve("map/s_example.org_25572/minecraft_the_nether/roof"),
                LegacyMap.directory(temp, null, null, "example.org:25572", "minecraft:the_nether", "roof"));
    }

    @Test
    void lightRefreshRespectsPlaneAndKeepsConcurrentUpdates() {
        var tracker = new MapChangeTracker();
        long key = MapRegion.key(-1, 2);
        tracker.load(key);
        var chunk = tracker.get(key);
        tracker.completed(key, chunk, new java.util.BitSet());
        tracker.light(-1, 0, 2, MapLayerRegistry.Y_SLICE, 16);
        tracker.light(-1, 1, 2, MapLayerRegistry.BIOME, 16);
        assertEquals(0, tracker.pending());
        chunk.capturing = true;
        tracker.light(-1, 1, 2, MapLayerRegistry.Y_SLICE, 16);
        tracker.light(-1, 1, 2, MapLayerRegistry.Y_SLICE, 16);
        assertEquals(1, tracker.pending());
        assertEquals(256, chunk.changedDuringCapture.cardinality());
    }

    @Test
    void chunkReportsPreserveMeasuredEstimateAndRuntimeWithoutScopeLeak() {
        ChunkReport.clear();
        try {
            String reply = """
                    === 占用 · 区块 [-3,4] · overworld · 方块 -40,72 ===
                    加载 (-3,4) dim=overworld status=FULL run=false gate=true loadLvl=33
                    成本 0.125ms/tick · 本区块 125µs（实测样本）· 归因 1.00
                    """;
            assertFalse(ChunkReport.feed(reply, "minecraft:the_nether", 100));
            assertTrue(ChunkReport.feed(reply, "minecraft:overworld", 100));
            var sample = ChunkReport.at(-3, 4, 101);
            assertEquals(0.125, sample.ms());
            assertEquals(ChunkReport.Source.MEASURED, sample.source());
            assertEquals(4, sample.runtimeRank());
            assertEquals(null, ChunkReport.at(-3, 4, 30_101));
            assertTrue(ChunkReport.feed(reply.replace("实测样本", "按组内单轮成本推断"), "minecraft:overworld", 200));
            assertEquals(ChunkReport.Source.ESTIMATED, ChunkReport.at(-3, 4, 200).source());
            assertTrue(ChunkReport.feed(reply.replace("实测样本", "按本维度均值推断"), "minecraft:overworld", 250));
            assertEquals(ChunkReport.Source.ESTIMATED, ChunkReport.at(-3, 4, 250).source());
            assertTrue(ChunkReport.feed(reply.replace("status=FULL run=false gate=true", "status=UNLOADED run=false gate=false")
                    .replace("0.125ms/tick · 本区块 125µs（实测样本）· 归因 1.00", "未加载 → 本 tick 不 tick，成本记 0（说明）"),
                    "minecraft:overworld", 300));
            assertEquals(ChunkReport.Source.UNLOADED, ChunkReport.at(-3, 4, 300).source());
        } finally {
            ChunkReport.clear();
        }
    }

    @Test
    void updatesSpeedFromServerAcknowledgementWithModeNote() {
        String name = "speed_ack_fixture";
        var group = CgMirror.ensure(name);
        try {
            ChatParser.onGameMessage(Component.literal("speed " + name
                    + " = 75%（原版组不受速度影响：要真加速先用 /cg pause " + name + "）"));
            assertTrue(group.speedKnown);
            assertEquals(75, group.speedPercent);
        } finally {
            CgMirror.removeGroup(name);
        }
    }

    @Test
    void viewportHandlesFractionalZoomAndNegativeBoundaries() {
        var view = new MapViewport(30, 0, 212, 225, -512, -16, 0.35);
        assertEquals(-32, view.chunkX(view.screenX(-512)));
        assertEquals(-33, view.chunkX(view.screenX(-512.01)));
        assertEquals(-1, view.chunkZ(view.screenZ(-16)));
        assertEquals(-2, view.chunkZ(view.screenZ(-16.01)));
        assertTrue(view.contains(30, 0));
        assertFalse(view.contains(242, 100));
        assertEquals(1, view.lod());
        var zoom = view.zoomAt(172.5, 130.5, 3.5);
        assertEquals(view.worldX(172.5), zoom.worldX(172.5), 1e-9);
        assertEquals(view.worldZ(130.5), zoom.worldZ(130.5), 1e-9);
        assertEquals(25, view.drag(25, 0).screenX(0) - view.screenX(0), 1e-9);
        assertEquals(4, view.zoomAt(60, 60, 0.06).lod());
    }

    @Test
    void preservesHeightZeroAndConfirmedAirAtNegativeRegionBoundary() throws Exception {
        var key = new RegionStore.Key(temp.resolve("surface"), -1, -2);
        int slot = MapRegion.slot(-1, -33);
        int[] rgba = new int[256];
        int[] heights = new int[256];
        Arrays.fill(heights, ChunkSnapshot.EMPTY);
        rgba[0] = 0xff123456;
        heights[0] = 0;
        var tile = new MapRegion.Tile(rgba, heights, false);
        RegionStore.writeFile(key, Map.of(slot, tile));
        var restored = RegionStore.readFile(key).get(slot);
        assertEquals(1023, slot);
        assertEquals(0xff123456, restored.color(0));
        assertEquals(0, restored.height(0));
        assertEquals(0, restored.color(1));
        assertEquals(ChunkSnapshot.EMPTY, restored.height(1));
        assertEquals(0xff123456, restored.lodColor(4, 0, 0));
        assertEquals(0, restored.lodColor(3, 1, 1));
    }

    @Test
    void resamplesOnlyTheChangedSliceAndDeduplicatesColumns() {
        var changes = new MapChangeTracker();
        long key = MapRegion.key(-1, 0);
        changes.load(key);
        var original = changes.get(key);
        assertEquals(256, original.columns.cardinality());
        original.columns.clear();
        changes.block(-1, -1, 0, MapLayerRegistry.Y_SLICE, 0);
        assertTrue(original.columns.isEmpty());
        changes.block(-1, 0, 0, MapLayerRegistry.Y_SLICE, 0);
        changes.block(-1, 0, 0, MapLayerRegistry.Y_SLICE, 0);
        assertEquals(1, original.columns.cardinality());
        assertTrue(original.columns.get(15));
        changes.unload(key);
        changes.load(key);
        assertNotEquals(original, changes.get(key));
        assertEquals(256, changes.get(key).columns.cardinality());
    }

    @Test
    void diskReadMergesNewerSamplesAndFinalCloseWritesThem() throws Exception {
        var key = new RegionStore.Key(temp.resolve("surface"), -1, 0);
        RegionStore.writeFile(key, Map.of(5, tile(0xff123456, 15), 6, tile(0xffbbbbbb, 12)));
        var store = new RegionStore();
        try {
            assertTrue(store.put(key, 5, tile(0, ChunkSnapshot.EMPTY)));
            await(() -> {
                store.tick(true);
                return store.get(key).read;
            });
            assertEquals(0, store.get(key).tiles.get(5).color(0));
            assertEquals(0xffbbbbbb, store.get(key).tiles.get(6).color(0));
            assertTrue(store.put(key, 5, tile(0xff987654, 0)));
        } finally {
            store.close();
        }
        assertEquals(0xff987654, RegionStore.readFile(key).get(5).color(0));
        assertEquals(0xffbbbbbb, RegionStore.readFile(key).get(6).color(0));
    }

    @Test
    void cleanLoadStaysCleanAndNewWritesBecomeDiscoverable() throws Exception {
        var key = new RegionStore.Key(temp.resolve("biome"), 2, 3);
        RegionStore.writeFile(key, Map.of(1, tile(0xff123456, 0)));
        var second = new RegionStore.Key(key.directory(), 1, 3);
        var store = new RegionStore();
        try {
            store.request(key);
            await(() -> {
                store.tick(true);
                return store.get(key).read;
            });
            assertFalse(store.get(key).dirty());
            assertTrue(store.put(second, 8, tile(0xff000000, -13)));
            await(() -> {
                store.tick(true);
                return store.get(second).read && !store.get(second).dirty();
            });
            assertTrue(store.known(key.directory()).contains(second.position()));
        } finally {
            store.close();
        }
    }

    @Test
    void rejectsTruncationAndUnsupportedFormats() throws Exception {
        var key = new RegionStore.Key(temp, 1, 1);
        Files.write(key.file(), new byte[]{1, 2, 3});
        assertTrue(RegionStore.readFile(key).isEmpty());
        try (var output = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(key.file())))) {
            output.writeInt(0x43474d50);
            output.writeInt(999);
        }
        assertTrue(RegionStore.readFile(key).isEmpty());
    }

    @Test
    void isolatesHostsPortsWorldsDimensionsAndLayers() {
        assertEquals(MapStore.remoteIdentity("Server.EXAMPLE", 25565), MapStore.remoteIdentity("server.example", 25565));
        assertNotEquals(MapStore.remoteIdentity("server.example", 25565), MapStore.remoteIdentity("server.example", 25566));
        assertNotEquals(MapStore.hash("save/saves/one"), MapStore.hash("save/saves/two"));
        assertNotEquals(MapStore.hash("minecraft:overworld"), MapStore.hash("minecraft:the_nether"));
        assertNotEquals(MapLayerRegistry.SURFACE.cacheId(0), MapLayerRegistry.TOP_ROCK.cacheId(0));
        assertNotEquals(MapLayerRegistry.Y_SLICE.cacheId(0), MapLayerRegistry.Y_SLICE.cacheId(-1));
    }

    @Test
    void doesNotTreatUnconfirmedFillAsOwnershipAndCompletesEmptyPages() {
        CgMirror.clearAll();
        try {
            CgMirror.setChunks("machine", java.util.List.of(new long[]{-1, 0}), false);
            CgMirror.enqueueAllChunks();
            assertEquals(1, CgMirror.pendingPages());
            CgMirror.mergeChunks("machine", java.util.List.of(), 1, 1, 0);
            CgMirror.notePages("machine", 1, 1);
            assertEquals(0, CgMirror.pendingPages());
            assertEquals(0, CgMirror.group("machine").chunkCount);
            assertEquals(null, CgMirror.ownerOf(-1, 0));
            CgMirror.pushFill("machine", 2, 3, 2, 3);
            assertEquals(null, CgMirror.ownerOf(2, 3));
            CgMirror.fillReply(1, false, "added 1 chunks");
            assertEquals(null, CgMirror.ownerOf(2, 3));
        } finally {
            CgMirror.clearAll();
        }
    }

    @Test
    void palettePreservesBiomeIdsAndUsesTheDominantBiomeAtLowZoom() throws Exception {
        var key = new RegionStore.Key(temp.resolve("biome"), 0, 0);
        int[] colors = new int[256];
        int[] heights = new int[256];
        String[] biomes = new String[256];
        Arrays.fill(colors, 0xff22aa33);
        Arrays.fill(biomes, "minecraft:forest");
        colors[0] = 0xffe0be79;
        biomes[0] = "minecraft:desert";
        var tile = new MapRegion.Tile(colors, heights, biomes, true);
        assertEquals(0xff22aa33, tile.lodColor(4, 0, 0));
        RegionStore.writeFile(key, Map.of(8, tile));
        var restored = RegionStore.readFile(key).get(8);
        assertEquals("minecraft:desert", restored.biome(0));
        assertEquals("minecraft:forest", restored.biome(1));
        assertEquals(0xff22aa33, restored.lodColor(4, 0, 0));
    }

    @Test
    void versionThreeBiomeTilesLoadWithColorsAndUnknownNames() throws Exception {
        var key = new RegionStore.Key(temp.resolve("biome"), 0, 0);
        Files.createDirectories(key.directory());
        try (var output = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(key.file())))) {
            output.writeInt(0x43474d50);
            output.writeInt(3);
            output.writeInt(0);
            output.writeInt(0);
            output.writeUTF("biome");
            output.writeInt(1);
            output.writeShort(0);
            for (int i = 0; i < 256; i++) {
                output.writeInt(0xff112233);
                output.writeInt(0);
            }
        }
        var data = RegionStore.readFile(key).get(0);
        assertEquals(0xff112233, data.color(0));
        assertEquals(0, data.height(0));
        assertEquals(null, data.biome(0));
    }

    @Test
    void inFlightChangesPreserveOnlyNewerColumnsAndUnknownIsNotAir() {
        var changes = new MapChangeTracker();
        long key = MapRegion.key(0, 0);
        changes.load(key);
        var chunk = changes.get(key);
        chunk.capturing = true;
        changes.block(3, 0, 2, MapLayerRegistry.Y_SLICE, 0);
        int index = 3 + 2 * 16;
        assertTrue(chunk.changedDuringCapture.get(index));
        assertEquals(1, chunk.changedDuringCapture.cardinality());
        var captured = tile(0xffabcdef, 0);
        var partial = captured.keepCurrentColumns(chunk.changedDuringCapture, null, false);
        assertEquals(0xffabcdef, partial.color(index - 1));
        assertEquals(ChunkSnapshot.UNKNOWN, partial.height(index));
        var loaded = partial.fillUnknownFrom(tile(0xff123456, -4), false);
        assertEquals(0xffabcdef, loaded.color(index - 1));
        assertEquals(-4, loaded.height(index));
        changes.completed(key, chunk, chunk.changedDuringCapture);
        assertEquals(1, changes.pending());
        assertEquals(1, chunk.columns.cardinality());
    }

    @Test
    void reliefMakesEastAndSouthEdgesDependOnNeighborAvailability() {
        var changes = new MapChangeTracker();
        long east = MapRegion.key(1, 0);
        long south = MapRegion.key(0, 1);
        changes.load(east);
        changes.load(south);
        changes.get(east).columns.clear();
        changes.get(south).columns.clear();
        changes.adjacentEdges(0, 0);
        assertEquals(16, changes.get(east).columns.cardinality());
        assertTrue(changes.get(east).columns.get(240));
        assertEquals(16, changes.get(south).columns.cardinality());
        assertTrue(changes.get(south).columns.get(15));
    }

    @Test
    void floatingPanelSkipsOnlyFullyCoveredChunks() {
        var viewport = new MapViewport(0, 0, 64, 64, 32, 32, 1.0);
        var area = new MapViewport.VisibleArea(viewport, java.util.List.of(new MapViewport.ScreenRect(16, 0, 33, 22)));
        assertFalse(area.containsChunk(1, 0));
        assertTrue(area.containsChunk(1, 1));
        assertTrue(area.containsChunk(0, 0));
        assertFalse(area.containsChunk(-1, 0));
    }

    @Test
    void sessionOnlyRegionsNeverOpenFiles() {
        var key = new RegionStore.Key(temp.resolve("memory-only"), 0, 1, false);
        var store = new RegionStore();
        try {
            assertTrue(store.put(key, 0, tile(0xff112233, 0)));
            assertEquals(0, store.pending());
            assertTrue(store.get(key).read);
            assertFalse(store.get(key).dirty());
        } finally {
            store.close();
        }
        assertFalse(Files.exists(key.directory()));
    }

    @Test
    void writingFirstDoesNotHideOlderRegionsFromTheIndex() throws Exception {
        Path mapDir = temp.resolve("surface");
        var older = new RegionStore.Key(mapDir, -4, 2);
        var fresh = new RegionStore.Key(mapDir, 0, 3);
        RegionStore.writeFile(older, Map.of(0, tile(0xff223355, 8)));
        var store = new RegionStore();
        try {
            assertTrue(store.put(fresh, 0, tile(0xff334455, 9)));
            await(() -> {
                store.tick(true);
                return store.get(fresh).read && !store.get(fresh).dirty();
            });
            var found = new java.util.HashSet<Long>();
            await(() -> {
                store.tick(false);
                store.visibleDiskRegions(mapDir, new ChunkSamplingScheduler.Bounds(-5, 2, -4, 2), found);
                return found.contains(older.position());
            });
            assertEquals(java.util.Set.of(older.position()), found);
        } finally {
            store.close();
        }
    }

    @Test
    void authoritativeVacancyCannotBeResurrectedByReconciliation() {
        CgMirror.clearAll();
        try {
            CgMirror.setChunks("machine", java.util.List.of(new long[]{-1, 0}), false);
            CgMirror.markVacant(-1, 0);
            assertTrue(CgMirror.confirmedVacant(-1, 0));
            CgMirror.reconcile();
            assertEquals(null, CgMirror.ownerOf(-1, 0));
            assertFalse(CgMirror.group("machine").chunks.contains(CgMirror.pack(-1, 0)));
            CgMirror.markForeign(-1, 0);
            assertFalse(CgMirror.confirmedVacant(-1, 0));
            CgMirror.mergeChunks("machine", java.util.List.of(new long[]{-1, 0}), 1, 1, 1);
            assertEquals("machine", CgMirror.ownerOf(-1, 0));
        } finally {
            CgMirror.clearAll();
        }
    }

    @Test
    void cleanRegionCanBeEvictedAndLoadedAgainUnderPressure() throws Exception {
        Path surface = temp.resolve("surface");
        var oldest = new RegionStore.Key(surface, -2, 8);
        RegionStore.writeFile(oldest, Map.of(7, tile(0xff13579b, 0)));
        var store = new RegionStore();
        try {
            store.request(oldest);
            await(() -> {
                store.tick(false);
                var region = store.get(oldest);
                return region != null && region.read;
            });
            var filler = tile(0xffabcdef, -5);
            for (int i = 0; i < 27; i++) {
                var key = new RegionStore.Key(surface, i, 0, false);
                for (int slot = 0; slot < 1024; slot++) {
                    if (!store.put(key, slot, filler)) {
                        break;
                    }
                }
                store.tick(false);
            }
            assertEquals(null, store.get(oldest));
            await(() -> {
                store.tick(false);
                var region = store.request(oldest);
                return region != null && region.read;
            });
            assertEquals(0xff13579b, store.get(oldest).tiles.get(7).color(0));
            assertFalse(store.get(oldest).dirty());
        } finally {
            store.close();
        }
    }

    private static MapRegion.Tile tile(int color, int y) {
        int[] colors = new int[256];
        int[] heights = new int[256];
        Arrays.fill(colors, color);
        Arrays.fill(heights, y);
        return new MapRegion.Tile(colors, heights, false);
    }

    private static void await(BooleanSupplier ready) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (!ready.getAsBoolean() && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertTrue(ready.getAsBoolean());
    }
    @Test
    void removingCachedTilesPersistsWithoutRemovingOtherLayers() throws Exception {
        var surface = new RegionStore.Key(temp.resolve("surface"), -1, 0);
        var biome = new RegionStore.Key(temp.resolve("biome"), -1, 0);
        RegionStore.writeFile(surface, Map.of(5, tile(0xff123456, 15), 6, tile(0xffbbbbbb, 12)));
        RegionStore.writeFile(biome, Map.of(5, tile(0xff123456, 15)));
        var store = new RegionStore();
        try {
            var region = store.request(surface);
            await(() -> {
                store.tick(false);
                return region.read;
            });
            store.remove(surface, region, 5);
            await(() -> {
                store.tick(true);
                return !region.dirty();
            });
            assertEquals(java.util.Set.of(6), RegionStore.readFile(surface).keySet());
            store.remove(surface, region, 6);
        } finally {
            store.close();
        }
        assertFalse(Files.exists(surface.file()));
        assertEquals(java.util.Set.of(5), RegionStore.readFile(biome).keySet());
    }

}
