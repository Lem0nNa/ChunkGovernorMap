package dev.cgmap;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Per-chunk cost and execution snapshots from the existing server cost command. */
final class ChunkReport {
    private static final Pattern HEADER = Pattern.compile(
            "^===\\s*占用\\s*·\\s*区块\\s*\\[(-?\\d+),\\s*(-?\\d+)]\\s*·\\s*(\\S+)\\s*·.*===$");
    private static final Pattern COST = Pattern.compile(
            "^成本\\s+(\\d+(?:\\.\\d+)?)ms/tick\\s*·.*?[（(](实测样本|按组内单轮成本推断|按本维度均值推断)[）)]");
    private static final Pattern STATUS = Pattern.compile(
            "\\bstatus=(UNLOADED|INACCESSIBLE|FULL|BLOCK_TICKING|ENTITY_TICKING)\\b");
    private static final Pattern RUN_GATE = Pattern.compile("\\brun=(true|false)\\s+gate=(true|false)\\b");
    private static final int LIMIT = 256;
    private static final long FRESH_MS = 30_000L;
    private static final Map<Long, Snapshot> CACHE = new LinkedHashMap<>();

    private ChunkReport() { }

    enum Source { UNKNOWN, MEASURED, ESTIMATED, UNLOADED }

    record Snapshot(double ms, Source source, String status, Boolean running, Boolean gated, long receivedAt) {
        String costText() {
            return switch (source) {
                case UNKNOWN -> "未知";
                case UNLOADED -> "0（未加载）";
                case MEASURED -> CostData.msText(ms) + "（实测）";
                case ESTIMATED -> CostData.msText(ms) + "（服务端推断）";
            };
        }

        String stateText() {
            String vanilla = switch (status) {
                case "UNLOADED" -> "未加载";
                case "INACCESSIBLE" -> "不可访问";
                case "FULL" -> "已加载";
                case "BLOCK_TICKING" -> "方块刻";
                case "ENTITY_TICKING" -> "实体刻";
                default -> "加载未知";
            };
            if (Boolean.TRUE.equals(gated)) return vanilla + " · 冻结";
            if (Boolean.TRUE.equals(running)) return vanilla + " · CG 运行";
            return vanilla;
        }

        int runtimeRank() {
            if (Boolean.TRUE.equals(gated)) return 4;
            if (Boolean.TRUE.equals(running)) return 2;
            return switch (status) {
                case "UNLOADED" -> 5;
                case "INACCESSIBLE" -> 6;
                case "FULL" -> 1;
                case "BLOCK_TICKING" -> 7;
                case "ENTITY_TICKING" -> 8;
                default -> 0;
            };
        }
    }

    static boolean feed(String text, String dimension, long now) {
        String[] lines = text.split("\\R");
        if (lines.length == 0 || dimension.isEmpty()) {
            return false;
        }
        var header = HEADER.matcher(lines[0].strip());
        if (!header.matches()) {
            return false;
        }
        String replyDim = header.group(3);
        if (!replyDim.equals(dimension) && !replyDim.equals(dimension.substring(dimension.indexOf(':') + 1))) {
            return false;
        }
        long position;
        try {
            position = CgMirror.pack(Integer.parseInt(header.group(1)), Integer.parseInt(header.group(2)));
        } catch (NumberFormatException ignored) {
            return false;
        }
        Source source = Source.UNKNOWN;
        double ms = -1;
        String status = "";
        Boolean running = null;
        Boolean gated = null;
        for (String line : lines) {
            String content = line.strip();
            if (content.startsWith("加载 ")) {
                var load = STATUS.matcher(content);
                if (load.find()) status = load.group(1);
                var flags = RUN_GATE.matcher(content);
                if (flags.find()) {
                    running = Boolean.valueOf(flags.group(1));
                    gated = Boolean.valueOf(flags.group(2));
                }
            } else if (content.startsWith("成本 未加载") && content.contains("成本记 0")) {
                source = Source.UNLOADED;
                ms = 0;
            } else if (content.startsWith("成本 ")) {
                var cost = COST.matcher(content);
                if (cost.find()) {
                    double value = Double.parseDouble(cost.group(1));
                    if (Double.isFinite(value)) {
                        ms = value;
                        source = "实测样本".equals(cost.group(2)) ? Source.MEASURED : Source.ESTIMATED;
                    }
                }
            }
        }
        if (source == Source.UNKNOWN && status.isEmpty() && running == null) {
            return false;
        }
        CACHE.remove(position);
        CACHE.put(position, new Snapshot(ms, source, status, running, gated, now));
        if (CACHE.size() > LIMIT) {
            CACHE.remove(CACHE.keySet().iterator().next());
        }
        return true;
    }

    static Snapshot at(int x, int z, long now) {
        Snapshot snapshot = CACHE.get(CgMirror.pack(x, z));
        return snapshot != null && now - snapshot.receivedAt() <= FRESH_MS ? snapshot : null;
    }

    static void forVisible(int x0, int z0, int x1, int z1, long now, java.util.function.BiConsumer<Long, Snapshot> visitor) {
        CACHE.forEach((position, snapshot) -> {
            int x = CgMirror.unpackX(position);
            int z = CgMirror.unpackZ(position);
            if (now - snapshot.receivedAt() <= FRESH_MS && x >= x0 && x <= x1 && z >= z0 && z <= z1) {
                visitor.accept(position, snapshot);
            }
        });
    }

    static void clear() { CACHE.clear(); }
}
