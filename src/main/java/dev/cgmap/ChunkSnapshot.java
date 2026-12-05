package dev.cgmap;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

import java.util.BitSet;

final class ChunkSnapshot {
    static final int EMPTY = Integer.MIN_VALUE;
    static final int UNKNOWN = Integer.MIN_VALUE + 1;

    private record Column(int pixel, int color, int y, int light, int waterDepth, double relief, String biome) { }

    private final Column[] columns;
    private final boolean flat;

    private ChunkSnapshot(Column[] columns, boolean flat) {
        this.columns = columns;
        this.flat = flat;
    }

    static ChunkSnapshot capture(ClientLevel level, LevelChunk chunk, MapLayerRegistry layer, int slice, BitSet mask) {
        Column[] columns = new Column[mask.cardinality()];
        var pos = new BlockPos.MutableBlockPos();
        int offset = 0;
        int min = level.getMinY();
        int max = level.getMaxY();
        int chunkX = chunk.getPos().x;
        int chunkZ = chunk.getPos().z;
        boolean surface = layer == MapLayerRegistry.SURFACE;
        var source = level.getChunkSource();
        var west = surface ? source.getChunk(chunkX - 1, chunkZ, ChunkStatus.FULL, false) : null;
        var north = surface ? source.getChunk(chunkX, chunkZ - 1, ChunkStatus.FULL, false) : null;
        for (int pixel = mask.nextSetBit(0); pixel >= 0; pixel = mask.nextSetBit(pixel + 1)) {
            int x = chunk.getPos().getMinBlockX() + (pixel & 15);
            int z = chunk.getPos().getMinBlockZ() + (pixel >> 4);
            int y = (layer == MapLayerRegistry.Y_SLICE) ? slice
                    : chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
            if (layer == MapLayerRegistry.BIOME) {
                y = Math.clamp(y, min, max);
                var biome = level.getBiome(pos.set(x, y, z));
                String id = biome.unwrapKey().map(key -> key.identifier().toString()).orElse(null);
                int grass = biome.value().getGrassColor(x, z);
                columns[offset++] = new Column(pixel, biomeColor(grass, id), y, 0, 0, 0, id);
                continue;
            }
            boolean roof = layer == MapLayerRegistry.TOP_ROCK && level.dimensionType().hasCeiling();
            if (roof) {
                y = Math.min(y, min + level.dimensionType().logicalHeight() - 1);
                // Ignore the contiguous bedrock cap, including bedrock along its lower face.
                while (y >= min && chunk.getBlockState(pos.set(x, y, z)).is(Blocks.BEDROCK)) {
                    y--;
                }
            }
            int stop = layer == MapLayerRegistry.Y_SLICE ? y : min;
            Column result = new Column(pixel, 0, EMPTY, 0, 0, 0, null);
            while (y >= stop && y >= min && y <= max) {
                int section = level.getSectionIndex(y);
                if (layer != MapLayerRegistry.Y_SLICE && chunk.getSections()[section].hasOnlyAir()) {
                    y = level.getSectionYFromSectionIndex(section) * 16 - 1;
                    continue;
                }
                var state = chunk.getBlockState(pos.set(x, y, z));
                MapColor color = state.getMapColor(level, pos);
                boolean water = state.getFluidState().is(FluidTags.WATER);
                if (!state.isAir() && (!roof || !state.is(Blocks.BEDROCK))
                        && (water || color != MapColor.NONE)) {
                    int rgb = color.calculateARGBColor(MapColor.Brightness.NORMAL);
                    if (water) {
                        rgb = BiomeColors.getAverageWaterColor(level, pos);
                    } else if (color == MapColor.GRASS) {
                        rgb = BiomeColors.getAverageGrassColor(level, pos);
                    } else if (color == MapColor.PLANT) {
                        rgb = BiomeColors.getAverageFoliageColor(level, pos);
                    }
                    int depth = 0;
                    if (water && surface) {
                        while (depth < 16 && y - depth >= min
                                && chunk.getFluidState(pos.set(x, y - depth, z)).is(FluidTags.WATER)) {
                            depth++;
                        }
                    }
                    pos.set(x, Math.min(max, y + 1), z);
                    int light = Math.max(level.getBrightness(LightLayer.SKY, pos), level.getBrightness(LightLayer.BLOCK, pos));
                    double relief = 0;
                    if (surface) {
                        int westY = surfaceHeight((x & 15) == 0 ? west : chunk, x - 1, z, y, min);
                        int northY = surfaceHeight((z & 15) == 0 ? north : chunk, x, z - 1, y, min);
                        relief = Math.clamp((y - westY) + (y - northY), -7, 7) * 0.025;
                    }
                    result = new Column(pixel, 0xff000000 | rgb, y, light, depth, relief, null);
                    break;
                }
                y--;
            }
            columns[offset++] = result;
        }
        return new ChunkSnapshot(columns, layer == MapLayerRegistry.BIOME);
    }

    private static int surfaceHeight(LevelChunk chunk, int x, int z, int fallback, int min) {
        if (chunk == null) {
            return fallback;
        }
        int height = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
        return height < min ? fallback : height;
    }

    private static int biomeColor(int base, String id) {
        if (id == null) {
            return 0xff000000 | base;
        }
        // Preserve the resource-pack grass color while introducing a stable distinction between similar biomes.
        int hash = id.hashCode();
        int r = Math.clamp(((base >> 16) & 255) + (hash & 31) - 15, 0, 255);
        int g = Math.clamp(((base >> 8) & 255) + ((hash >> 5) & 31) - 15, 0, 255);
        int b = Math.clamp((base & 255) + ((hash >> 10) & 31) - 15, 0, 255);
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    MapRegion.Tile render(MapRegion.Tile previous) {
        int[] colors = new int[256];
        int[] heights = new int[256];
        String[] biomes = flat ? new String[256] : null;
        if (previous != null) {
            for (int index = 0; index < 256; index++) {
                colors[index] = previous.color(index);
                heights[index] = previous.height(index);
                if (biomes != null) {
                    biomes[index] = previous.biome(index);
                }
            }
        }
        for (Column column : columns) {
            heights[column.pixel()] = column.y();
            colors[column.pixel()] = shade(column);
            if (biomes != null) {
                biomes[column.pixel()] = column.biome();
            }
        }
        return new MapRegion.Tile(colors, heights, biomes, flat);
    }

    private int shade(Column column) {
        if (column.y() == EMPTY || flat) {
            return column.color();
        }
        int color = column.color();
        double multiplier = 0.73 + 0.018 * column.light() - 0.015 * column.waterDepth() + column.relief();
        int r = Math.clamp((int) (((color >> 16) & 255) * multiplier), 0, 255);
        int g = Math.clamp((int) (((color >> 8) & 255) * multiplier), 0, 255);
        int b = Math.clamp((int) ((color & 255) * multiplier), 0, 255);
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }
}
