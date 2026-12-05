package dev.cgmap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 命令拼装单测：覆盖 Cg 里的<b>每一条</b>命令构造方法。
 *
 * <p>为什么值得逐条钉死：这些字符串是客户端与服务端之间唯一的契约。客户端发出的
 * {@code /cg fillat g -1 -2 3 4} 必须和服务端注册的命令节点逐字对上；改一个空格、
 * 少一个 {@code cg}、把 {@code PAUSED} 写成 {@code paused}，命令就会被服务端当成
 * 聊天消息忽略——客户端只看到“按钮点了没反应”，没有异常、没有日志。
 *
 * <p>另外把“归一化/钳制”也钉住了：非法输入必须被客户端就地改正（否则服务端会报错，
 * 而玩家以为是自己点错了）。
 */
class CgCommandTest {

    @Test
    @DisplayName("面板与查询")
    void panelsAndQueries() {
        assertEquals("cg", Cg.ROOT);
        assertEquals("cg menu", Cg.panel());
        assertEquals("cg menu g1", Cg.panel("g1"));
        assertEquals("cg list", Cg.list());
        assertEquals("cg status", Cg.status());
        assertEquals("cg my", Cg.my());
        assertEquals("cg create g1", Cg.create("g1"));
        assertEquals("cg new", Cg.newGroup());
        assertEquals("cg delete g1", Cg.delete("g1"));
        assertEquals("cg copy a b", Cg.copy("a", "b"));
        assertEquals("cg merge a b", Cg.merge("a", "b"));
        assertEquals("cg undo", Cg.undo());
        assertEquals("cg undo list", Cg.undoList());
        assertEquals("cg undo 3", Cg.undoNth(3));
        // 撤销序号 1..20 钳制
        assertEquals("cg undo 1", Cg.undoNth(0));
        assertEquals("cg undo 20", Cg.undoNth(99));
        assertEquals("cg list json", Cg.listJson());
    }

    @Test
    @DisplayName("区块增删：端点归一化")
    void chunkOps() {
        assertEquals("cg addat g1 3 -4", Cg.addAt("g1", 3, -4));
        assertEquals("cg removeat g1 3 -4", Cg.removeAt("g1", 3, -4));
        assertEquals("cg toggle g 12 -3", Cg.toggle("g", 12, -3));
        assertEquals("cg fillat g -1 -2 3 4", Cg.fillAt("g", 3, 4, -1, -2));
        assertEquals("cg clear g1", Cg.clear("g1"));
        assertEquals("cg clear g1 g2", Cg.clearMany(List.of("g1", "g2")));
        assertEquals("cg removefillat g 0 0 2 2", Cg.removeFillAt("g", 0, 0, 2, 2));
        assertEquals("cg removefillat g -3 -3 1 1", Cg.removeFillAt("g", 1, 1, -3, -3));
        assertEquals("cg xorbit g 0 0 2 2", Cg.xorBit("g", 0, 0, 2, 2));
        assertEquals("cg createfill g 0 0 2 2", Cg.createFill("g", 0, 0, 2, 2));
        assertEquals("cg rename a b", Cg.rename("a", "b"));
    }

    @Test
    @DisplayName("批量状态：非法值回退 PAUSED")
    void stateAll() {
        assertEquals("cg state PAUSED g1 g2", Cg.stateAll("paused", List.of("g1", "g2")));
        assertEquals("cg state ALWAYS g", Cg.stateAll(" always ", List.of("g")));
        assertEquals("cg state PAUSED g", Cg.stateAll("??", List.of("g")));
        assertEquals("cg state PAUSED g", Cg.stateAll(null, List.of("g")));
    }

    @Test
    @DisplayName("单组状态与参数")
    void statesAndParams() {
        assertEquals("cg pause g", Cg.pause("g"));
        assertEquals("cg always g", Cg.always("g"));
        assertEquals("cg normal g", Cg.normal("g"));
        assertEquals("cg unload g", Cg.unload("g"));

        assertEquals("cg speed g 500", Cg.speed("g", 900));
        assertEquals("cg speed g 0", Cg.speed("g", -5));
        assertEquals("cg speed g 250", Cg.speed("g", 250));
        assertEquals("cg randomtick g auto", Cg.randomTick("g", "auto"));
        assertEquals("cg auto g false", Cg.auto("g", false));
        assertEquals("cg auto g true", Cg.auto("g", true));
        assertEquals("cg radius g 0", Cg.radius("g", -1));
        assertEquals("cg radius g 32", Cg.radius("g", 99));
        assertEquals("cg budget g 4096", Cg.budget("g", 9999));
        assertEquals("cg budget g 0", Cg.budget("g", -1));
        assertEquals("cg later g 1 PAUSED", Cg.later("g", 0, "PAUSED"));
        assertEquals("cg later g 86400 ALWAYS", Cg.later("g", 999_999, "ALWAYS"));
        assertEquals("cg later g off", Cg.laterOff("g"));
        assertEquals("cg map g 3 4 12", Cg.mapAt("g", 3, 4, 99));
        assertEquals("cg map g 3 4 1", Cg.mapAt("g", 3, 4, 0));
    }

