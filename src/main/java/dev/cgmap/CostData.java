package dev.cgmap;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * CG 自己算出来的成本快照，来自 {@code /cg cost} 的聊天回执。
 *
 * <p>CG 的服务端本来就在给它自己的组记账（{@code CostMeter}），而 {@code /cg cost}
 * 会把"合计多少 ms/tick、服务器 MSPT 多少、每个组多少 ms、随机刻/实体/方块实体/计划刻各占多少"
 * 一次性打出来。也就是说——**MsptMap 那种热力图，我们不需要改服务端就能有**，
 * 只是粒度是"组"而不是"单区块"（CG 的模型本来就是按组管理）。
 *
 * <p>这里只做解析，不做任何权威判断：数字全来自服务端回执。
 */
final class CostData {

    record GroupStat(String name, String mode, int chunks, int speed, double ms,
                     double randomMs, double entityMs, double blockEntityMs, double scheduledMs) {
    }

    private static final Pattern HEADER = Pattern.compile(
            "合计\\s*([\\d.]+)\\s*ms/tick.*?服务器\\s*MSPT\\s*([\\d.]+)\\s*/\\s*(\\d+)\\s*ms");
    private static final Pattern GROUP = Pattern.compile(
            "^(\\S+)\\s+(\\S+)\\s+(\\d+)区块\\s+(\\d+)%\\s+([\\d.]+)ms\\b(.*)$");
    private static final Pattern SOURCE = Pattern.compile("R=?\\*?([\\d.]+)\\s+E=([\\d.]+)\\s+BE=([\\d.]+)\\s+S=([\\d.]+)");
    /** /cg my top：{@code 1. g2 3区块 100% §a1.20ms ███}（颜色码夹在百分比和数字之间）。 */
    private static final Pattern MY_TOP = Pattern.compile(
            "^\\d+\\.\\s+\\S*?(\\S+)\\s+(\\d+)区块\\s+(\\d+)%\\s*\u00a7?.?\\s*([\\d.]+)ms");

    private static final Map<String, GroupStat> GROUPS = new LinkedHashMap<>();
    private static final java.util.Set<String> UNKNOWN_COSTS = new java.util.HashSet<>();
    private static boolean msptKnown;
    private static boolean budgetKnown;
    private static double totalMs;
    private static double serverMspt;
    private static double serverBudgetMs;
    private static long updatedAt;
    private static long lastFullAt;
    private static long lastFullTry;
    private static boolean real;

    private CostData() {
    }

    static void clear() {
        UNKNOWN_COSTS.clear();
        msptKnown = false;
        budgetKnown = false;
        GROUPS.clear();
        totalMs = 0;
        serverMspt = 0;
        updatedAt = 0;
        lastFullAt = 0;
        lastFullTry = 0;
    }

    static boolean hasData() {
        return updatedAt > 0;
    }

    static long updatedAt() {
        return updatedAt;
    }

    /**
     * {@code /cg cost} 这条"贵通道"还活着吗（最近 12 秒内成功解析过一次）。
     *
     * <p>为什么需要它：{@code /cg cost} 是 OP 命令，普通玩家发出去只有错误回执、
     * 永远不会有表头，于是数据会一直冻在旧值上。以前只用 {@link #hasData()} 判断，
     * 一旦 {@code /cg my top} 成功过就以为"有数据了、可以发 cost 了"，从此陷入死循环。
     */
    static boolean fullAlive(long now) {
        return lastFullAt > 0 && now - lastFullAt < 12_000L;
    }

    /** 这次该不该再探一次 {@code /cg cost}（没 OP 时每 20 秒试一次，够便宜）。 */
    static boolean shouldProbeFull(long now) {
        return now - lastFullTry > 20_000L;
    }

    static void noteFullRequest(long now) {
        lastFullTry = now;
    }

    /** 数据有多旧（毫秒）；没数据返回 -1。 */
    static long staleness(long now) {
        return updatedAt == 0 ? -1 : now - updatedAt;
    }

