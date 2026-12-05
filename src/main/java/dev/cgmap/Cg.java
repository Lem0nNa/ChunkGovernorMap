package dev.cgmap;

/**
 * 命令层：<b>全模组唯一</b>拼装 /cg 命令字符串的地方。
 *
 * <p>设计约束（来自 ChunkGovernor 的设计意图）：
 * <ul>
 *   <li>本模组只发包，不读写服务端数据、不绕过权限；服务端始终是唯一权威。</li>
 *   <li>每条命令都对应 ChunkGovernor 的一个已存在子命令，不做"私有协议"。</li>
 *   <li>移植到其他版本 / 其他同类服务端模组时，只需要改这个文件。</li>
 * </ul>
 *
 * <p>参数约定（与 chunkgroups 命令树一致）：
 * <ul>
 *   <li>组名是 Brigadier {@code word()}：不能含空格。</li>
 *   <li>{@code addat/removeat/toggle/fillat/fill} 里的 x/z 是<b>区块坐标</b>，不是方块坐标。</li>
 * </ul>
 */
public final class Cg {
    /** ChunkGovernor 的命令根。历史上叫 chunkgroups，显示名是 ChunkGovernor。 */
    public static final String ROOT = "cg";

    private Cg() {
    }

    private static String q(String group) {
        // word() 不允许空格；这里只做最后一道保险，不做任何"聪明"的转义。
        return group;
    }

    // ---------------------------------------------------------------- 面板 / 查询

    public static String panel() {
        return ROOT + " menu";
    }

    public static String panel(String group) {
        return ROOT + " menu " + q(group);
    }

    public static String list() {
        return ROOT + " list";
    }

    public static String status() {
        return ROOT + " status";
    }

    public static String myGroups() {
        return ROOT + " my groups";
    }

    public static String my() {
        return ROOT + " my";
    }

    // ---------------------------------------------------------------- 组

    public static String create(String name) {
        return ROOT + " create " + q(name);
    }

    /** 服务端自动取名 g1、g2…… */
    public static String newGroup() {
        return ROOT + " new";
    }

    public static String delete(String group) {
        return ROOT + " delete " + q(group);
    }

    /** copy：把 source 的区块复制到 target（target 必须已存在）。 */
    public static String copy(String source, String target) {
        return ROOT + " copy " + q(source) + " " + q(target);
    }

    /** merge：把 source 并入 target（BulkCommands 的参数顺序就是 source 在前）。 */
    public static String merge(String source, String target) {
        return ROOT + " merge " + q(source) + " " + q(target);
    }

    public static String undo() {
        return ROOT + " undo";
    }

    // ---------------------------------------------------------------- 区块（x/z 为区块坐标）

    public static String addAt(String group, int cx, int cz) {
        return ROOT + " addat " + q(group) + " " + cx + " " + cz;
    }

    public static String removeAt(String group, int cx, int cz) {
        return ROOT + " removeat " + q(group) + " " + cx + " " + cz;
    }

    public static String toggle(String group, int cx, int cz) {
        return ROOT + " toggle " + q(group) + " " + cx + " " + cz;
    }

    /** 矩形批量加入；坐标会自动归一化成 min/max。 */
    public static String fillAt(String group, int x1, int z1, int x2, int z2) {
        int ax = Math.min(x1, x2);
        int bx = Math.max(x1, x2);
        int az = Math.min(z1, z2);
        int bz = Math.max(z1, z2);
        return ROOT + " fillat " + q(group) + " " + ax + " " + az + " " + bx + " " + bz;
    }

    /** 清空整组（服务端会 push 一条 undo 记录）。 */
    public static String clear(String group) {
        return ROOT + " clear " + q(group);
    }

    /** 批量清空：{@code /cg clear g1 g2 g3}（服务端 greedyString）。 */
    public static String clearMany(java.util.List<String> groups) {
        return ROOT + " clear " + String.join(" ", groups.stream().map(Cg::q).toList());
    }

    /** 矩形移除：{@code /cg removefillat}（服务端最多 4096 格，一条命令顶几千条 removeat）。 */
    public static String removeFillAt(String group, int x1, int z1, int x2, int z2) {
        return ROOT + " removefillat " + q(group) + " " + normRect(x1, z1, x2, z2);
    }

    /** 选区翻转：本组的删掉、空闲的加进来。 */
    public static String xorBit(String group, int x1, int z1, int x2, int z2) {
        return ROOT + " xorbit " + q(group) + " " + normRect(x1, z1, x2, z2);
    }