    @Test
    @DisplayName("组色：空/ null 回退 none")
    void color() {
        assertEquals("cg color g none", Cg.color("g", " "));
        assertEquals("cg color g none", Cg.color("g", null));
        assertEquals("cg color g #123456", Cg.color("g", " #123456 "));
    }

    @Test
    @DisplayName("成本与日志")
    void costAndLogs() {
        assertEquals("cg cost", Cg.cost());
        assertEquals("cg cost chunk", Cg.costChunk());
        assertEquals("cg cost chunk 5 -7", Cg.costChunk(5, -7));
        assertEquals("cg cost area 0 0 16 16", Cg.costArea(0, 0, 16, 16));
        assertEquals("cg cost area 0 0 16 16 200", Cg.costArea(16, 16, 0, 0, 200));
        // speed 钳到 1..1000
        assertEquals("cg cost area 0 0 16 16 1000", Cg.costArea(0, 0, 16, 16, 2000));
        assertEquals("cg cost area 0 0 16 16 1", Cg.costArea(0, 0, 16, 16, 0));
        assertEquals("cg cost top", Cg.costTop());
        assertEquals("cg cost real on", Cg.costReal(true));
        assertEquals("cg cost real off", Cg.costReal(false));
        assertEquals("cg cost reset", Cg.costReset());
        assertEquals("cg my top", Cg.myTop());

        assertEquals("cg log page 2", Cg.logPage(2));
        assertEquals("cg log page 1", Cg.logPage(-1));
        assertEquals("cg log q 1", Cg.logQuery(0, null));
        assertEquals("cg log q 1", Cg.logQuery(1, "   "));
        assertEquals("cg log q 3 by=steve", Cg.logQuery(3, " by=steve "));
        assertEquals("cg log by steve", Cg.logBy("steve"));
        assertEquals("cg log cat all 1", Cg.logCat(null, 0));
        assertEquals("cg log cat admin 5", Cg.logCat("admin", 5));
        // n 钳到 1..100
        assertEquals("cg log cat admin 100", Cg.logCat("admin", 999));
        assertEquals("cg log find ", Cg.logFind(null));
        assertEquals("cg log find x", Cg.logFind(" x "));
        assertEquals("cg log group g1", Cg.logGroup("g1"));
        assertEquals("cg log chunk 3 -4", Cg.logChunk(3, -4));
        assertEquals("cg log since 10", Cg.logSince(10));
        assertEquals("cg log since 1", Cg.logSince(0));
        assertEquals("cg log stat", Cg.logStat());
        assertEquals("cg log export", Cg.logExport());
        assertEquals("cg log", Cg.auditLog());
    }

    @Test
    @DisplayName("分页清单")
    void paging() {
        assertEquals("cg dump g1 page 2", Cg.dumpPage("g1", 2));
        assertEquals("cg dump g1 page 1", Cg.dumpPage("g1", 0));
        assertEquals("cg admin chunks g1 page 2", Cg.chunksPage("g1", 2));
        assertEquals("cg admin chunks g1", Cg.chunksOf("g1"));
    }

    @Test
    @DisplayName("OP 管理入口")
    void admin() {
        assertEquals("cg admin", Cg.adminPanel());
        assertEquals("cg admin groups", Cg.adminGroups());
        assertEquals("cg admin newgroup", Cg.adminNewGroup());
        assertEquals("cg admin addchunk g1", Cg.adminAddChunk("g1"));
        assertEquals("cg admin removechunk g1", Cg.adminRemoveChunk("g1"));
        assertEquals("cg panel server", Cg.panelServer());
        assertEquals("cg panel group g1", Cg.panelGroup("g1"));
        assertEquals("cg panel team \"t\"", Cg.panelTeam("t"));
        assertEquals("cg top groups", Cg.topGroups());
        assertEquals("cg top chunks", Cg.topChunks());
        assertEquals("cg top teams", Cg.topTeams());
        assertEquals("cg reload", Cg.reload());
        assertEquals("cg sync", Cg.sync());
        assertEquals("cg diag", Cg.diag());
        assertEquals("cg probe 3 -4", Cg.probe(3, -4));
        assertEquals("cg debug 3 -4", Cg.chunkDebug(3, -4));
        assertEquals("cg debug cost clear", Cg.debugCostClear());
        assertEquals("cg mem", Cg.mem());
        assertEquals("cg limit chunks -5", Cg.limitChunks(-5));
        assertEquals("cg limit team 4096", Cg.limitTeam(4096));
        assertEquals("cg limit speed 100", Cg.limitSpeedCap(100));
        assertEquals("cg limit rand 2", Cg.limitRandForce(2));
    }

