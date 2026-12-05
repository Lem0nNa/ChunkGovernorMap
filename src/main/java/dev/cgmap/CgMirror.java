package dev.cgmap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 客户端本地镜像。
 *
 * <p><b>它不是权威数据。</b> 三条来源，优先级从高到低：
 * <ol>
 *   <li>解析服务端 {@code /cg menu} 的 13×13 点击地图（服务端自己把归属编码进了
 *       {@code ClickEvent.RunCommand}，这是官方暴露的、不是逆向出来的通道）；</li>
 *   <li>解析 {@code /cg list} 的组名与标签；</li>
 *   <li>记录待处理命令与回执，用于显示发送进度。</li>
 * </ol>
 *
 * <p>界面上必须显示"上次同步时间"，否则玩家会把镜像当成真相。
 */
public final class CgMirror {

    /** 单个组在客户端的可见状态。字段来自服务端文本。 */
    public static final class Group {
        public final String name;
        /** 服务端 modeLabel 原文：未加载 / 暂停·冻结 / 冻结 / 常加载 / 运行 / 准备中 / 原版 */
        public String label = "?";
        String configuredMode;
        public int speedPercent = 100;
        public boolean speedKnown;
        /** -1 = auto */
        public int randomTicks = -1;
        boolean randomTicksKnown;
        /** 组内区块总数。优先用服务端报的数；服务端没报过时是本地乐观值。 */
        public int chunkCount;
        /** chunkCount 是否来自服务端（false = 我们自己数的，可能不准）。 */
        public boolean countKnown;
        public int budgetChunks;
        public boolean budgetKnown;
        public boolean autoActivate;
        /** PAUSED 的激活半径（区块数）；0=默认。 */
        public int nearRadius = 2;
        boolean radiusKnown;
        boolean activateKnown;
        /** 归属队伍（/cg cost 里"队="那一列；控制台组是 server）。 */
        public String owner = "server";
        /** 已知的区块。大组通常只有一部分（面板只给 13×13、/cg admin chunks 只给前 200）。 */
        public final Set<Long> chunks = new LinkedHashSet<>();
        /** 已知区块是不是全量（否则界面要写成"已知 M / 共 N"）。 */
        public boolean chunksComplete;
        /** 服务端指定的组色（{@code /cg color}，null = 按名字散列）。 */
        public String color = null;

        Group(String name) {
            this.name = name;
        }

        String modeText() {
            return configuredMode == null ? "未同步" : switch (configuredMode) {
                case "PAUSED" -> "暂停";
                case "ALWAYS" -> "常载";
                case "NORMAL" -> "原版";
                case "UNLOADED" -> "卸载";
                default -> "未同步";
            };
        }

        String runtimeText() {
            return switch (label == null ? "" : label) {
                case "运行", "常加载" -> "运行";
                case "暂停·冻结", "冻结" -> "冻结";
                case "未加载", "准备中" -> label;
                default -> "未同步";
            };
        }
    }

    static void applyGroupSnapshot(com.google.gson.JsonObject row, String name) {
        if (!row.has("dim") || !dimension.equals(row.get("dim").getAsString())) {
            return;
        }
        Group group = ensure(name);
        if (row.has("state")) {
            String state = row.get("state").getAsString();
            if (java.util.Set.of("PAUSED", "NORMAL", "ALWAYS", "UNLOADED").contains(state)) {
                group.configuredMode = state;
            }
        }
        if (row.has("label")) group.label = row.get("label").getAsString();
        if (row.has("owner")) group.owner = row.get("owner").getAsString();
        if (row.has("chunks")) {
            group.chunkCount = row.get("chunks").getAsInt();
            group.countKnown = true;
        }
        if (row.has("speed")) {
            group.speedPercent = row.get("speed").getAsInt();
            group.speedKnown = true;
        }
        if (row.has("budget")) {
            group.budgetChunks = row.get("budget").getAsInt();
            group.budgetKnown = true;
        }
        if (row.has("randomTicks")) {
            group.randomTicks = row.get("randomTicks").getAsInt();
            group.randomTicksKnown = true;
        }
        if (row.has("radius")) {
            group.nearRadius = row.get("radius").getAsInt();
            group.radiusKnown = true;
        }
        if (row.has("color")) {
            group.color = row.get("color").getAsString();
        }
        if (row.has("activate")) {
            group.autoActivate = row.get("activate").getAsBoolean();
            group.activateKnown = true;
        }
    }

    /** 待处理批次，仅用于关联服务端回执。 */
    public static final class PendingFill {
        final String group;
        final int expectedCells;
        final long sentAt;

        PendingFill(String group, int expectedCells) {
            this.group = group;
            this.expectedCells = expectedCells;
            this.sentAt = System.currentTimeMillis();
        }
    }