    /** 建组即填充（服务端原子操作：填充失败会把组回滚掉）。 */
    public static String createFill(String name, int x1, int z1, int x2, int z2) {
        return ROOT + " createfill " + q(name) + " " + normRect(x1, z1, x2, z2);
    }

    /** 批量状态：{@code /cg state PAUSED g1 g2}（{@code *} = 当前维度我能管的全部）。 */
    public static String stateAll(String state, java.util.List<String> groups) {
        String v = state == null ? "PAUSED" : state.trim().toUpperCase(java.util.Locale.ROOT);
        if (!v.equals("PAUSED") && !v.equals("ALWAYS") && !v.equals("NORMAL") && !v.equals("UNLOADED")) {
            v = "PAUSED";
        }
        return ROOT + " state " + v + " " + String.join(" ", groups.stream().map(Cg::q).toList());
    }

    /** 改名：区块/状态/速度/颜色原样带过去。 */
    public static String rename(String from, String to) {
        return ROOT + " rename " + q(from) + " " + q(to);
    }

    /** 组色：{@code #RRGGBB} 或 {@code none}（回到按名字散列）。 */
    public static String color(String group, String hex) {
        String v = hex == null || hex.isBlank() ? "none" : hex.trim();
        return ROOT + " color " + q(group) + " " + v;
    }

    /** 取消已排的定时切换。 */
    public static String laterOff(String group) {
        return ROOT + " later " + q(group) + " off";
    }

    /** 任意中心出图（服务端聊天里那张可点的字符地图）。 */
    public static String mapAt(String group, int cx, int cz, int radius) {
        int r = Math.max(1, Math.min(12, radius));
        return ROOT + " map " + q(group) + " " + cx + " " + cz + " " + r;
    }

    private static String normRect(int x1, int z1, int x2, int z2) {
        return Math.min(x1, x2) + " " + Math.min(z1, z2) + " " + Math.max(x1, x2) + " " + Math.max(z1, z2);
    }

    // ---------------------------------------------------------------- 占用查询（OP）

    /** 单区块占用；不传坐标时服务端用玩家所在区块。 */
    public static String costChunk() {
        return ROOT + " cost chunk";
    }

    public static String costChunk(int cx, int cz) {
        return ROOT + " cost chunk " + cx + " " + cz;
    }

    /** 区域占用；speedPercent 省略时按 100% 口径。 */
    public static String costArea(int x1, int z1, int x2, int z2) {
        return ROOT + " cost area " + normRect(x1, z1, x2, z2);
    }

    public static String costArea(int x1, int z1, int x2, int z2, int speedPercent) {
        int s = Math.max(1, Math.min(1000, speedPercent));
        return ROOT + " cost area " + normRect(x1, z1, x2, z2) + " " + s;
    }

    // ---------------------------------------------------------------- 完整日志（OP）

    public static String logPage(int page) {
        return ROOT + " log page " + Math.max(1, page);
    }

    /**
     * 统一日志查询：{@code /cg log q <page> [spec]}。
     *
     * <p>spec 的词二选一：{@code cat=/by=/group=/chunk=x,z/since=} 或裸文字（全文包含）。
     * 客户端日志页把"人 / 组 / 区块 / 关键词"四个框拼成 spec 一次发出去，服务端负责过滤与分页。
     */
    public static String logQuery(int page, String spec) {
        String s = spec == null ? "" : spec.trim();
        return ROOT + " log q " + Math.max(1, page) + (s.isEmpty() ? "" : " " + s);
    }

    /** 只看某个操作者（玩家名）的日志。 */
    public static String logBy(String name) {
        return ROOT + " log by " + q(name);
    }

    public static String logCat(String cat, int n) {
        return ROOT + " log cat " + (cat == null ? "all" : cat) + " " + Math.max(1, Math.min(100, n));
    }

    public static String logFind(String text) {
        String t = text == null ? "" : text.trim();
        return ROOT + " log find " + t;
    }

    public static String logGroup(String group) {
        return ROOT + " log group " + q(group);
    }

    public static String logChunk(int cx, int cz) {
        return ROOT + " log chunk " + cx + " " + cz;
    }

    public static String logSince(int minutes) {
        return ROOT + " log since " + Math.max(1, minutes);
    }

    public static String logStat() {
        return ROOT + " log stat";
    }

    public static String logExport() {
        return ROOT + " log export";
    }

