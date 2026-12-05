package dev.cgmap;

enum MapLayerRegistry {
    SURFACE("surface", "地表", Kind.TERRAIN, Sampling.COLUMN, Color.BLOCK, true),
    TOP_ROCK("roof", "顶岩下", Kind.TERRAIN, Sampling.COLUMN, Color.BLOCK, true),
    Y_SLICE("slice", "Y 切片", Kind.TERRAIN, Sampling.PLANE, Color.BLOCK, true),
    BIOME("biome", "生物群系", Kind.TERRAIN, Sampling.COLUMN, Color.BIOME, true),
    OWNERSHIP("ownership", "归属", Kind.CG, Sampling.SERVER, Color.GROUP, false),
    RUNTIME("runtime", "运行状态", Kind.CG, Sampling.SERVER, Color.STATE, false),
    COST("cost", "成本热力", Kind.CG, Sampling.SERVER, Color.COST, false),
    SELECTION("selection", "选区", Kind.UI, Sampling.INPUT, Color.SELECTION, false);

    enum Kind { TERRAIN, CG, UI }
    enum Sampling { COLUMN, PLANE, SERVER, INPUT }
    enum Color { BLOCK, BIOME, GROUP, STATE, COST, SELECTION }

    final String id;
    final String label;
    final Kind kind;
    final Sampling sampling;
    final Color color;
    final boolean persistent;

    MapLayerRegistry(String id, String label, Kind kind, Sampling sampling, Color color, boolean persistent) {
        this.id = id;
        this.label = label;
        this.kind = kind;
        this.sampling = sampling;
        this.color = color;
        this.persistent = persistent;
    }

    boolean available(boolean inWorld, boolean hasServerData) {
        return switch (kind) {
            case TERRAIN, UI -> inWorld;
            case CG -> inWorld && hasServerData;
        };
    }

    String cacheId(int y) {
        return this == Y_SLICE ? id + "_" + y : id;
    }
}
