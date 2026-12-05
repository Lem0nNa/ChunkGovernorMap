package dev.cgmap;

record WorkspaceGeometry(boolean compact, int mapWidth, int mapHeight, int dockTop,
                         int inspectorX, int inspectorY, int inspectorWidth, int inspectorHeight) {
    static WorkspaceGeometry resolve(int width, int height, int mapTop, int footer,
                                     boolean inspectorOpen, boolean dockOpen) {
        boolean compact = width <= 480 || height <= 280;
        int inspectorWidth = compact ? width : Math.min(310, Math.max(175, width / 4));
        int inspectorX = compact ? 0 : inspectorOpen ? width - inspectorWidth : width;
        int dockHeight = dockOpen ? Math.min(compact ? 96 : 144, height / 3) : 22;
        int dockTop = Math.max(mapTop + 26, height - footer - dockHeight);
        int inspectorY = compact ? Math.max(mapTop, dockTop - (height - mapTop) * 2 / 3) : mapTop;
        return new WorkspaceGeometry(compact, compact ? width : inspectorX, dockTop - mapTop, dockTop,
                inspectorX, inspectorY, inspectorWidth, dockTop - inspectorY);
    }
}