    /** 组区块清单的第 n 页（每页 200）——任何玩家可用的全量通道（服务端 /cg dump）。 */
    public static String dumpPage(String group, int page) {
        return ROOT + " dump " + q(group) + " page " + Math.max(1, page);
    }

    /** 组区块清单的第 n 页（每页 200，OP 通道）。 */
    public static String chunksPage(String group, int page) {
        return ROOT + " admin chunks " + q(group) + " page " + Math.max(1, page);
    }

    // ---------------------------------------------------------------- P3 补充

    public static String undoList() {
        return ROOT + " undo list";
    }

    public static String undoNth(int n) {
        return ROOT + " undo " + Math.max(1, Math.min(20, n));
    }

    public static String listJson() {
        return ROOT + " list json";
    }

    public static String applyListJson() {
        return ROOT + " apply list json";
    }

    public static String applyApproveAll() {
        return ROOT + " apply approve all";
    }

    // ---------------------------------------------------------------- 状态

    public static String pause(String group) {
        return ROOT + " pause " + q(group);
    }

    /** resume 等价于 always（服务端实现如此），这里显式用 always，语义更准。 */
    public static String always(String group) {
        return ROOT + " always " + q(group);
    }

    public static String normal(String group) {
        return ROOT + " normal " + q(group);
    }

    public static String unload(String group) {
        return ROOT + " unload " + q(group);
    }

    // ---------------------------------------------------------------- 参数

    /** percent: 0..500 */
    public static String speed(String group, int percent) {
        int p = Math.max(0, Math.min(500, percent));
        return ROOT + " speed " + q(group) + " " + p;
    }

    /** value: "auto" | "0" | "1" | "2" | "4" (上限受服务端 randomtick max 限制) */
    public static String randomTick(String group, String value) {
        return ROOT + " randomtick " + q(group) + " " + value;
    }

    /** 邻近激活（pause 时"有人靠近才跑"）。 */
    public static String auto(String group, boolean on) {
        return ROOT + " auto " + q(group) + " " + on;
    }

    /** chunks: 0..32，0 = 默认(sim+2) */
    public static String radius(String group, int chunks) {
        int r = Math.max(0, Math.min(32, chunks));
        return ROOT + " radius " + q(group) + " " + r;
    }

    /** chunks: 0..4096，0 = 不限 */
    public static String budget(String group, int chunks) {
        int b = Math.max(0, Math.min(4096, chunks));
        return ROOT + " budget " + q(group) + " " + b;
    }

    /** state: PAUSED | ALWAYS | NORMAL | UNLOADED */
    /** 成本报表：合计 ms/tick、服务器 MSPT、每组 ms 与四类耗时。 */
    public static String cost() {
        return ROOT + " cost";
    }

    /** 某组的全部区块坐标（OP）。用于补全归属，热力图需要它。 */
    public static String chunksOf(String group) {
        return ROOT + " admin chunks " + q(group);
    }

    /** 普通玩家也能用的组消耗排行（/cg cost 需要 OP）。 */
    public static String myTop() {
        return ROOT + " my top";
    }

    /** 最贵的组排行（OP）。 */
    public static String costTop() {
        return ROOT + " cost top";
    }

    /** 真实成本计时开关（OP）。开=逐组精确计时，关=近似。 */
    public static String costReal(boolean on) {
        return ROOT + " cost real " + (on ? "on" : "off");
    }

    /** 清空成本采样（OP）。改过速度/状态后想立刻看新数据时用。 */
    public static String costReset() {
        return ROOT + " cost reset";
    }

    public static String later(String group, int seconds, String state) {
        int s = Math.max(1, Math.min(86400, seconds));
        return ROOT + " later " + q(group) + " " + s + " " + state;
    }

    // ---------------------------------------------------------------- OP 管理（全部需要权限等级 ≥2）

    /** 服务端总览面板（组占用 / MSPT / 预留 / 可分配 / 队伍数…）。 */
    public static String adminPanel() {
        return ROOT + " admin";
    }

    public static String adminGroups() {
        return ROOT + " admin groups";
    }

    /** server 队面板（不限额度的组都在这里）。 */
    public static String panelServer() {
        return ROOT + " panel server";
    }

    /** 单个组的面板（{@code /cg panel group <组>}，OP 或组主人可用）。 */
    public static String panelGroup(String group) {
        return ROOT + " panel group " + q(group);
    }

    /** 单个队伍的面板（{@code /cg panel team <队>}）。 */
    public static String panelTeam(String team) {
        return ROOT + " panel team " + quoted(team);
    }