    @Test
    @DisplayName("配额：数字格式与模式归一化")
    void quota() {
        assertEquals("cg quota list", Cg.quotaList());
        // 整数值不补小数点，非整数保留两位
        assertEquals("cg quota set \"t\" 2", Cg.quotaSet("t", 2));
        assertEquals("cg quota set \"t\" 2.50", Cg.quotaSet("t", 2.5));
        assertEquals("cg quota add \"t\" +0.1", Cg.quotaAdd("t", "+0.1"));
        assertEquals("cg quota auto \"t\"", Cg.quotaAuto("t"));
        assertEquals("cg quota default +0.2", Cg.quotaDefault("+0.2"));
        assertEquals("cg quota pool 0", Cg.quotaPool(-3));
        assertEquals("cg quota pool 500", Cg.quotaPool(500));
        assertEquals("cg quota budget 64", Cg.quotaBudget(64));
        assertEquals("cg quota reserve 128", Cg.quotaReserve(128));

        // WARN 系列在服务端是非法值，客户端必须翻译成 SOFT
        assertEquals("cg quota mode SOFT", Cg.quotaMode("warn"));
        assertEquals("cg quota mode SOFT", Cg.quotaMode("WARNING"));
        assertEquals("cg quota mode SOFT", Cg.quotaMode("ALERT"));
        assertEquals("cg quota mode ENFORCE", Cg.quotaMode(null));
        assertEquals("cg quota mode ENFORCE", Cg.quotaMode("??"));
        assertEquals("cg quota mode OFF", Cg.quotaMode(" off "));
    }

    @Test
    @DisplayName("随机刻全局开关")
    void randomTickOps() {
        assertEquals("cg randomtick mode", Cg.randomTickGlobal());
        assertEquals("cg randomtick g", Cg.randomTickOf("g"));
        assertEquals("cg status g", Cg.statusOf("g"));
        assertEquals("cg randomtick mode FOLLOW_SPEED", Cg.randomTickMode(null));
        assertEquals("cg randomtick mode FOLLOW_SPEED", Cg.randomTickMode("bogus"));
        assertEquals("cg randomtick mode VANILLA_PARITY", Cg.randomTickMode("vanilla_parity"));
        assertEquals("cg randomtick mode OFF", Cg.randomTickMode("off"));
        assertEquals("cg randomtick max 1", Cg.randomTickMax(0));
        assertEquals("cg randomtick max 8", Cg.randomTickMax(99));
        assertEquals("cg randomtick max 5", Cg.randomTickMax(5));
    }

    @Test
    @DisplayName("队伍：名字带空格/引号要加引号并去掉内嵌引号")
    void teams() {
        assertEquals("cg team list", Cg.teamList());
        assertEquals("cg team info \"a b\"", Cg.teamInfo("a b"));
        assertEquals("cg team info \"\"", Cg.teamInfo(null));
        assertEquals("cg team create \"t\" 1", Cg.teamCreate("t", 1));
        assertEquals("cg team create \"t\" 0.50", Cg.teamCreate("t", 0.5));
        assertEquals("cg team delete \"t\"", Cg.teamDelete("t"));
        assertEquals("cg team add \"t\" steve", Cg.teamAdd("t", "steve"));
        assertEquals("cg team kick \"t\" steve", Cg.teamKick("t", "steve"));
        assertEquals("cg team join \"t\"", Cg.teamJoin("t"));
        assertEquals("cg team invite \"t\" steve", Cg.teamInvite("t", "steve"));
        assertEquals("cg team leave", Cg.teamLeave());
        assertEquals("cg team accept", Cg.teamAccept());
        assertEquals("cg team deny", Cg.teamDeny());
        assertEquals("cg team own g1 \"t\"", Cg.teamOwn("g1", "t"));
        assertEquals("cg team remove \"t\" steve", Cg.teamRemove("t", "steve"));
        // 内嵌引号被剥掉，避免把 Brigadier 的 string() 引号提前闭合
        assertEquals("cg team info \"ab\"", Cg.teamInfo("a\"b"));
    }

    @Test
    @DisplayName("申请单：数值钳制")
    void apply() {
        assertEquals("cg apply list", Cg.applyList());
        assertEquals("cg apply history", Cg.applyHistory());
        assertEquals("cg apply quota 0.10", Cg.applyQuota(0.05));
        assertEquals("cg apply quota 500", Cg.applyQuota(9999));
        assertEquals("cg apply quota 1", Cg.applyQuota(1));
        assertEquals("cg apply chunks 1", Cg.applyChunks(0));
        assertEquals("cg apply chunks 10000", Cg.applyChunks(999_999));
        assertEquals("cg apply group g1", Cg.applyGroup("g1"));
        assertEquals("cg apply approve 7", Cg.applyApprove(7L));
        assertEquals("cg apply reject 7", Cg.applyReject(7L));
        assertEquals("cg apply list json", Cg.applyListJson());
        assertEquals("cg apply approve all", Cg.applyApproveAll());
    }
}