    static double serverMspt() {
        return serverMspt;
    }

    static double serverBudgetMs() {
        return serverBudgetMs;
    }

    static double mapMspt() { return msptKnown ? serverMspt : -1; }
    static double mapBudget() { return budgetKnown ? serverBudgetMs : -1; }

    static double mapCost(String group) {
        GroupStat value = GROUPS.get(group);
        return value == null || UNKNOWN_COSTS.contains(group) ? -1 : value.ms();
    }

    static double totalMs() {
        return totalMs;
    }

    static boolean real() {
        return real;
    }

    static GroupStat stat(String group) {
        return GROUPS.get(group);
    }

    static List<GroupStat> ranked() {
        List<GroupStat> list = new ArrayList<>(GROUPS.values());
        list.sort((a, b) -> Double.compare(b.ms(), a.ms()));
        return list;
    }

    static double maxMs() {
        double max = 0;
        for (GroupStat s : GROUPS.values()) {
            max = Math.max(max, s.ms());
        }
        return max;
    }

    /**
     * 吃一整段聊天文本（多行）。只有认出了表头才认为是成本报表，
     * 避免普通聊天误判。
     */
    static boolean feed(String plain) {
        if (plain == null || !plain.contains("ms/tick")) {
            return false;
        }
        Map<String, GroupStat> parsed = new LinkedHashMap<>();
        double total = 0;
        double mspt = 0;
        double budget = 0;
        boolean header = false;
        boolean isReal = plain.contains("精确");

        for (String raw : plain.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            Matcher h = HEADER.matcher(line);
            if (h.find()) {
                total = parse(h.group(1));
                mspt = parse(h.group(2));
                budget = parse(h.group(3));
                header = true;
                continue;
            }
            Matcher g = GROUP.matcher(line);
            if (!g.find()) {
                continue;
            }
            String name = g.group(1);
            String mode = g.group(2);
            int chunks = (int) parse(g.group(3));
            int speed = (int) parse(g.group(4));
            double ms = parse(g.group(5));
            GroupStat prev = GROUPS.get(name);
            // 同一件事：NORMAL 组在 /cg cost 表里按折算口径报 0.00ms，
            // 若照单全收就会把 1 秒通道刚刷新出来的实测值冲成 0。
            if (ms <= 0 && prev != null && prev.ms() > 0) {
                ms = prev.ms();
            }
            String rest = g.group(6) == null ? "" : g.group(6);
            double r = 0;
            double e = 0;
            double be = 0;
            double s = 0;
            Matcher src = SOURCE.matcher(rest);
            if (src.find()) {
                r = parse(src.group(1));
                e = parse(src.group(2));
                be = parse(src.group(3));
                s = parse(src.group(4));
            }
            parsed.put(name, new GroupStat(name, mode, chunks, speed, ms, r, e, be, s));
        }

        if (!header || parsed.isEmpty()) {
            return false;
        }
        GROUPS.clear();
        GROUPS.putAll(parsed);
        totalMs = total;
        UNKNOWN_COSTS.clear();
        msptKnown = budget > 0;
        budgetKnown = budget > 0;
        serverMspt = mspt;
        serverBudgetMs = budget;
        real = isReal;
        updatedAt = System.currentTimeMillis();
        lastFullAt = updatedAt;
        return true;
    }

