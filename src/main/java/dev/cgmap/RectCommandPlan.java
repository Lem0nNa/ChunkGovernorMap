package dev.cgmap;

import java.util.ArrayList;
import java.util.List;

record RectCommandPlan(List<Part> parts, long area) {
    enum Operation { ADD, REMOVE, XOR }
    static final int SERVER_LIMIT = 4096;
    private static final int MAX_QUEUED_PARTS = 512;

    record Part(int x1, int z1, int x2, int z2, String command) {}

    RectCommandPlan {
        parts = List.copyOf(parts);
    }

    static RectCommandPlan create(Operation operation, String group, int x1, int z1, int x2, int z2) {
        int left = Math.min(x1, x2);
        int right = Math.max(x1, x2);
        int top = Math.min(z1, z2);
        int bottom = Math.max(z1, z2);
        long width = (long) right - left + 1;
        long height = (long) bottom - top + 1;
        int batchWidth = (int) Math.min(width, SERVER_LIMIT);
        int batchHeight = (int) Math.min(height, SERVER_LIMIT / batchWidth);
        long columns = (width + batchWidth - 1) / batchWidth;
        long rows = (height + batchHeight - 1) / batchHeight;
        if (columns > MAX_QUEUED_PARTS || rows > MAX_QUEUED_PARTS / columns) {
            throw new IllegalArgumentException("选区会生成超过 512 条命令，请分段选择");
        }
        List<Part> parts = new ArrayList<>();
        for (long z = top; z <= bottom; z += batchHeight) {
            for (long x = left; x <= right; x += batchWidth) {
                int ax = (int) x;
                int az = (int) z;
                int bx = (int) Math.min(right, x + batchWidth - 1);
                int bz = (int) Math.min(bottom, z + batchHeight - 1);
                String command = switch (operation) {
                    case ADD -> Cg.fillAt(group, ax, az, bx, bz);
                    case REMOVE -> Cg.removeFillAt(group, ax, az, bx, bz);
                    case XOR -> Cg.xorBit(group, ax, az, bx, bz);
                };
                parts.add(new Part(ax, az, bx, bz, command));
            }
        }
        return new RectCommandPlan(parts, width * height);
    }
}
