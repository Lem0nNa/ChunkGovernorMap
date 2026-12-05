package dev.cgmap;

import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class CommandCatalogScreen extends Screen {
    private enum Category {
        MAP("地图与机器组"), PLAYER("玩家／队伍与申请"), ADMIN("OP 管理");

        final String label;

        Category(String label) {
            this.label = label;
        }
    }

    private record Entry(Category category, String syntax, String description, String example) {
    }

    private static final List<Entry> ENTRIES = List.of(
            new Entry(Category.MAP, "menu [组]",
                    "原生菜单", Cg.panel()),
            new Entry(Category.MAP, "menu <组>",
                    "原生机器组菜单", Cg.panel("g1")),
            new Entry(Category.MAP, "list",
                    "刷新列表", Cg.list()),
            new Entry(Category.MAP, "list json",
                    "结构化列表", Cg.listJson()),
            new Entry(Category.MAP, "status",
                    "脚下状态", Cg.status()),
            new Entry(Category.MAP, "status <组>",
                    "指定组状态", Cg.statusOf("g1")),
            new Entry(Category.MAP, "panel group <组>",
                    "机器组详情", Cg.panelGroup("g1")),
            new Entry(Category.MAP, "dump <组> page <页>",
                    "组区块清单，每页 200", Cg.dumpPage("g1",1)),
            new Entry(Category.MAP, "map <组> <cx> <cz> <半径>",
                    "原生字符地图，半径 1–12", Cg.mapAt("g1",-4,0,4)),
            new Entry(Category.MAP, "create <组>",
                    "命名建组", Cg.create("g1")),
            new Entry(Category.MAP, "new",
                    "自动命名建组", Cg.newGroup()),
            new Entry(Category.MAP, "createfill <组> <x1> <z1> <x2> <z2>",
                    "原子建组，最多 4096 格", Cg.createFill("g1",-4,0,4,4)),
            new Entry(Category.MAP, "delete <组>",
                    "危险 · 删除组", Cg.delete("g1")),
            new Entry(Category.MAP, "rename <旧组> <新组>",
                    "重命名 · 目录说明", Cg.rename("g1","g2")),
            new Entry(Category.MAP, "color <组> <#RRGGBB|none>",
                    "颜色 · 目录说明", Cg.color("g1","#79A982")),
            new Entry(Category.MAP, "copy <源组> <目标组>",
                    "复制组区块", Cg.copy("g1","g2")),
            new Entry(Category.MAP, "merge <源组> <目标组>",
                    "危险 · 源组合并入目标组", Cg.merge("g1","g2")),
            new Entry(Category.MAP, "addat <组> <cx> <cz>",
                    "单格编辑", Cg.addAt("g1",-4,0)),
            new Entry(Category.MAP, "removeat <组> <cx> <cz>",
                    "单格编辑", Cg.removeAt("g1",-4,0)),
            new Entry(Category.MAP, "toggle <组> <cx> <cz>",
                    "单格编辑", Cg.toggle("g1",-4,0)),
            new Entry(Category.MAP, "fillat <组> <x1> <z1> <x2> <z2>",
                    "矩形编辑，端点包含", Cg.fillAt("g1",-4,0,4,4)),
            new Entry(Category.MAP, "removefillat <组> <x1> <z1> <x2> <z2>",
                    "矩形编辑，端点包含", Cg.removeFillAt("g1",-4,0,4,4)),
            new Entry(Category.MAP, "xorbit <组> <x1> <z1> <x2> <z2>",
                    "矩形编辑，端点包含", Cg.xorBit("g1",-4,0,4,4)),
            new Entry(Category.MAP, "clear <组> [更多组]",
                    "危险 · 清空并保留组", Cg.clearMany(List.of("g1","g2"))),
            new Entry(Category.MAP, "undo",
                    "撤销", Cg.undo()),
            new Entry(Category.MAP, "undo list",
                    "撤销列表 · 目录说明", Cg.undoList()),
            new Entry(Category.MAP, "undo <1–20>",
                    "按编号撤销 · 目录说明", Cg.undoNth(1)),
            new Entry(Category.MAP, "pause <组>",
                    "PAUSED 模式", Cg.pause("g1")),
            new Entry(Category.MAP, "always <组>",
                    "ALWAYS 模式", Cg.always("g1")),
            new Entry(Category.MAP, "normal <组>",
                    "NORMAL 模式", Cg.normal("g1")),
            new Entry(Category.MAP, "unload <组>",
                    "UNLOADED 模式", Cg.unload("g1")),
            new Entry(Category.MAP, "state <状态> <组…|*>",
                    "危险 · 批量切换模式", Cg.stateAll("PAUSED",List.of("*"))),
            new Entry(Category.MAP, "later <组> <秒> <状态>",
                    "定时 1–86400 秒", Cg.later("g1",60,"PAUSED")),
            new Entry(Category.MAP, "later <组> off",
                    "取消定时", Cg.laterOff("g1")),
            new Entry(Category.MAP, "speed <组> <0–500>",
                    "执行速度百分比", Cg.speed("g1",75)),
            new Entry(Category.MAP, "randomtick <组> [auto|整数]",
                    "组随机刻设置", Cg.randomTick("g1","auto")),
            new Entry(Category.MAP, "randomtick <组>",
                    "查询组随机刻", Cg.randomTickOf("g1")),
            new Entry(Category.MAP, "auto <组> <true|false>",
                    "邻近激活", Cg.auto("g1",true)),
            new Entry(Category.MAP, "radius <组> <0–32>",
                    "激活半径，0 为默认", Cg.radius("g1",4)),
            new Entry(Category.MAP, "budget <组> <0–4096>",
                    "区块预算，0 为不限", Cg.budget("g1",64)),
            new Entry(Category.MAP, "my top",
                    "个人成本排行", Cg.myTop()),
            new Entry(Category.MAP, "top groups",
                    "机器组排行", Cg.topGroups()),
            new Entry(Category.PLAYER, "my",
                    "个人与队伍概览", Cg.my()),
            new Entry(Category.PLAYER, "my groups",
                    "个人可见机器组", Cg.myGroups()),
            new Entry(Category.PLAYER, "team list",
                    "队伍目录", Cg.teamList()),
            new Entry(Category.PLAYER, "team info <队>",
                    "队伍信息 · 服务端授权", Cg.teamInfo("河湾队")),
            new Entry(Category.PLAYER, "panel team <队>",
                    "队伍面板 · 服务端授权", Cg.panelTeam("河湾队")),
            new Entry(Category.PLAYER, "team join <队>",
                    "加入队伍", Cg.teamJoin("河湾队")),
            new Entry(Category.PLAYER, "team leave",
                    "危险 · 离开当前队伍", Cg.teamLeave()),
            new Entry(Category.PLAYER, "team invite <队> <玩家>",
                    "邀请 · 服务端授权", Cg.teamInvite("河湾队","Alex")),
            new Entry(Category.PLAYER, "team accept",
                    "接受邀请", Cg.teamAccept()),
            new Entry(Category.PLAYER, "team deny",
                    "拒绝邀请", Cg.teamDeny()),
            new Entry(Category.PLAYER, "apply list",
                    "申请列表", Cg.applyList()),
            new Entry(Category.PLAYER, "apply list json",
                    "结构化申请列表", Cg.applyListJson()),
            new Entry(Category.PLAYER, "apply history",
                    "申请历史", Cg.applyHistory()),
            new Entry(Category.PLAYER, "apply quota <0.1–500>",
                    "申请毫秒配额", Cg.applyQuota(2.5)),
            new Entry(Category.PLAYER, "apply chunks <1–10000>",
                    "申请区块数量", Cg.applyChunks(128)),
            new Entry(Category.PLAYER, "apply group <组>",
                    "提交组申请", Cg.applyGroup("g1")),
            new Entry(Category.PLAYER, "apply approve <id>",
                    "OP · 批准指定申请", Cg.applyApprove(1042)),
            new Entry(Category.PLAYER, "apply reject <id>",
                    "OP · 驳回指定申请", Cg.applyReject(1042)),
            new Entry(Category.PLAYER, "apply approve all",
                    "OP · 危险 · 全部批准", Cg.applyApproveAll()),
            new Entry(Category.ADMIN, "admin",
                    "管理总览", Cg.adminPanel()),
            new Entry(Category.ADMIN, "admin groups",
                    "管理组清单", Cg.adminGroups()),
            new Entry(Category.ADMIN, "panel server",
                    "服务器队伍面板", Cg.panelServer()),
            new Entry(Category.ADMIN, "admin newgroup",
                    "脚下新建服务器组", Cg.adminNewGroup()),
            new Entry(Category.ADMIN, "admin addchunk <组>",
                    "加入脚下区块", Cg.adminAddChunk("g1")),
            new Entry(Category.ADMIN, "admin removechunk <组>",
                    "移除脚下区块", Cg.adminRemoveChunk("g1")),
            new Entry(Category.ADMIN, "admin chunks <组> [page <页>]",
                    "管理员组清单", Cg.chunksPage("g1",1)),
            new Entry(Category.ADMIN, "top chunks",
                    "区块排行", Cg.topChunks()),
            new Entry(Category.ADMIN, "top teams",
                    "队伍排行", Cg.topTeams()),
            new Entry(Category.ADMIN, "cost",
                    "全服成本", Cg.cost()),
            new Entry(Category.ADMIN, "cost top",
                    "高成本排行", Cg.costTop()),
            new Entry(Category.ADMIN, "cost chunk [cx cz]",
                    "区块成本", Cg.costChunk(-4,0)),
            new Entry(Category.ADMIN, "cost area <x1> <z1> <x2> <z2> [速度]",
                    "区域估算，速度 1–1000", Cg.costArea(-4,0,4,4,100)),
            new Entry(Category.ADMIN, "cost real <on|off>",
                    "真实成本计时", Cg.costReal(true)),
            new Entry(Category.ADMIN, "cost reset",
                    "危险 · 重置采样", Cg.costReset()),
            new Entry(Category.ADMIN, "randomtick mode",
                    "查询全局随机刻", Cg.randomTickGlobal()),
            new Entry(Category.ADMIN, "randomtick mode <FOLLOW_SPEED|VANILLA_PARITY|OFF>",
                    "设置全局随机刻", Cg.randomTickMode("FOLLOW_SPEED")),
            new Entry(Category.ADMIN, "randomtick max <1–8>",
                    "全局组随机刻上限", Cg.randomTickMax(4)),
            new Entry(Category.ADMIN, "quota list",
                    "配额列表", Cg.quotaList()),
            new Entry(Category.ADMIN, "quota set <队> <ms>",
                    "绝对配额", Cg.quotaSet("河湾队",2.5)),
            new Entry(Category.ADMIN, "quota add <队> <增量>",
                    "相对增量", Cg.quotaAdd("河湾队","+1")),
            new Entry(Category.ADMIN, "quota auto <队>",
                    "恢复自动配额", Cg.quotaAuto("河湾队")),
            new Entry(Category.ADMIN, "quota default <ms|带符号增量>",
                    "默认配额绝对值或增量", Cg.quotaDefault("+0.2")),
            new Entry(Category.ADMIN, "quota pool <ms>",
                    "配额池", Cg.quotaPool(20)),
            new Entry(Category.ADMIN, "quota budget <ms>",
                    "服务器预算", Cg.quotaBudget(20)),
            new Entry(Category.ADMIN, "quota reserve <ms>",
                    "服务器预留", Cg.quotaReserve(20)),
            new Entry(Category.ADMIN, "quota mode <OFF|SOFT|ENFORCE>",
                    "执行模式", Cg.quotaMode("SOFT")),
            new Entry(Category.ADMIN, "team create <队> <ms>",
                    "创建队伍", Cg.teamCreate("河湾队",2.5)),
            new Entry(Category.ADMIN, "team delete <队>",
                    "危险 · 删除队伍", Cg.teamDelete("河湾队")),
            new Entry(Category.ADMIN, "team add <队> <玩家>",
                    "加人", Cg.teamAdd("河湾队","Alex")),
            new Entry(Category.ADMIN, "team kick <队> <玩家>",
                    "踢出", Cg.teamKick("河湾队","Alex")),
            new Entry(Category.ADMIN, "team remove <队> <玩家>",
                    "静默移除", Cg.teamRemove("河湾队","Alex")),
            new Entry(Category.ADMIN, "team own <组> <队>",
                    "转移组归属", Cg.teamOwn("g1","河湾队")),
            new Entry(Category.ADMIN, "log",
                    "审计日志", Cg.auditLog()),
            new Entry(Category.ADMIN, "log page <页>",
                    "审计日志分页", Cg.logPage(1)),
            new Entry(Category.ADMIN, "log q <页> [筛选]",
                    "组合筛选 by=、group=、chunk=、cat=", Cg.logQuery(1,"by=Alex")),
            new Entry(Category.ADMIN, "log by <玩家>",
                    "按玩家 · 目录说明", Cg.logBy("Alex")),
            new Entry(Category.ADMIN, "log cat <类别> <1–100>",
                    "按类别 · 目录说明", Cg.logCat("all",10)),
            new Entry(Category.ADMIN, "log find <文本>",
                    "关键词 · 目录说明", Cg.logFind("quota")),
            new Entry(Category.ADMIN, "log group <组>",
                    "按组 · 目录说明", Cg.logGroup("g1")),
            new Entry(Category.ADMIN, "log chunk <cx> <cz>",
                    "按坐标 · 目录说明", Cg.logChunk(-4,0)),
            new Entry(Category.ADMIN, "log since <分钟>",
                    "按时间 · 目录说明", Cg.logSince(10)),
            new Entry(Category.ADMIN, "log stat",
                    "日志统计", Cg.logStat()),
            new Entry(Category.ADMIN, "log export",
                    "服务端导出日志", Cg.logExport()),
            new Entry(Category.ADMIN, "probe <cx> <cz>",
                    "区块探测", Cg.probe(-4,0)),
            new Entry(Category.ADMIN, "debug <cx> <cz>",
                    "区块诊断", Cg.chunkDebug(-4,0)),
            new Entry(Category.ADMIN, "diag",
                    "诊断", Cg.diag()),
            new Entry(Category.ADMIN, "mem",
                    "内存快照", Cg.mem()),
            new Entry(Category.ADMIN, "debug cost clear",
                    "危险 · 目录说明", Cg.debugCostClear()),
            new Entry(Category.ADMIN, "reload",
                    "危险 · 重载", Cg.reload()),
            new Entry(Category.ADMIN, "sync",
                    "服务端重新同步", Cg.sync()),
            new Entry(Category.ADMIN, "limit chunks <n>",
                    "危险 · 单组区块上限", Cg.limitChunks(128)),
            new Entry(Category.ADMIN, "limit team <n>",
                    "危险 · 单队区块上限", Cg.limitTeam(256)),
            new Entry(Category.ADMIN, "limit speed <上限>",
                    "危险 · 仅降低超限组", Cg.limitSpeedCap(200)),
            new Entry(Category.ADMIN, "limit rand <n>",
                    "危险 · 批量修改组随机刻", Cg.limitRandForce(1))
    );

    private final Screen parent;
    private EditBox search;
    private Category category = Category.MAP;
    private Entry selected;
    private int offset;
    private String filter = "";
    private boolean copied;

    CommandCatalogScreen(Screen parent) {
        super(Component.literal("命令目录"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        search = new EditBox(font, 8, 30, width - 16, 18, Component.literal("搜索命令"));
        search.setHint(Component.literal("搜索语法、用途或示例"));
        search.setValue(filter);
        search.setResponder(value -> {
            filter = value;
            offset = 0;
            selected = null;
            copied = false;
        });
        addRenderableWidget(search);
        int tabWidth = (width - 16) / 3;
        for (Category tab : Category.values()) {
            addRenderableWidget(WorkspaceUi.button(font, 8 + tab.ordinal() * tabWidth, 52, tabWidth - 3,
                    18, tab.label, category == tab, WorkspaceUi.GREEN, () -> {
                        category = tab;
                        offset = 0;
                        selected = null;
                        copied = false;
                        clearWidgets();
                        init();
                    }));
        }
        addRenderableWidget(WorkspaceUi.button(font, width - 46, 4, 39, 18, "关闭",
                false, WorkspaceUi.GREEN, this::onClose));
        addRenderableWidget(WorkspaceUi.button(font, width - 75, height - 23, 67, 18, "复制示例",
                false, WorkspaceUi.GREEN, () -> {
                    if (selected != null && minecraft != null) {
                        minecraft.keyboardHandler.setClipboard("/" + selected.example());
                        copied = true;
                    }
                }));
    }

    private List<Entry> matches() {
        String query = filter.strip().toLowerCase(Locale.ROOT);
        return ENTRIES.stream().filter(e -> (query.isEmpty() ? e.category() == category
                : (e.syntax() + " " + e.description() + " " + e.example()).toLowerCase(Locale.ROOT)
                        .contains(query))).toList();
    }

    private int visibleRows() {
        return Math.max(1, (height - 123) / 21);
    }

    @Override
    public void render(GuiGraphics gg, int mouseX, int mouseY, float tick) {
        gg.fill(0, 0, width, height, WorkspaceUi.BACKGROUND);
        gg.fill(0, 0, width, 26, WorkspaceUi.PANEL);
        gg.drawString(font, "命令目录", 8, 9, WorkspaceUi.TEXT);
        List<Entry> entries = matches();
        if (entries.isEmpty()) {
            gg.drawString(font, "没有匹配的命令", 12, 82, WorkspaceUi.MUTED);
        }
        for (int i = offset; i < Math.min(entries.size(), offset + visibleRows()); i++) {
            Entry entry = entries.get(i);
            int y = 75 + (i - offset) * 21;
            gg.fill(8, y, width - 8, y + 19, entry.equals(selected) ? 0xFF263D32 : WorkspaceUi.PANEL);
            int split = width * 2 / 3;
            gg.drawString(font, WorkspaceUi.trim(font, "/cg " + entry.syntax(), split - 16),
                    12, y + 6, WorkspaceUi.TEXT);
            gg.drawString(font, WorkspaceUi.trim(font, entry.description(), width - split - 12),
                    split, y + 6, WorkspaceUi.MUTED);
        }
        if (selected != null) {
            String access = selected.category() == Category.ADMIN || selected.syntax().startsWith("apply approve")
                    || selected.syntax().startsWith("apply reject") ? "OP · " : "服务端授权 · ";
            gg.drawString(font, WorkspaceUi.trim(font, access + selected.description(), width - 16),
                    8, height - 34, WorkspaceUi.AMBER);
        }
        String example = selected == null ? "选择一条命令查看示例" : "/" + selected.example();
        gg.drawString(font, WorkspaceUi.trim(font, copied ? "已复制 · " + example : example, width - 90),
                8, height - 18, WorkspaceUi.GREEN);
        super.render(gg, mouseX, mouseY, tick);
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubled) {
        if (super.mouseClicked(event, doubled)) {
            return true;
        }
        if (event.button() == Keys.MOUSE_LEFT && event.y() >= 75
                && event.y() < 75 + visibleRows() * 21 && event.x() >= 8 && event.x() < width - 8) {
            List<Entry> entries = matches();
            int index = offset + (int) (event.y() - 75) / 21;
            if (index < entries.size()) {
                selected = entries.get(index);
                copied = false;
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        offset = Math.clamp(offset - (int) Math.signum(vertical), 0, Math.max(0, matches().size() - visibleRows()));
        return vertical != 0;
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreenAndShow(parent);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