    /** 在脚下区块建一个 server 队的组（名字 srv_x_z），并把它加进去。 */
    public static String adminNewGroup() {
        return ROOT + " admin newgroup";
    }

    /** 把脚下区块加进指定组（server 队专用入口，等价 addat 但会重绘 server 面板）。 */
    public static String adminAddChunk(String group) {
        return ROOT + " admin addchunk " + q(group);
    }

    public static String adminRemoveChunk(String group) {
        return ROOT + " admin removechunk " + q(group);
    }

    public static String topGroups() {
        return ROOT + " top groups";
    }

    public static String topChunks() {
        return ROOT + " top chunks";
    }

    public static String topTeams() {
        return ROOT + " top teams";
    }

    public static String auditLog() {
        return ROOT + " log";
    }

    public static String reload() {
        return ROOT + " reload";
    }

    public static String sync() {
        return ROOT + " sync";
    }

    public static String diag() {
        return ROOT + " diag";
    }

    /** 排查某个区块为什么没加载：{@code /cg probe <x> <z>}（区块坐标，OP）。 */
    public static String probe(int cx, int cz) {
        return ROOT + " probe " + cx + " " + cz;
    }

    /** 区块的完整状态（含 status 字符串），{@code /cg debug <x> <z>}。 */
    public static String chunkDebug(int cx, int cz) {
        return ROOT + " debug " + cx + " " + cz;
    }

    /** 堆内存快照（会触发一次 GC）。 */
    public static String mem() {
        return ROOT + " mem";
    }

    /** 清掉 {@code /cg debug cost} 注入的成本守护。 */
    public static String debugCostClear() {
        return ROOT + " debug cost clear";
    }

    /** 单组区块上限，n ≤ 0 表示不限。 */
    public static String limitChunks(int n) {
        return ROOT + " limit chunks " + n;
    }

    /** 单队区块上限，n ≤ 0 表示不限。 */
    public static String limitTeam(int n) {
        return ROOT + " limit team " + n;
    }

    /**
     * 一刀切"关掉超频"：所有 speed &gt; cap 的组降到 cap，低于上限的不动（只降不升）。
     * 服务端侧就是 {@code /cg limit speed <cap>}。
     */
    public static String limitSpeedCap(int cap) {
        return ROOT + " limit speed " + cap;
    }

    /** 一刀切"随机刻归一"：所有 randomTicks != n 的组改成 n（auto = -1 也算不等于）。 */
    public static String limitRandForce(int n) {
        return ROOT + " limit rand " + n;
    }

    // ---------------------------------------------------------------- 配额

    public static String quotaList() {
        return ROOT + " quota list";
    }

    public static String quotaSet(String team, double ms) {
        return ROOT + " quota set " + quoted(team) + " " + num(ms);
    }

    /** delta 形如 +0.1 / -1 / 10（服务端自己解析符号）。 */
    public static String quotaAdd(String team, String delta) {
        return ROOT + " quota add " + quoted(team) + " " + delta;
    }

    /** 改回"默认额度 × 人数"。 */
    public static String quotaAuto(String team) {
        return ROOT + " quota auto " + quoted(team);
    }

    /** value 支持 +0.2 / -0.2 / 2.5 这种相对写法。 */
    public static String quotaDefault(String value) {
        return ROOT + " quota default " + value;
    }

    public static String quotaPool(int ms) {
        return ROOT + " quota pool " + Math.max(0, ms);
    }

    public static String quotaBudget(int ms) {
        return ROOT + " quota budget " + Math.max(0, ms);
    }

    public static String quotaReserve(int ms) {
        return ROOT + " quota reserve " + Math.max(0, ms);
    }

    /**
     * mode: {@code OFF | SOFT | ENFORCE}（服务端是 {@code QuotaMode.valueOf(raw.toUpperCase())}）。
     *
     * <p><b>没有 WARN。</b>旧界面上写的是 WARN，发出去会被服务端拒绝
     * （"模式只支持 off / soft / enforce"），所以这里统一归一化：
     * WARN/WARNING 一律翻译成 SOFT，其余非法值退回 ENFORCE。
     */
    public static String quotaMode(String mode) {
        String v = mode == null ? "ENFORCE" : mode.trim().toUpperCase(java.util.Locale.ROOT);
        if (v.equals("WARN") || v.equals("WARNING") || v.equals("ALERT")) {
            v = "SOFT";
        }
        if (!v.equals("OFF") && !v.equals("SOFT") && !v.equals("ENFORCE")) {
            v = "ENFORCE";
        }
        return ROOT + " quota mode " + v;
    }