    /**
     * 解析 {@code /cg my top}（普通玩家可用）：只有组名 / 区块数 / 速度 / ms，
     * 没有服务器 MSPT 和四类分项，所以 mspt 留 0，界面显示"—"。
     */
    static boolean feedMyTop(String plain) {
        if (plain == null || !plain.contains("区块")) {
            return false;
        }
        Map<String, GroupStat> parsed = new LinkedHashMap<>();
        for (String raw : plain.split("\n")) {
            Matcher m = MY_TOP.matcher(raw.trim());
            if (!m.find()) {
                continue;
            }
            String name = m.group(1);
            int chunks = (int) parse(m.group(2));
            int speed = (int) parse(m.group(3));
            double ms = parse(m.group(4));
            parsed.put(name, new GroupStat(name, "", chunks, speed, ms, 0, 0, 0, 0));
        }
        if (parsed.isEmpty()) {
            return false;
        }
        double sum = 0;
        for (GroupStat stat : parsed.values()) {
            sum += stat.ms();
        }
        GROUPS.clear();
        GROUPS.putAll(parsed);
        totalMs = sum;
        UNKNOWN_COSTS.clear();
        msptKnown = false;
        budgetKnown = false;
        serverMspt = 0;
        serverBudgetMs = 0;
        real = false;
        updatedAt = System.currentTimeMillis();
        return true;
    }

    /**
     * 吃 {@code /cg list json}（服务端 {@code listJsonPrint} 的一行 JSON）。
     *
     * <p>为什么加这条路：{@code /cg cost} 是给人看的整张表，一次回四条中文行，
     * 每秒拉一次会把聊天栏刷满；而 MSPT 想做到 1 秒刷新，就必须走一条"机器可读、
     * 只有一行"的通道。这条 JSON 就是。<b>它不替代 cost 表</b>——四类分项（R/E/BE/S）
     * 只有 cost 表里有，所以分项沿用上一次 cost 解析的结果。
     */
    static boolean feedJson(String plain) {
        if (plain == null) {
            return false;
        }
        String t = plain.strip();
        if (!t.startsWith("{") || !t.contains("\"groups\"")) {
            return false;
        }
        try {
            com.google.gson.JsonObject root = com.google.gson.JsonParser.parseString(t).getAsJsonObject();
            com.google.gson.JsonElement cg = root.get("cg");
            if (cg != null && !"groups".equals(cg.getAsString())) {
                return false;
            }
            Map<String, GroupStat> parsed = new LinkedHashMap<>();
            java.util.Set<String> unknown = new java.util.HashSet<>();
            double total = 0;
            com.google.gson.JsonArray arr = root.has("groups") ? root.getAsJsonArray("groups") : null;
            if (arr != null) {
                for (com.google.gson.JsonElement el : arr) {
                    com.google.gson.JsonObject o = el.getAsJsonObject();
                    String name = o.has("name") ? o.get("name").getAsString() : null;
                    if (name == null) {
                        continue;
                    }
                    CgMirror.applyGroupSnapshot(o, name);
                    GroupStat old = GROUPS.get(name);
                    if (!o.has("estMs") && !o.has("realMs")) {
                        unknown.add(name);
                    }
                    double ms = o.has("estMs") ? o.get("estMs").getAsDouble() : 0;
                    // estMs 是"折算后"的账：NORMAL（原版/未接管）组系数为 0，永远是 0.00ms。
                    // realMs 是折算前的实测开销。用 realMs 兜底，否则一堆正在跑的组看着像不吃资源。
                    double real = o.has("realMs") ? o.get("realMs").getAsDouble() : 0;
                    if (ms <= 0 && real > 0) {
                        ms = real;
                    }
                    double r = 0;
                    double e = 0;
                    double be = 0;
                    double s = 0;
                    if (o.has("sources")) {
                        com.google.gson.JsonObject src = o.getAsJsonObject("sources");
                        r = num(src, "randomMs");
                        e = num(src, "entityMs");
                        be = num(src, "blockEntityMs");
                        s = num(src, "scheduledMs");
                    } else if (old != null) {
                        // 这条通道不给分项：沿用上一次 /cg cost 的分项，别把面板打成全 0
                        r = old.randomMs();
                        e = old.entityMs();
                        be = old.blockEntityMs();
                        s = old.scheduledMs();
                    }
                    int chunks = o.has("chunks") ? o.get("chunks").getAsInt() : (old == null ? 0 : old.chunks());
                    int speed = o.has("speed") ? o.get("speed").getAsInt() : (old == null ? 100 : old.speed());
                    String mode = o.has("label") ? o.get("label").getAsString() : (old == null ? "" : old.mode());
                    parsed.put(name, new GroupStat(name, mode, chunks, speed, ms, r, e, be, s));
                    total += ms;
                }
            }
            if (parsed.isEmpty()) {
                return false;
            }
            GROUPS.clear();
            GROUPS.putAll(parsed);
            UNKNOWN_COSTS.clear();
            UNKNOWN_COSTS.addAll(unknown);
            // 合计优先用服务端给的那个（= 各组 estMs 之和，与 /cg cost 表头同一个数）。
            // 自己累加会掺进上面"realMs 兜底"的行，面板合计就和聊天里的表头对不上。
            if (root.has("totalMs")) {
                totalMs = root.get("totalMs").getAsDouble();
            } else {
                totalMs = total;
            }
            msptKnown = root.has("mspt");
            budgetKnown = root.has("budgetMs");
            serverMspt = root.has("mspt") ? root.get("mspt").getAsDouble() : 0;
            serverBudgetMs = root.has("budgetMs") ? root.get("budgetMs").getAsDouble() : 50;
            real = true;
            updatedAt = System.currentTimeMillis();
            lastFullAt = updatedAt;
            return true;
        } catch (Throwable t2) {
            return false;
        }
    }