    private static final Map<String, Group> GROUPS = new LinkedHashMap<>();
    private static final java.util.NavigableMap<Long, String> OWNER = new java.util.TreeMap<>(
            java.util.Comparator.<Long>comparingInt(CgMirror::unpackZ).thenComparingInt(CgMirror::unpackX));

    private static final Map<Long, Boolean> CONFIRMED_VACANT = new LinkedHashMap<>(256, 0.75f, true);
    private static boolean listedDimension;

    private static String putOwner(long key, String owner) {
        CONFIRMED_VACANT.remove(key);
        return OWNER.put(key, owner);
    }

    static boolean confirmedVacant(int x, int z) {
        long key = pack(x, z);
        return !OWNER.containsKey(key) && CONFIRMED_VACANT.containsKey(key);
    }

    static void markDimensionListed() {
        listedDimension = true;
    }

    @FunctionalInterface
    interface OwnedCell {
        void accept(int x, int z, String owner);
    }

    static void forOwned(int x0, int z0, int x1, int z1, OwnedCell action) {
        Long next = OWNER.ceilingKey(pack(Integer.MIN_VALUE, z0));
        while (next != null) {
            int z = unpackZ(next);
            if (z > z1) {
                break;
            }
            OWNER.subMap(pack(x0, z), true, pack(x1, z), true)
                    .forEach((cell, owner) -> action.accept(unpackX(cell), z, owner));
            if (z == Integer.MAX_VALUE) {
                break;
            }
            next = OWNER.ceilingKey(pack(Integer.MIN_VALUE, z + 1));
        }
    }
    private static final Deque<PendingFill> FILLS = new ArrayDeque<>();
    private static String focused;
    private static long lastSyncMillis;
    private static String dimension = "";
    private static Object levelIdentity;
    private static Object connectionIdentity;
    private static String lastServerMsg;
    private static long lastServerMsgAt;
    private static int lastServerMsgKind;
    /** 本次批量填充已确认加入的格数（多条 fillat 累加，别让玩家只看到最后一批的 48）。 */
    private static int fillAddedTotal;

    /** 本次操作"选区有多少格"，以及其中"已属于别的组"的格数 —— 只用于把回执讲清楚。 */
    private static int expectWanted;
    private static int expectForeign;

    // ---------------------------------------------------------------- 全量下发

    /**
     * 全量同步的页队列：组名 → {下一页码, 总页数, 是否在途}。
     *
     * <p>为什么要这个：服务端 {@code /cg admin chunks <组> page <n>} 一页 200 格，
     * 一个 3000 格的组有 15 页。以前客户端只发第 1 页，于是"组有 3000 格、地图上只知道 200 格"，
     * 远处那一片根本没有归属。现在收到第 p/n 页就登记下一页，一路拉到底（这就是"全量下发"）。
     */
    /** 分页缓冲：把同一轮的各页坐标攒起来，最后一页一次性重建本组（清掉幽灵格）。 */
    private static final java.util.Map<String, java.util.List<long[]>> PAGE_BUF = new java.util.HashMap<>();

    private static final java.util.Map<String, PageRequest> PAGES = new java.util.HashMap<>();
    private static final java.util.Set<String> FAILED_PAGES = new java.util.HashSet<>();

    private static final class PageRequest {
        private final int page;
        private int attempts;
        private boolean queued;
        private long sentAt;

        private PageRequest(int page) {
            this.page = page;
        }
    }

    /** 已经拉全的组：避免每帧重复排第 1 页把队列打成死循环。 */
    private static final java.util.Set<String> DONE = new java.util.HashSet<>();

    /** 开始新一轮全量：清掉"已拉全"标记，所有已知组从第 1 页重来。 */
    public static void enqueueAllChunks() {
        PAGES.clear();
        FAILED_PAGES.clear();
        DONE.clear();
        for (String name : GROUPS.keySet()) {
            PAGES.put(name, new PageRequest(1));
        }
    }

    /** 组列表回来之后，把"这次才出现的组"补进队列（不然新组永远是红的）。 */
    public static void enqueueMissing() {
        for (String name : GROUPS.keySet()) {
            if (!DONE.contains(name) && !PAGES.containsKey(name) && !FAILED_PAGES.contains(name)) {
                PAGES.put(name, new PageRequest(1));
            }
        }
    }

    /** 上一次对账的时间（reconcile 每秒最多一次）。 */
    private static long lastReconcile;