    /** 服务端当前的随机刻模式与上限（OP）：{@code /cg randomtick mode} 不带参数就是查询。 */
    public static String randomTickGlobal() {
        return ROOT + " randomtick mode";
    }

    /** mode: FOLLOW_SPEED | VANILLA_PARITY | OFF（服务端 {@code Mode.valueOf}）。 */
    public static String randomTickMode(String mode) {
        String v = mode == null ? "FOLLOW_SPEED" : mode.trim().toUpperCase(java.util.Locale.ROOT);
        if (!v.equals("FOLLOW_SPEED") && !v.equals("VANILLA_PARITY") && !v.equals("OFF")) {
            v = "FOLLOW_SPEED";
        }
        return ROOT + " randomtick mode " + v;
    }

    /** n: 1..8，组内 {@code randomtick} 的上限（默认 5）。 */
    public static String randomTickMax(int n) {
        int v = Math.max(1, Math.min(8, n));
        return ROOT + " randomtick max " + v;
    }

    /** 某组当前随机刻档位（服务端会顺带打印全局 mode/max）。 */
    public static String randomTickOf(String group) {
        return ROOT + " randomtick " + q(group);
    }

    /** 某个组的服务端状态原文（不限当前所在区块，比 /cg status 更准）。 */
    public static String statusOf(String group) {
        return ROOT + " status " + q(group);
    }

    // ---------------------------------------------------------------- 队伍

    public static String teamList() {
        return ROOT + " team list";
    }

    public static String teamInfo(String team) {
        return ROOT + " team info " + quoted(team);
    }

    public static String teamCreate(String name, double ms) {
        return ROOT + " team create " + quoted(name) + " " + num(ms);
    }

    public static String teamDelete(String name) {
        return ROOT + " team delete " + quoted(name);
    }

    public static String teamAdd(String team, String player) {
        return ROOT + " team add " + quoted(team) + " " + player;
    }

    public static String teamKick(String team, String player) {
        return ROOT + " team kick " + quoted(team) + " " + player;
    }

    public static String teamJoin(String team) {
        return ROOT + " team join " + quoted(team);
    }

    /** 邀请某人进队（服务端不限 OP，但要求你有权管这个队）。 */
    public static String teamInvite(String team, String player) {
        return ROOT + " team invite " + quoted(team) + " " + player;
    }

    /** 离开当前队伍（个人队会自动重建）。 */
    public static String teamLeave() {
        return ROOT + " team leave";
    }

    public static String teamAccept() {
        return ROOT + " team accept";
    }

    public static String teamDeny() {
        return ROOT + " team deny";
    }

    /** 把某个组改挂到另一个队伍（OP）：{@code team own <组> "<队>"}。 */
    public static String teamOwn(String group, String team) {
        return ROOT + " team own " + q(group) + " " + quoted(team);
    }

    /** 静默移除（踢人但不通知）：{@code team remove <队> <玩家>}。 */
    public static String teamRemove(String team, String player) {
        return ROOT + " team remove " + quoted(team) + " " + player;
    }

    // ---------------------------------------------------------------- 申请单

    public static String applyList() {
        return ROOT + " apply list";
    }

    /** 申请更多配额：ms 0.1..500（服务端 doubleArg 硬限）。 */
    public static String applyQuota(double ms) {
        double v = Math.max(0.1, Math.min(500.0, ms));
        return ROOT + " apply quota " + num(v);
    }

    /** 申请更多区块：n 1..10000。 */
    public static String applyChunks(int n) {
        int v = Math.max(1, Math.min(10000, n));
        return ROOT + " apply chunks " + v;
    }

    /** 申请把一个组转成自己的（审批后由 OP 处理）。 */
    public static String applyGroup(String group) {
        return ROOT + " apply group " + q(group);
    }

    public static String applyHistory() {
        return ROOT + " apply history";
    }

    public static String applyApprove(long id) {
        return ROOT + " apply approve " + id;
    }

    public static String applyReject(long id) {
        return ROOT + " apply reject " + id;
    }

    /** 队伍名可能带空格，服务端的参数是 string()，所以统一加引号。 */
    private static String quoted(String team) {
        return "\"" + (team == null ? "" : team.replace("\"", "")) + "\"";
    }

    private static String num(double v) {
        if (v == Math.rint(v)) {
            return String.valueOf((long) v);
        }
        return String.format(java.util.Locale.ROOT, "%.2f", v);
    }
}