    private static double num(com.google.gson.JsonObject o, String key) {
        return o != null && o.has(key) ? o.get(key).getAsDouble() : 0;
    }

    /**
     * 成本的人话写法：两位数的小数会把 46µs 压成 "0.00ms"，看起来像"这个组不耗资源"，
     * 实际是它耗得太少、被四舍五入了。低于 0.1ms 一律换成整数微秒。
     */
    static String msText(double ms) {
        if (ms <= 0) {
            return "0";
        }
        if (ms < 0.1) {
            return String.format(java.util.Locale.ROOT, "%.0fµs", ms * 1000.0);
        }
        return String.format(java.util.Locale.ROOT, "%.2fms", ms);
    }

    private static double parse(String s) {
        try {
            return Double.parseDouble(s.trim());
        } catch (Throwable t) {
            return 0;
        }
    }

    // ---------------------------------------------------------------- 配色

    /**
     * 成本档位（毫秒/tick）。**绝对阈值，不按当前最贵的组归一化**——
     * 归一化会让"全服都只有 0.02ms"和"全服都 2ms"画出一模一样的红点，
     * 看不出到底有多糟。这里的档位对应实际观感：
     * <ul>
     *   <li>&lt; 0.05ms：几乎免费（一个区块的随机刻量级）</li>
     *   <li>0.05–0.15："便宜"，十个这样也能扛</li>
     *   <li>0.15–0.35：开始值得注意</li>
     *   <li>0.35–0.80：单个组吃掉可观预算</li>
     *   <li>&ge; 0.80ms：一个组就吃掉 50ms 预算的 1.6% 以上，明显偏重</li>
     * </ul>
     */
    static final double[] HEAT_BANDS = {0.05, 0.15, 0.35, 0.80};
    static final int[] HEAT_COLORS = {
            0xFF3DDC97, 0xFFA8D84B, 0xFFF5C044, 0xFFFF8A4C, 0xFFFF5A5A
    };
    static final String[] HEAT_LABELS = {"<0.05", "0.05", "0.15", "0.35", ">=0.80"};

    /** 成本 → 颜色（绝对档位）。 */
    static int heatColor(double ms) {
        for (int i = 0; i < HEAT_BANDS.length; i++) {
            if (ms < HEAT_BANDS[i]) {
                return HEAT_COLORS[i];
            }
        }
        return HEAT_COLORS[HEAT_COLORS.length - 1];
    }

    /** 档位序号（0..4），图例高亮当前档位用。 */
    static int heatBand(double ms) {
        for (int i = 0; i < HEAT_BANDS.length; i++) {
            if (ms < HEAT_BANDS[i]) {
                return i;
            }
        }
        return HEAT_COLORS.length - 1;
    }
}