    /**
     * 以"服务端全量 dump"为准，把 OWNER 收敛一次——专门清幽灵格。
     *
     * <p>为什么需要它：dump 是"服务端此刻的全量真相"，但客户端以前只做加法——
     * {@link #mergeChunks} 只清"OWNER 等于本组"的旧格，{@link #markFree} 只清"OWNER 等于本组"。
     * 于是一格如果曾经被写成 {@link #FOREIGN}（13×13 地图消息覆盖过），后来它在服务端被 toggle 掉、
     * 或者它本来属于别的组而那个格被移走了，客户端就<b>没有任何路径</b>把它删掉：
     * 它继续有底色和描边，看上去像"凭空多出来的第三个组"。
     *
     * <p>安全前提（不满足就只读不做）：没有在飞的页、且每个组的区块都拉到了最后一页。
     * 否则"数据还没到"会被误判成"这格不属于任何人"，正确格子反而被抹掉。
     */
    public static int reconcile() {
        if (pendingPages() > 0) {
            return 0;
        }
        for (Group g : GROUPS.values()) {
            if (!g.chunksComplete) {
                return 0;
            }
        }
        java.util.Map<Long, String> truth = new java.util.HashMap<>();
        for (Group g : GROUPS.values()) {
            for (Long key : g.chunks) {
                truth.putIfAbsent(key, g.name);
            }
        }
        // 组全被删时也要清（否则"删干净的组"会以幽灵形式留在图上）；但一次 /cg list 都没回来时不动。
        if (truth.isEmpty() && lastSyncMillis == 0) {
            return 0;
        }
        int removed = 0;
        boolean canRemoveForeign = listedDimension && Op.allowed();
        java.util.Iterator<java.util.Map.Entry<Long, String>> it = OWNER.entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry<Long, String> e = it.next();
            if (!truth.containsKey(e.getKey()) && (!FOREIGN.equals(e.getValue()) || canRemoveForeign)) {
                it.remove();
                FOREIGN_SYM.remove(e.getKey());
                removed++;
            }
        }
        int filled = 0;
        for (java.util.Map.Entry<Long, String> e : truth.entrySet()) {
            String cur = OWNER.get(e.getKey());
            if ((cur == null || FOREIGN.equals(cur)) && !CONFIRMED_VACANT.containsKey(e.getKey())) {
                putOwner(e.getKey(), e.getValue());
                filled++;
            }
        }
        if (removed > 0 || filled > 0) {
            CgMapClient.LOGGER.info("镜像对账：清掉 " + removed + " 个幽灵格，补回 " + filled + " 格");
        }
        lastReconcile = System.currentTimeMillis();
        return removed;
    }

    /** 每帧调一次：条件满足就（最多每秒一次）做全量对账。 */
    public static void maybeReconcile() {
        long now = System.currentTimeMillis();
        if (now - lastReconcile < 1000L) {
            return;
        }
        lastReconcile = now;
        reconcile();
    }

    /** 收到某组第 {@code page}/{@code pages} 页：还有后续就登记下一页，到底了就标记拉全。 */
    public static void notePages(String group, int page, int pages) {
        if (page < pages) {
            PAGES.put(group, new PageRequest(page + 1));
        } else {
            PAGES.remove(group);
            FAILED_PAGES.remove(group);
            DONE.add(group);
        }
    }

    static void pageSent(String command) {
        if (!command.startsWith(Cg.ROOT + " dump ")) {
            return;
        }
        for (var entry : PAGES.entrySet()) {
            PageRequest request = entry.getValue();
            if (command.equals(Cg.dumpPage(entry.getKey(), request.page))) {
                request.queued = false;
                request.sentAt = System.currentTimeMillis();
                request.attempts++;
                return;
            }
        }
    }

    public static String[] takeNextPage() {
        long now = System.currentTimeMillis();
        var entries = PAGES.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            PageRequest request = entry.getValue();
            if (request.queued || request.sentAt != 0 && now - request.sentAt < 5000) {
                continue;
            }
            if (request.attempts >= 2) {
                FAILED_PAGES.add(entry.getKey());
                PAGE_BUF.remove(entry.getKey());
                entries.remove();
                continue;
            }
            request.queued = true;
            return new String[]{entry.getKey(), Integer.toString(request.page)};
        }
        return null;
    }

    static int failedPages() {
        return FAILED_PAGES.size();
    }

    /** 还有没有没拉完的页（状态栏显示"同步中"用）。 */
    public static boolean pagesPending() {
        return !PAGES.isEmpty();
    }

    /** 还有几组的页没拉完（点选时给玩家一句"同步中，还有 N 组"）。 */
    public static int pendingPages() {
        return PAGES.size();
    }

    /** 静默拉区块坐标期间置位：解析照做，但不要弹答案面板（见 ChunkMapScreen.syncGroupChunks）。 */
    private static long quietUntil;

    public static void beginQuietSync(long ms) {
        quietUntil = System.currentTimeMillis() + ms;
    }

    public static boolean quiet() {
        return System.currentTimeMillis() < quietUntil;
    }
    public static void beginExpect(int wanted, int foreign) {
        expectWanted = Math.max(0, wanted);
        expectForeign = Math.max(0, foreign);
    }

    private CgMirror() {
    }

    // ---------------------------------------------------------------- 坐标打包

    public static long pack(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
    }

    public static int unpackX(long key) {
        return (int) (key >> 32);
    }

    public static int unpackZ(long key) {
        return (int) key;
    }

    // ---------------------------------------------------------------- 组

    public static Group group(String name) {
        return name == null ? null : GROUPS.get(name);
    }

    public static Group ensure(String name) {
        return GROUPS.computeIfAbsent(name, Group::new);
    }

    /**
     * 服务端的单行回执 → 立刻对齐镜像。
     *
     * <p>为什么要有这个：以前 {@code /cg pause x} 只回一行 "paused x"，解析器不认，
     * 镜像就得等下一次 {@code /cg list}（最多十几秒）才刷新。这段时间里
     * <b>服务端已经冻结了，客户端还显示"原版"</b>——正好就是玩家报的那个现象。
     *
     * @return true = 这条回执被认领了（调用方可以据此跳过其它解析）
     */
    public static boolean ackState(String name, String mode) {
        Group group = group(name);
        if (group == null || mode == null) {
            return false;
        }
        group.configuredMode = mode;
        touchSync();
        return true;
    }

    /** 速度回执对齐（{@code speed g = 175%}）。 */
    public static boolean ackSpeed(String name, int percent) {
        Group group = group(name);
        if (group == null) {
            return false;
        }
        group.speedPercent = percent;
        group.speedKnown = true;
        touchSync();
        return true;
    }

    public static Collection<Group> groups() {
        return GROUPS.values();
    }

    public static List<String> names() {
        return new ArrayList<>(GROUPS.keySet());
    }

    public static boolean known(String name) {
        return GROUPS.containsKey(name);
    }

    public static void removeGroup(String name) {
        GROUPS.remove(name);
        OWNER.values().removeIf(name::equals);
        FILLS.removeIf(f -> f.group.equals(name));
        // 分页请求也要一起清：不清的话 takeNextPage 会一直为空组重发 /cg admin chunks，
        // 服务端只会回"没有这个组"，客户端每 4 秒重试一次，直到关掉游戏。
        PAGES.remove(name);
        PAGE_BUF.remove(name);
        DONE.remove(name);
        if (name.equals(focused)) {
            focused = null;
        }
    }

    public static void clearAll() {
        GROUPS.clear();
        OWNER.clear();
        CONFIRMED_VACANT.clear();
        listedDimension = false;
        FILLS.clear();
        PAGES.clear();
        FAILED_PAGES.clear();
        PAGE_BUF.clear();
        DONE.clear();
        FOREIGN_SYM.clear();
        focused = null;
        lastSyncMillis = 0;
        dimension = "";
        lastServerMsg = null;
        lastServerMsgKind = 0;
        lastFillMessage = null;
        lastFillFailed = false;
        expectWanted = 0;
        expectForeign = 0;
        // 换世界/服务器 = 权限可能完全不同，重新判断一次
        Op.reset();
    }

    // ---------------------------------------------------------------- 焦点

    public static String focused() {
        return focused;
    }

    public static void focus(String name) {
        focused = name;
    }

    /** 焦点组不存在时自动落到第一个组，避免"打开地图什么都没有"。 */
    public static String focusedOrFirst() {
        if (focused != null && GROUPS.containsKey(focused)) {
            return focused;
        }
        focused = GROUPS.isEmpty() ? null : GROUPS.keySet().iterator().next();
        return focused;
    }

    // ---------------------------------------------------------------- 区块归属

    public static String ownerOf(int cx, int cz) {
        return OWNER.get(pack(cx, cz));
    }

    public static boolean owns(String group, int cx, int cz) {
        if (group == null) {
            return false;
        }
        Guard g = Guard.of(group);
        return g != null && g.set.contains(pack(cx, cz));
    }

    /** 供渲染用的只读句柄，避免每格都查两次 map。 */
    public record Guard(Set<Long> set) {
        static Guard of(String group) {
            Group g = GROUPS.get(group);
            return g == null ? null : new Guard(g.chunks);
        }
    }

    /**
     * 用服务端给的"整组区块列表"更新归属。
     *
     * <p>{@code /cg admin chunks <组>} 一次最多只报 200 个（后面跟一句"… 还有 N 个未显示"），
     * 以前的实现拿它<b>整体替换</b>，于是大组一查就只剩 200 格，组计数也被改写成 200。
     * 现在：完整的才替换，被截断的只做<b>合并</b>，绝不改总数（总数只信 /cg list 与面板首行）。
     */
    public static void setChunks(String group, List<long[]> cells, boolean truncated) {
        if (group == null || (truncated && cells.isEmpty())) {
            return;
        }
        Group g = ensure(group);
        if (!truncated) {
            for (Long key : new ArrayList<>(g.chunks)) {
                if (group.equals(OWNER.get(key))) {
                    OWNER.remove(key);
                }
            }
            g.chunks.clear();
        } else {
            // 截断：只补，不清。否则地图上大组会凭空缩水成 200 格
            cells = new ArrayList<>(cells);
            List<long[]> novel = new ArrayList<>();
            for (long[] c : cells) {
                long key = pack((int) c[0], (int) c[1]);
                String who = OWNER.get(key);
                if (who == null || FOREIGN.equals(who) || group.equals(who)) {
                    novel.add(c);
                }
            }
            cells = novel;
        }
        for (long[] c : cells) {
            long key = pack((int) c[0], (int) c[1]);
            g.chunks.add(key);
            putOwner(key, group);
        }
        if (!truncated) {
            g.chunksComplete = true;
            g.chunkCount = g.chunks.size();
            g.countKnown = true;
        }
        touchSync();
    }

    /**
     * 分页合并：{@code /cg admin chunks <组> page <n>} 一页页拉回来，逐页并进已有集合。
     *
     * @param lastPage 是不是最后一页——是的话把"已知区块"标成全量
     */
    /**
     * 分页合并：中间页先并进镜像（地图能立刻看到进度），**最后一页用全部页的并集重建**。
     *
     * <p>为什么必须重建：以前最后一页只把 {@code chunksComplete} 置 true，旧格一个都不删。
     * 于是"组里删掉一格 → 客户端还留着那一格 → 地图上多一个幽灵块，而且它和真格子连在一起，
     * 外边界被撑成一大片"。现在最后一页统一"先清本组旧格、再填入本次全部页"，
     * 幽灵格与服务端不一致的地方就自动消失。
     */
    public static void mergeChunks(String group, List<long[]> cells, int page, int pages, int total) {
        if (group == null) {
            return;
        }
        Group g = ensure(group);
        List<long[]> buf = PAGE_BUF.computeIfAbsent(group, k -> new ArrayList<>());
        if (page <= 1) {
            // 新的一轮从第一页开始：丢掉上一轮没走完的半截数据
            buf.clear();
        }
        buf.addAll(cells);
        boolean last = page >= pages;
        if (!last) {
            for (long[] c : cells) {
                long key = pack((int) c[0], (int) c[1]);
                String who = OWNER.get(key);
                if (who == null || FOREIGN.equals(who) || group.equals(who)) {
                    g.chunks.add(key);
                    putOwner(key, group);
                }
            }
            if (!g.countKnown) {
                g.chunkCount = g.chunks.size();
            }
            touchSync();
            return;
        }
        // 最后一页：本组旧格全清（只清"确实归本组"的，别动别人的），再用并集重填
        for (Long key : new ArrayList<>(g.chunks)) {
            if (group.equals(OWNER.get(key))) {
                OWNER.remove(key);
            }
        }
        g.chunks.clear();
        for (long[] c : buf) {
            long key = pack((int) c[0], (int) c[1]);
            String who = OWNER.get(key);
            if (who == null || FOREIGN.equals(who) || group.equals(who)) {
                g.chunks.add(key);
                putOwner(key, group);
            }
        }
        PAGE_BUF.remove(group);
        g.chunksComplete = true;
        g.countKnown = true;
        // 服务端标题里的 N 是权威值；坐标集合拿不全时至少数量是对的
        g.chunkCount = total > 0 ? total : g.chunks.size();
        touchSync();
    }

    public static void markOwned(String group, int cx, int cz) {
        if (group == null) {
            return;
        }
        long key = pack(cx, cz);
        String prev = putOwner(key, group);
        Group g = ensure(group);
        boolean novel = prev == null || !prev.equals(group);
        if (novel) {
            g.chunks.add(key);
            // 已经被 /cg list 或面板首行"校准"过的总数是服务端权威值，不能再自己加减，
            // 否则"先读 24（服务端值）再解析 13×13 地图里同样这 24 格"就会翻倍成 48。
            if (!g.countKnown) {
                g.chunkCount++;
            }
            // 从别的组"抢"过来的格子，对方的总数也要减，否则两边加起来不等于服务端
            if (prev != null) {
                Group old = GROUPS.get(prev);
                if (old != null) {
                    old.chunks.remove(key);
                    if (!old.countKnown) {
                        old.chunkCount = Math.max(0, old.chunkCount - 1);
                    }
                }
            }
        } else {
            g.chunks.add(key);
        }
    }

    public static void markFree(String group, int cx, int cz) {
        long key = pack(cx, cz);
        String prev = OWNER.get(key);
        OWNER.remove(key);
        Group g = GROUPS.get(group);
        if (g != null && g.chunks.remove(key) && group.equals(prev) && !g.countKnown) {
            g.chunkCount = Math.max(0, g.chunkCount - 1);
        }
    }

    /** 服务端地图里 "X" 表示这块属于别的组，但我们不知道是哪个组。 */
    public static final String FOREIGN = "\u0000other";

    /**
     * 服务端在 13×13 地图里给"别的组"用的颜色符号（§c/§b/§6/§d/§9/§2/§5/§4 之一）。
     *
     * <p>25 个组不可能都叫得出名字时，服务端至少给每组一个稳定色号，客户端就能画出
     * "这片是 A 组、那片是 B 组"，而不是满屏一个红。
     */
    private static final java.util.Map<Long, Character> FOREIGN_SYM = new java.util.HashMap<>();

    public static void markForeign(int cx, int cz) {
        markForeign(cx, cz, 'c');
    }

    /**
     * 服务端在 13×13 地图里明确画了"空闲"（`#`）——这是<b>权威</b>的"这一格不属于任何组"。
     *
     * <p>以前这种格子只走 {@code markFree(当前面板的组)}，也就是"只清我这个组的标记"，
     * 于是 {@link #FOREIGN}（地图色号写进去、没有名字的那种）永远不会被清：
     * 点选从 A 切到 B 时，B 的面板刷新会先把这格按旧数据画出来，等一秒后的对账才删掉 ——
     * 玩家看到的就是"幽灵闪一下"。
     *
     * <p>现在按地图说的办：无条件清掉这一格的归属（和颜色符号）。
     */
    public static void markVacant(int cx, int cz) {
        long key = pack(cx, cz);
        String prev = OWNER.remove(key);
        FOREIGN_SYM.remove(key);
        CONFIRMED_VACANT.put(key, Boolean.TRUE);
        if (CONFIRMED_VACANT.size() > 16_384) {
            CONFIRMED_VACANT.remove(CONFIRMED_VACANT.keySet().iterator().next());
        }
        for (Group group : GROUPS.values()) {
            if (group.chunks.remove(key) && !group.countKnown) {
                group.chunkCount = Math.max(0, group.chunkCount - 1);
            }
        }
        if (prev != null) {
            vacantCleared++;
            CgMapClient.LOGGER.debug("地图说 {},{} 空闲，清掉镜像里的 {}", cx, cz, prev);
        }
    }

    /** 这次会话里"被地图明确说成空闲、因而清掉的归属"次数（排查幽灵用）。 */
    private static int vacantCleared;

    public static int vacantCleared() {
        return vacantCleared;
    }

    public static void markForeign(int cx, int cz, char symbol) {
        markForeign(cx, cz, symbol, null);
    }

    static void markForeign(int cx, int cz, char symbol, String panelGroup) {
        long key = pack(cx, cz);
        FOREIGN_SYM.put(key, symbol);
        // 已经知道真实组名时不要退回 FOREIGN：13×13 地图消息是粗粒度的（只给颜色符号），
        // 它每开一次面板就会把全量 dump 拉到的真名覆盖掉，结果就是"点同一格，有时能切组、有时切不动"。
        String prev = OWNER.get(key);
        if (prev != null && !FOREIGN.equals(prev)) {
            if (!prev.equals(panelGroup)) {
                return;
            }
            Group former = GROUPS.get(prev);
            if (former != null && former.chunks.remove(key) && !former.countKnown) {
                former.chunkCount = Math.max(0, former.chunkCount - 1);
            }
        }
        putOwner(key, FOREIGN);
    }

    public static char foreignSymbol(int cx, int cz) {
        Character c = FOREIGN_SYM.get(pack(cx, cz));
        return c == null ? 'c' : c;
    }

    /** 乐观更新：矩形加入。 */
    public static void markRect(String group, int x1, int z1, int x2, int z2) {
        int ax = Math.min(x1, x2);
        int bx = Math.max(x1, x2);
        int az = Math.min(z1, z2);
        int bz = Math.max(z1, z2);
        for (int x = ax; x <= bx; x++) {
            for (int z = az; z <= bz; z++) {
                markOwned(group, x, z);
            }
        }
    }

    // ---------------------------------------------------------------- 批量填充记账

    /**
     * 记录 fillat 批次的预期增量，用于匹配服务端回执。
     *
     * @param group 目标组（必须已存在）
     * @return 待回执批次
     */
    public static PendingFill pushFill(String group, int x1, int z1, int x2, int z2) {
        int ax = Math.min(x1, x2);
        int bx = Math.max(x1, x2);
        int az = Math.min(z1, z2);
        int bz = Math.max(z1, z2);
        Group known = group(group);
        int expected = 0;
        for (int x = ax; x <= bx; x++) {
            for (int z = az; z <= bz; z++) {
                long key = pack(x, z);
                if (OWNER.get(key) == null && (known == null || !known.chunks.contains(key))) {
                    expected++;
                }
            }
        }
        if (FILLS.isEmpty()) {
            fillAddedTotal = 0;
        }
        PendingFill fill = new PendingFill(group, expected);
        FILLS.addLast(fill);
        return fill;
    }

    static void fillSent(String command) {
        if (!command.startsWith(Cg.ROOT + " fillat ")) {
            return;
        }
        String[] fields = command.split(" ");
        if (fields.length != 7) {
            return;
        }
        try {
            pushFill(fields[2], Integer.parseInt(fields[3]), Integer.parseInt(fields[4]),
                    Integer.parseInt(fields[5]), Integer.parseInt(fields[6]));
        } catch (NumberFormatException ignored) {
            // The server handles invalid commands.
        }
    }

    static void expireFills(long now) {
        boolean expired = FILLS.removeIf(fill -> now - fill.sentAt >= 12_000);
        if (expired) {
            lastFillMessage = "部分批次未收到回执，请刷新核对区块归属";
            lastFillFailed = true;
        }
    }

    /**
     * 服务端回执：{@code added N chunk(s)} 或拒绝原因。
     *
     * @return 被中止的组名（失败时其余排队批次一并撤销）；没有失败返回 null
     */
    public static String fillReply(int added, boolean failed, String raw) {
        String result = applyFillReply(added, failed, raw);
        lastFillMessage = lastServerMsg;
        lastFillFailed = lastServerMsgKind == 2;
        return result;
    }

    private static String applyFillReply(int added, boolean failed, String raw) {
        PendingFill fill = FILLS.pollFirst();
        if (failed) {
            String group = fill == null ? null : fill.group;
            int dropped = 0;
            int droppedCells = 0;
            if (group != null) {
                // 配额/上限是"整队"的限制：后面还没发的批次必然同样被拒，
                // 与其刷一屏同样的报错，不如一次退干净
                for (PendingFill rest : new ArrayList<>(FILLS)) {
                    if (rest.group.equals(group)) {
                        FILLS.remove(rest);
                        dropped++;
                        droppedCells += rest.expectedCells;
                    }
                }
            }
            int wanted = (fill == null ? 0 : fill.expectedCells) + droppedCells;
            lastServerMsg = compactError(raw, dropped, wanted);
            lastServerMsgAt = System.currentTimeMillis();
            lastServerMsgKind = 2;
            return group;
        }
        if (fill != null && added == 0) {
            // "没有新增区块"：报告服务器无变更。
            lastServerMsg = "服务端没有新增区块（选区已属于别的组或已在本组）";
            lastServerMsgAt = System.currentTimeMillis();
            lastServerMsgKind = 2;
            return fill.group;
        }
        if (fill != null && added < fill.expectedCells) {
            // 部分接受时只报告回执数量，坐标由后续同步提供。
            lastServerMsg = "已加入 " + added + " / " + fill.expectedCells + " 格（其余被跳过）";
            lastServerMsgAt = System.currentTimeMillis();
            lastServerMsgKind = 1;
            return null;
        }
        if (added > 0) {
            if (fill == null) {
                // createfill 这种"一条命令建组+填充"没有排队批次可对账。
                // 以前它照样走进下面的累计分支：本次只加了 12 格，却显示"已加入 69 格"
                // （69 = 历史累计 + 12）。没有批次就直接报本次数量。
                StringBuilder sb = new StringBuilder("服务端已加入 ").append(added).append(" 格");
                if (expectWanted > added) {
                    sb.append("（选区 ").append(expectWanted).append(" 格");
                    if (expectForeign > 0) {
                        sb.append("，其中 ").append(expectForeign).append(" 格已属于别的组");
                    }
                    sb.append("）");
                }
                lastServerMsg = sb.toString();
                lastServerMsgAt = System.currentTimeMillis();
                lastServerMsgKind = 1;
                expectWanted = 0;
                expectForeign = 0;
                return null;
            }
            fillAddedTotal += added;
            lastServerMsg = "已加入 " + fillAddedTotal + " 格"
                    + (FILLS.isEmpty() ? "（完成）" : "，还剩 " + FILLS.size() + " 批");
            lastServerMsgAt = System.currentTimeMillis();
            lastServerMsgKind = 1;
        }
        return null;
    }

    /**
     * 把服务端的长篇拒绝压缩成一行能读的结论。
     *
     * <p>界面顶部的条很窄（尤其 GUI 缩放 3 时只有 400 多像素），直接贴原文会正好截断在
     * "再加 48 …"这种没用的位置。这里把关键数字提到前面：配额多少、够几格、撤了几批。
     */
    private static String compactError(String raw, int dropped, int wantedChunks) {
        String tail = dropped > 0 ? "（其余 " + dropped + " 批已撤销）" : "";
        try {
            if (raw.contains("超出队伍配额")) {
                Double quota = number(raw, "配额\\s*([0-9.]+)\\s*ms");
                if (quota != null) {
                    int slots = (int) Math.floor(quota / 0.25);
                    return "队伍配额不足：配额 " + fmt(quota) + "ms ≈ " + slots + " 格"
                            + (wantedChunks > 0 ? "，本次 " + wantedChunks + " 格" : "") + tail;
                }
                return "队伍配额不足（请让管理员 /cg quota set 提高）" + tail;
            }
            if (raw.contains("区域太大")) {
                return "选区太大：服务端单次上限 4096 格（已按 64 格拆批）" + tail;
            }
        } catch (Throwable ignored) {
        }
        return raw + tail;
    }

    private static Double number(String raw, String regex) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(regex).matcher(raw);
        return m.find() ? Double.valueOf(m.group(1)) : null;
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    static String lastFillMessage() {
        return lastFillMessage;
    }

    static boolean lastFillFailed() {
        return lastFillFailed;
    }

    private static String lastFillMessage;
    private static boolean lastFillFailed;

    public static int pendingFills() {
        return FILLS.size();
    }

    /** 界面顶部的服务端回执（null = 没有）。失败停留更久，够玩家读完原因。 */
    public static String lastServerMsg() {
        if (lastServerMsg == null) {
            return null;
        }
        long ttl = lastServerMsgKind == 2 ? 60_000L : 12_000L;
        if (System.currentTimeMillis() - lastServerMsgAt > ttl) {
            return null;
        }
        return lastServerMsg;
    }

    /** 1 = 成功，2 = 失败/警告。 */
    public static int lastServerMsgKind() {
        return lastServerMsgKind;
    }

    public static void noteServerMsg(String text, int kind) {
        lastServerMsg = text;
        lastServerMsgAt = System.currentTimeMillis();
        lastServerMsgKind = kind;
    }

    /** 乐观更新：矩形移除。 */
    public static void clearRect(String group, int x1, int z1, int x2, int z2) {
        int ax = Math.min(x1, x2);
        int bx = Math.max(x1, x2);
        int az = Math.min(z1, z2);
        int bz = Math.max(z1, z2);
        for (int x = ax; x <= bx; x++) {
            for (int z = az; z <= bz; z++) {
                markFree(group, x, z);
            }
        }
    }

    public static void clearGroup(String group) {
        Group g = GROUPS.get(group);
        if (g == null) {
            return;
        }
        for (Long key : new ArrayList<>(g.chunks)) {
            OWNER.remove(key);
        }
        g.chunks.clear();
        g.chunkCount = 0;
        g.chunksComplete = true;
        g.countKnown = true;
        FILLS.removeIf(f -> f.group.equals(group));
    }

    // ---------------------------------------------------------------- 同步元信息

    public static void touchSync() {
        lastSyncMillis = System.currentTimeMillis();
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client == null ? null : client.level;
        if (level != null) {
            dimension = level.dimension().identifier().toString();
        }
    }

    public static long lastSyncMillis() {
        return lastSyncMillis;
    }

    public static String dimension() {
        return dimension;
    }

    /** 换世界 / 换维度就清空，别把上个存档的组带过来。 */
    public static void checkWorld() {
        Minecraft client = Minecraft.getInstance();
        var level = client == null ? null : client.level;
        var connection = client == null ? null : client.getConnection();
        boolean changedServer = connection != connectionIdentity;
        if (level != levelIdentity || changedServer) {
            levelIdentity = level;
            connectionIdentity = connection;
            clearAll();
            CostData.clear();
            ChunkReport.clear();
            ServerAnswer.clear();
            if (changedServer) {
                Cmd.reset();
            } else {
                Cmd.discardWorldCommands();
            }
        }
    }

    /** 仿服务端 /cg new 的取名规则：第一个空闲的 gN。 */
    public static String predictNewName() {
        int i = 1;
        while (GROUPS.containsKey("g" + i)) {
            i++;
            if (i > 9999) {
                return "g";
            }
        }
        return "g" + i;
    }

    /** tooltip 用：区块坐标 + 该区块中心的方块坐标。 */
    public static String describeCell(int cx, int cz) {
        return cx + ", " + cz + "  (" + (cx * 16 + 8) + ", " + (cz * 16 + 8) + ")";
    }
}

