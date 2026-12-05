package dev.cgmap;

record MapViewport(int x, int y, int width, int height, double centerX, double centerZ, double scale) {
    double screenX(double world) {
        return x + width / 2.0 + (world - centerX) * scale;
    }

    double screenZ(double world) {
        return y + height / 2.0 + (world - centerZ) * scale;
    }

    double worldX(double screen) {
        return centerX + (screen - x - width / 2.0) / scale;
    }

    double worldZ(double screen) {
        return centerZ + (screen - y - height / 2.0) / scale;
    }

    int chunkX(double screen) {
        return Math.floorDiv((int) Math.floor(worldX(screen)), 16);
    }

    int chunkZ(double screen) {
        return Math.floorDiv((int) Math.floor(worldZ(screen)), 16);
    }

    boolean contains(double screenX, double screenY) {
        return screenX >= x && screenX < x + width && screenY >= y && screenY < y + height;
    }

    record ScreenRect(int left, int top, int right, int bottom) {
        boolean contains(double x, double y) {
            return x >= left && x < right && y >= top && y < bottom;
        }

        boolean covers(double x0, double y0, double x1, double y1) {
            return left <= x0 && top <= y0 && right >= x1 && bottom >= y1;
        }
    }

    record VisibleArea(MapViewport viewport, java.util.List<ScreenRect> occlusions) {
        VisibleArea {
            occlusions = java.util.List.copyOf(occlusions);
        }

        boolean containsChunk(int x, int z) {
            double left = Math.max(viewport.x(), viewport.screenX(x * 16.0));
            double top = Math.max(viewport.y(), viewport.screenZ(z * 16.0));
            double right = Math.min(viewport.x() + viewport.width(), viewport.screenX((x + 1.0) * 16));
            double bottom = Math.min(viewport.y() + viewport.height(), viewport.screenZ((z + 1.0) * 16));
            if (left >= right || top >= bottom) {
                return false;
            }
            for (ScreenRect obstacle : occlusions) {
                if (obstacle.covers(left, top, right, bottom)) {
                    return false;
                }
            }
            return true;
        }
    }

    MapViewport zoomAt(double screenX, double screenY, double newScale) {
        return new MapViewport(x, y, width, height,
                worldX(screenX) - (screenX - x - width / 2.0) / newScale,
                worldZ(screenY) - (screenY - y - height / 2.0) / newScale, newScale);
    }

    MapViewport drag(double dx, double dy) {
        return new MapViewport(x, y, width, height, centerX - dx / scale, centerZ - dy / scale, scale);
    }

    int lod() {
        int lod = 0;
        while (lod < 4 && Math.scalb(scale, lod + 1) <= 1.0) {
            lod++;
        }
        return lod;
    }
}
