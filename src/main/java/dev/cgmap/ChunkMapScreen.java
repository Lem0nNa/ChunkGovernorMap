package dev.cgmap;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 地图式区块管理界面。
 *
 * <p>借鉴地图类模组（FTB Chunks / JourneyMap）的成熟做法：
 * 全屏俯视图 + 左键框选 + 右键上下文菜单 + 侧栏详情；所有写操作最终都落到"一条 /cg 命令"。
 *
 * <p>三条刻意的取舍：
 * <ol>
 *   <li><b>左键只改选区，不发命令。</b> 误点一格就可能把跨区块机器拆成半加载状态，
 *       所以写操作必须走工具栏/菜单上的显式按钮。</li>
 *   <li><b>批量用 fillat，不用循环 toggle。</b> 服务端每条 toggle 都会重印面板，
 *       循环发包会刷屏，而且不进 undo 记录。</li>
 *   <li><b>界面显示的是本地镜像。</b> 右上角常驻同步时间，避免把镜像当真相。</li>
 * </ol>
 *
 * <p>布局按 GUI 缩放 3 设计（1080p 只有 640×360，720p 只有 427×240）：
 * 侧栏只留高频操作，半径/预算/组维护收进浮动面板。
 */
public class ChunkMapScreen extends Screen {

    /** 左侧图标栏（FTB Chunks 也是一列窄图标）。 */
    private static final int TOOLBAR_H = 24;
    /** 原版按钮固定 20px 高，整套布局按这个重排。 */
    private static final int BTN_H = 22;
    private static final int BTN_GAP = 3;
    /** 组列表行高（放大后文字不再贴着边框）。 */
    private static final int ROW_H = 15;
    private static final int ROW_GAP = 16;
    /** 底部状态条。 */
    private static final int FOOTER_H = 15;
    private static final int MAX_ROWS = 6;
    private static final double PPB_MIN = 0.06;
    private static final double PPB_MAX = 6.0;
    /**
     * 一条 /cg fillat 最多带多少格。
     *
     * <p>服务端对批量填充是<b>整条</b>判断的（单次面积上限 4096、队伍配额、组上限），
     * 一条塞得越满，被一刀切掉的越多。64 格（8×8）既不至于把命令刷满，
     * 又能在配额见底时把"还能塞进去的那部分"先落地。
     */

    private static final int C_BG = WorkspaceUi.BACKGROUND;
    private static final int C_PANEL = WorkspaceUi.PANEL;
    private static final int C_PANEL_HI = 0xFF1B2822;
    private static final int C_BORDER = WorkspaceUi.BORDER;
    private static final int C_TEXT = WorkspaceUi.TEXT;
    private static final int C_MUTED = WorkspaceUi.MUTED;
    private static final int C_DIM = WorkspaceUi.DIM;
    private static final int C_ACCENT = WorkspaceUi.BLUE;
    private static final int C_OK = WorkspaceUi.GREEN;
    private static final int C_WARN = WorkspaceUi.AMBER;

    /**
     * 左上角同步标签里显示的版本号。
     *
     * <p>单一来源：直接读 {@code fabric.mod.json} 里由 Gradle 注入的 {@code version}，不再手写常量。
     * 原先这里写死 {@code "2.1.0"}，与 {@code gradle.properties} 是两个独立的版本源，
     * 改一个忘一个就会出现「jar 是 2.1.1、界面写着 2.1.0」这种没法自动发现的错位。
     */
    private static final String VERSION = modVersion("cgmap");
    private static final int C_DANGER = WorkspaceUi.RED;

    private final MapController camera = new MapController();
    private final List<Btn> layerButtons = new ArrayList<>();
    private boolean layersOpen;
    private boolean boxTool;
    private boolean dockOpen;
    private int contextPage;
    private EditBox sliceBox;
    private EditBox groupSearch;
    private EditBox speedBox;
    private String speedGroup;
    private int speedY;
    private int speedHeight;
    private String groupQuery = "";
    private enum Dock {
        QUERY("查询结果"), COMMANDS("命令记录"), TASKS("任务批次");

        final String label;

        Dock(String label) {
            this.label = label;
        }
    }

    private Dock dock = Dock.QUERY;
    private int dockTop;
    private int commandScroll;
    private boolean compactInspector;
    private int inspectorScroll;
    private int toolbarEnd;
    private boolean lastOp;
    private int previewCX;
    private int previewCZ;
    private int contextScroll;
    private int contextItems;
    private int contextRows;
    private int panButton;
    private int detailX;
    private int detailW;

    private int mapX;
    private int mapY;
    private int mapW;
    private int mapH;
    private int sideX;
    private int sideY;
    private int sideW;
    private int sideH;
    private int panelTopY;

    /** 视图是否跟随玩家。平移过就变成自由视角，中键双击回中。 */
    /** 组列表滚动偏移（组数超过可见行数时用滚轮翻）。 */
    private int groupScroll;
    /** 自测用：强制光标位置 {x,y}。 */
    private int[] forcedMouse;

    /** 选区工具条上是否有位置画"选区 3×5"（窄屏时挤不下，就改到底部状态栏）。 */

    private boolean pressActive;
    private boolean pressDragged;
    private boolean pressSelect;
    private double pressScreenX;
    private double pressScreenY;
    private boolean panning;
    private boolean panDragged;
    private boolean panWasFree;

    private int hoverCX;
    private int hoverCZ;
    private int hoverBX;
    private int hoverBZ;
    private boolean hasHover;

    private boolean ctxOpen;
    private int ctxX;
    private int ctxY;
    /** 右键那一刻指着的区块：菜单一开鼠标会飘，靠它记住"这一格"到底是哪格。 */
    private int ctxCX;
    private int ctxCZ;

    private boolean advOpen;
    private boolean panelOpen;
    /** 独立图层开关：默认只开"归属"和"网格"，热力/成本面板是可选层，不叠着糊在图上。 */
    /** 本次打开地图是否已经"静默补拉过各组区块"。 */
    private boolean chunkSynced;
    private long nextSummaryRefresh;
    private boolean queryRaw;
    private int queryScroll;
    private Long queryChunk;
    private String queryGroup;
    /** 写操作之后自动同步的时间点（毫秒时间戳，0=没有排）。 */
    private long nextSyncAt;
    private boolean showGrid = true;
    private boolean costOpen;
    private long lastCostReq;
    /** {@code /cg list json} 的高频通道（1 秒一次，只为一件事：让 MSPT 跟着服务器走）。 */
    /** 左键按下的那块区块：松开时如果没拖动，就按它自动选中所在的组。 */
    private int pressCX;
    private int pressCZ;
    private String widgetSig = "";
    private EditBox nameBox;
    private EditBox radiusBox;
    private EditBox budgetBox;
    /** 服务端问答面板的屏幕矩形（点击/滚轮命中用）。 */
    private int ansY;
    private int advLeft;
    private int advTop;
    private int advW;

    private String namingMode;
    private String nameBuf = "";

    private String toast;
    private long toastUntil;

    private record Btn(int x, int y, int w, int h, String label, String action, boolean active, int color) {
        boolean hit(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private record Row(int x, int y, int w, int h, String group, boolean selected) {
        boolean hit(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private final List<Btn> sideButtons = new ArrayList<>();
    private final List<Btn> toolButtons = new ArrayList<>();
    private final List<Btn> ctxButtons = new ArrayList<>();
    private final List<Btn> advButtons = new ArrayList<>();
    private final List<Row> groupRows = new ArrayList<>();
    private final List<Btn> railButtons = new ArrayList<>();

    public ChunkMapScreen() {
        super(Component.literal("ChunkGovernor Map"));
    }

    // ---------------------------------------------------------------- 生命周期

    @Override
    protected void init() {
        // 原版提示条（"无法验证聊天消息"之类）会盖住右侧面板，开图时先清掉
        try {
            if (minecraft != null && minecraft.gui != null) {
                minecraft.getToastManager().clear();
            }
        } catch (Throwable ignored) {
        }
        super.init();
        widgetSig = "";
        if (minecraft != null && minecraft.player != null) {
            camera.open(MapStore.scope(), MapStore.persistsView(), minecraft.player.getX(), minecraft.player.getZ());
        }
        CgMirror.checkWorld();
        layout();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void closeAll() {
        ctxOpen = false;
        advOpen = false;
        layersOpen = false;
        namingMode = null;
        pressActive = false;
        panning = false;
    }

    @Override
    public void onClose() {
        closeAll();
        // 关地图就把这趟看到的地形落盘，下次进来即使区块没加载也能画出来
        MapStore.flushAll();
        super.onClose();
    }

    /**
     * 几何量每帧重算：Screen.init 拿到的 width/height 可能是窗口初始尺寸，
     * DPI 缩放和全屏切换之后都会变；只在 init 里算一次，侧栏会整体错位。
     */
    void saveView() { camera.save(); }

    @Override
    public void removed() {
        MapPerformance.closeScreen();
        saveView();
        pressActive = false;
        panning = false;
        MapStore.flushAll();
        super.removed();
    }

    private void updateGeometry() {
        boolean inspect = panelOpen || compactInspector;
        mapX = 0;
        mapY = WorkspaceUi.HEADER + TOOLBAR_H;
        var geometry = WorkspaceGeometry.resolve(width, height, mapY, FOOTER_H, inspect, dockOpen);
        sideW = geometry.inspectorWidth();
        sideX = geometry.inspectorX();
        sideY = geometry.inspectorY();
        sideH = geometry.inspectorHeight();
        dockTop = geometry.dockTop();
        mapH = geometry.mapHeight();
        mapW = geometry.mapWidth();
        detailX = inspect && !panelOpen ? sideX : width;
        detailW = sideW;
    }

    private boolean compactLayout() {
        return width <= 480 || height <= 280;
    }

    // ---------------------------------------------------------------- 布局

    private void layout() {
        if (minecraft != null && minecraft.player != null) {
            camera.open(MapStore.scope(), MapStore.persistsView(), minecraft.player.getX(), minecraft.player.getZ());
        }
        updateGeometry();
        // init() 拿到的玩家坐标可能是传送前的：世界加载中玩家位置还没同步。
        // 所以中心每帧跟着玩家走，直到玩家自己平移过。
        if (camera.followPlayer && minecraft != null && minecraft.player != null) {
            camera.centerBX = minecraft.player.getX();
            camera.centerBZ = minecraft.player.getZ();
        }
        sideButtons.clear();
        toolButtons.clear();
        ctxButtons.clear();
        advButtons.clear();
        groupRows.clear();
        railButtons.clear();
        layerButtons.clear();

        addWorkspaceButtons();

        String focused = CgMirror.focusedOrFirst();
        CgMirror.Group group = CgMirror.group(focused);

        if (panelOpen) {
        int innerX = sideX + 5;
        int innerW = sideW - 10;

        int controlRows = 5;
        int controlStep = Math.min(BTN_H + BTN_GAP, Math.max(9, (sideH - 70) / controlRows));
        int controlHeight = controlStep - 2;
        int maxRows = Math.max(1, Math.min(MAX_ROWS, (sideH - 62 - controlRows * controlStep) / ROW_GAP));
        int rowY = sideY + 49;
        String query = groupQuery.strip().toLowerCase(java.util.Locale.ROOT);
        List<CgMirror.Group> filtered = CgMirror.groups().stream()
                .filter(item -> (item.name + " " + item.label).toLowerCase(java.util.Locale.ROOT).contains(query)).toList();
        int total = filtered.size();
        groupScroll = Math.max(0, Math.min(groupScroll, Math.max(0, total - maxRows)));

        int gi = 0;
        for (CgMirror.Group g : filtered) {
            if (gi++ < groupScroll) {
                continue;
            }
            if (groupRows.size() >= maxRows) {
                break;
            }
            groupRows.add(new Row(innerX, rowY, innerW, ROW_H, g.name, g.name.equals(focused)));
            rowY += ROW_GAP;
        }
        panelTopY = rowY + 3;

        int by = panelTopY + 10;

        groupControls(innerX, innerW, by, controlHeight, group, new String[]{"暂停模式", "常载", "原版", "卸载"},
                new String[]{"state:pause", "state:always", "state:normal", "state:unload"});
        speedY = by + controlStep;
        speedHeight = controlHeight;
        sideButtons.add(btn(innerX + 60, speedY, 22, speedHeight, "−", "speed-inline:down", false, C_OK));
        sideButtons.add(btn(innerX + innerW - 22, speedY, 22, speedHeight, "+", "speed-inline:up", false, C_OK));
        groupControls(innerX, innerW, by + 2 * controlStep, controlHeight, group,
                new String[]{"随机刻", "半径", "区块预算"}, new String[]{"param:random", "param:radius", "param:budget"});
        groupControls(innerX, innerW, by + 3 * controlStep, controlHeight, group,
                new String[]{"查询组详情", "定位组"}, new String[]{"grp:details", "grp:locate"});
        groupControls(innerX, innerW, by + 4 * controlStep, controlHeight, group,
                new String[]{"新建", "并入", "清空", "复制", "删除"},
                new String[]{"grp:new", "grp:merge", "grp:clear", "grp:copy", "grp:del"});
        }

        if (camera.hasSelection && !(dockOpen && dock == Dock.QUERY)) {
            int w = 54;
            int x = Math.max(4, width - 2 * (w + BTN_GAP) - 3);
            String[] labels = {"批量操作", "取消选区"};
            String[] actions = {"inspect:batch", "sel:cancel"};
            for (int i = 0; i < actions.length; i++) {
                toolButtons.add(btn(x + i * (w + BTN_GAP), dockTop + 3, w, 16,
                        labels[i], actions[i], false, C_TEXT));
            }
        }
        if (camera.hasSelection && detailX < width && sideH >= 75) {
            int x = detailX + 6;
            int w = detailW - 12;
            groupControls(x, w, dockTop - 48, 19, null,
                    new String[]{"区块状态", "查询成本"}, new String[]{"inspect:status", "inspect:cost"});
            groupControls(x, w, dockTop - 25, 19, null,
                    new String[]{"打开所属组", "定位所属组"}, new String[]{"inspect:group", "inspect:locate"});
        }
        if (panelOpen || compactInspector) {
            int x = sideX + 6;
            int step = (sideW - 12) / 3;
            sideButtons.add(btn(x, sideY + 2, step - 3, 18, "选区", "workspace:selection-tab", !panelOpen, C_OK));
            sideButtons.add(btn(x + step, sideY + 2, step - 3, 18, "机器组", "workspace:group-tab", panelOpen, C_OK));
            sideButtons.add(btn(x + step * 2, sideY + 2, step - 3, 18, "收起", "workspace:close-inspector", false, C_MUTED));
        }

        buildLayerButtons();

        if (ctxOpen) {
            String[] labels;
            String[] actions;
            if (contextPage == 1) {
                labels = new String[]{"返回上一级", "查询选区成本", "加入当前组", "移除选区", "翻转选区", "选区建组"};
                actions = new String[]{"context:0", "occ:area", "sel:add", "sel:rm", "sel:xor", "grp:newfill"};
            } else if (contextPage == 2) {
                labels = new String[]{"返回上一级", "翻转这一格", "清空本组", "撤销", "定时 5 分→冻结",
                        "定时 5 分→常载", "取消定时", "全服排行", "批量切换状态 ›"};
                actions = new String[]{"context:0", "toggle:here", "grp:clear", "grp:undo", "later:PAUSED:300",
                        "later:ALWAYS:300", "later:off", "top:groups", "context:3"};
            } else if (contextPage == 3) {
                labels = new String[]{"返回更多", "全部可管理组 · 暂停", "全部可管理组 · 常载",
                        "全部可管理组 · 原版", "全部可管理组 · 卸载"};
                actions = new String[]{"context:2", "batch:PAUSED", "batch:ALWAYS", "batch:NORMAL", "batch:UNLOADED"};
            } else {
                String marker = camera.hasMarker(ctxCX, ctxCZ) ? "移除地图标记" : "添加地图标记";
                labels = new String[]{"区块详情", "打开所属组", marker, "操作选区 ›", "更多 ›"};
                actions = new String[]{"occ:chunk", "context:owner", "marker:toggle", "context:1", "context:2"};
            }
            int w = Math.min(144, width - 8);
            int x = Math.clamp(ctxX + w > width - 3 ? ctxX - w : ctxX, 3, width - w - 3);
            contextRows = Math.max(1, (height - mapY - FOOTER_H - 13) / (BTN_H + BTN_GAP));
            int needH = Math.min(labels.length, contextRows) * (BTN_H + BTN_GAP) + 12;
            int limit = height - FOOTER_H;
            int y = Math.clamp(ctxY + needH > limit ? ctxY - needH : ctxY, mapY, Math.max(mapY, limit - needH));
            for (int i = 0; i < labels.length; i++) {
                ctxButtons.add(new Btn(x, y + i * (BTN_H + BTN_GAP), w, BTN_H, labels[i], actions[i], false, C_OK));
            }
        }

        if (ctxOpen && !ctxButtons.isEmpty()) {
            contextItems = ctxButtons.size();
            contextScroll = Math.clamp(contextScroll, 0, Math.max(0, contextItems - contextRows));
            var page = new ArrayList<Btn>();
            int start = ctxButtons.getFirst().y();
            for (int i = contextScroll; i < Math.min(contextItems, contextScroll + contextRows); i++) {
                Btn button = ctxButtons.get(i);
                int y = start + (i - contextScroll) * (BTN_H + BTN_GAP);
                page.add(new Btn(button.x(), y, button.w(), button.h(), button.label(),
                        button.action(), button.active(), button.color()));
            }
            ctxButtons.clear();
            ctxButtons.addAll(page);
        }

        // 浮动"更多"面板
        if (advOpen) {
            int w = Math.min(252, width - 20);
            int x = (width - w) / 2;
            int y = Math.max(20, (height - 146) / 2);
            advLeft = x + 5;
            advTop = y;
            advW = w;
            int left = advLeft;
            int g2 = (w - 10 - BTN_GAP) / 2;
            int applyW = 48;
            int fieldW = w - 10 - applyW - BTN_GAP;

            advButtons.add(new Btn(left, y + 16, g2, BTN_H, "邻近激活 开", "auto:on", group != null && group.autoActivate, C_OK));
            advButtons.add(new Btn(left + g2 + BTN_GAP, y + 16, g2, BTN_H, "关", "auto:off", group != null && !group.autoActivate, C_MUTED));

            advButtons.add(new Btn(left + fieldW + BTN_GAP, y + 52, applyW, BTN_H, "应用", "radius:apply", false, C_OK));
            advButtons.add(new Btn(left + fieldW + BTN_GAP, y + 88, applyW, BTN_H, "应用", "budget:apply", false, C_OK));

            // 组维护：新建 / 并入（把别的组合并进当前组）/ 清空 / 复制 / 删除
            int g5 = (w - 10 - 4 * BTN_GAP) / 5;
            advButtons.add(new Btn(left, y + 118, g5, BTN_H, "新建", "grp:new", false, C_OK));
            advButtons.add(new Btn(left + (g5 + BTN_GAP), y + 118, g5, BTN_H, "并入", "grp:merge", false, C_ACCENT));
            advButtons.add(new Btn(left + (g5 + BTN_GAP) * 2, y + 118, g5, BTN_H, "清空", "grp:clear", false, C_WARN));
            advButtons.add(new Btn(left + (g5 + BTN_GAP) * 3, y + 118, g5, BTN_H, "复制", "grp:copy", false, C_TEXT));
            advButtons.add(new Btn(left + (g5 + BTN_GAP) * 4, y + 118, g5, BTN_H, "删除", "grp:del", false, C_DANGER));
        }

        syncWidgets();
    }

    /** 有浮层打开时，下层按钮必须既不显示也点不到——这就是"弹窗没盖住后面"的根因。 */
    private boolean modalOpen() {
        return advOpen || ctxOpen || namingMode != null;
    }

    private boolean advContains(double mx, double my) {
        if (advButtons.isEmpty()) {
            return false;
        }
        int left = advLeft - 5;
        return mx >= left && mx <= left + advW && my >= advTop - 12 && my <= advTop + 150;
    }

    /** 浮层里的两个数值输入框（半径/预算）。原版 EditBox，能退格、能选中、吃输入法。 */
    private void addInputs() {
        CgMirror.Group g = CgMirror.group(CgMirror.focusedOrFirst());
        int applyW = 48;
        int fieldW = advW - 10 - applyW - BTN_GAP;
        int x = advLeft;

        radiusBox = new EditBox(font, x, advTop + 52, fieldW, BTN_H, Component.literal("半径"));
        radiusBox.setMaxLength(3);
        radiusBox.setHint(Component.literal("0=默认，最大 32"));
        radiusBox.setValue(String.valueOf(g == null ? 0 : g.nearRadius));
        addRenderableWidget(radiusBox);

        budgetBox = new EditBox(font, x, advTop + 88, fieldW, BTN_H, Component.literal("预算"));
        budgetBox.setMaxLength(5);
        budgetBox.setHint(Component.literal("0=不限，最大 4096"));
        budgetBox.setValue(String.valueOf(g == null ? 0 : g.budgetChunks));
        addRenderableWidget(budgetBox);
    }

    private static int parseIntOr(String raw, int fallback) {
        if (raw == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private Btn btn(int x, int y, int w, int h, String label, String action, boolean active, int color) {
        return new Btn(x, y, w, h, label, action, active, color);
    }

    private String speedText(CgMirror.Group group) {
        return group == null || !group.speedKnown ? "速度未知" : GroupMetrics.speedText(group.speedPercent);
    }

    private static String randomTickText(CgMirror.Group g) {
        return g == null ? "?" : GroupMetrics.randomTickText(g.speedPercent, g.randomTicks);
    }

    private String shortName(String name) {
        return GroupMetrics.shortName(name);
    }

    private String selectionText() {
        String base = "选区 " + (Math.abs(camera.selX1 - camera.selX0) + 1) + "×" + (Math.abs(camera.selZ1 - camera.selZ0) + 1)
                + " = " + selArea() + " 区块";
        int foreign = selForeignCount();
        // 提前把"会被跳过"的格数摆出来：框一大片时其中常有已经属于别的组的格子，
        // 服务端加不进去，事后看到"只建出一部分"就会以为是批量功能坏了。
        return foreign > 0 ? base + " · " + foreign + " 格已归属他组" : base;
    }

    /** 选区里已经属于别的组（不在当前组）的格子数 —— 这些格服务端一定会跳过。 */
    private int selForeignCount() {
        if (!camera.hasSelection) {
            return 0;
        }
        return foreignIn(Math.min(camera.selX0, camera.selX1), Math.min(camera.selZ0, camera.selZ1),
                Math.max(camera.selX0, camera.selX1), Math.max(camera.selZ0, camera.selZ1));
    }

    /** 指定矩形里"已归属于别的组"的格子数（服务端会跳过它们）。 */
    private int foreignIn(int ax, int az, int bx, int bz) {
        String mine = CgMirror.focused();
        int foreign = 0;
        int guard = 0;
        for (int x = ax; x <= bx; x++) {
            for (int z = az; z <= bz; z++) {
                if (++guard > 4096) {
                    return foreign;
                }
                String who = CgMirror.ownerOf(x, z);
                if (who != null && !who.equals(mine)) {
                    foreign++;
                }
            }
        }
        return foreign;
    }

    private int selArea() {
        return GroupMetrics.rectArea(camera.selX0, camera.selZ0, camera.selX1, camera.selZ1);
    }

    // ---------------------------------------------------------------- 坐标

    private MapViewport viewport() {
        return camera.viewport(mapX, mapY, mapW, mapH);
    }

    private double chunkLeft(int cx) { return viewport().screenX(cx * 16.0); }
    private double chunkTop(int cz) { return viewport().screenZ(cz * 16.0); }
    private int chunkAtX(double x) { return viewport().chunkX(x); }
    private int chunkAtZ(double z) { return viewport().chunkZ(z); }

    private boolean inMap(double x, double y) {
        if (compactLayout() && (panelOpen || compactInspector) && y >= sideY) {
            return false;
        }
        return viewport().contains(x, y) && !modalOpen() && !layersOpen && !ctxOpen
                && mapOcclusions().stream().noneMatch(rect -> rect.contains(x, y));
    }

    private List<MapViewport.ScreenRect> mapOcclusions() {
        var obstacles = new ArrayList<MapViewport.ScreenRect>();
        if (costOpen) {
            obstacles.add(costPanelBounds());
        }
        return obstacles;
    }

    private MapViewport.ScreenRect costPanelBounds() {
        int right = mapX + mapW - 4;
        int top = mapY + 28;
        return new MapViewport.ScreenRect(right - Math.min(142, mapW - 8), top, right, top + 42);
    }

    /** 画一圈 1px 描边。 */
    private void outline(GuiGraphics gg, int x0, int y0, int x1, int y1, int color) {
        gg.fill(x0, y0, x1, y0 + 1, color);
        gg.fill(x0, y1 - 1, x1, y1, color);
        gg.fill(x0, y0, x0 + 1, y1, color);
        gg.fill(x1 - 1, y0, x1, y1, color);
    }

    // ---------------------------------------------------------------- 绘制

    @Override
    public void render(GuiGraphics gg, int mouseX, int mouseY, float partialTick) {
        layout();
        if (forcedMouse != null) {
            // 自测用：把光标钉在某个位置上，好截到 tooltip
            mouseX = forcedMouse[0];
            mouseY = forcedMouse[1];
        }
        gg.fill(0, 0, width, height, C_BG);
        hasHover = inMap(mouseX, mouseY);
        if (hasHover) {
            var view = viewport();
            hoverBX = (int) Math.floor(view.worldX(mouseX));
            hoverBZ = (int) Math.floor(view.worldZ(mouseY));
            hoverCX = hoverBX >> 4;
            hoverCZ = hoverBZ >> 4;
        }
        drawMap(gg);
        drawDetails(gg);
        drawWorkspace(gg);
        if (panelOpen) {
            drawSidebar(gg, mouseX, mouseY);
        }
        if (costOpen) {
            drawCostPanel(gg);
        }
        drawDock(gg);
        drawStatusBar(gg);
        if (modalOpen() && !ctxOpen) {
            // 半透明底：一是让浮层有层次，二是把下面的地图和侧栏压暗，
            // 玩家一眼能看出"现在在浮层里，别的地方点不到"
            gg.fill(0, 0, width, height, 0xC8000000);
        }
        drawAdvanced(gg, mouseX, mouseY);
        drawContextMenu(gg, mouseX, mouseY);
        drawLayers(gg);
        drawNaming(gg);
        drawTooltip(gg, mouseX, mouseY);
        // 原版控件（按钮 / 输入框）由 Screen 统一渲染，必须在最后调用
        super.render(gg, mouseX, mouseY, partialTick);
        drawToast(gg);
    }

    @Override
    public void tick() {
        super.tick();
        if (!Op.hasCgCommands()) {
            return;
        }
        // 打开地图后的第一件事：全量同步（组列表 + 每个组的**全部**分页区块）。
        // 以前只在组列表回来时补拉一次前 200 格，远处的组等于没有数据。
        if (!chunkSynced) {
            chunkSynced = true;
            syncAll();
        }
        if (System.currentTimeMillis() >= nextSummaryRefresh && Cmd.pending() < 4) {
            if (CgMirror.pendingPages() == 0 && Cmd.pending() == 0) {
                syncAll(false);
            } else {
                refreshSummary();
            }
        }
        // 任何写操作之后（建组/填充/清空/删除/改状态），1.2 秒后自动再来一遍，
        // 免得"删了组、地图上那一片标记还留着"。
        if (nextSyncAt != 0 && System.currentTimeMillis() >= nextSyncAt) {
            nextSyncAt = 0;
            syncAll();
        }
        CgMirror.enqueueMissing();
        // 全量拉完之后对一次账：服务端说"这一格谁都不属于"，镜像里就必须删掉。
        // 以前只做加法，被 toggle 掉/被地图消息写成 FOREIGN 的格子永远留在 OWNER 里 → 幽灵组。
        CgMirror.maybeReconcile();
        String[] pageReq = CgMirror.takeNextPage();
        if (pageReq != null) {
            Cmd.queue(Cg.dumpPage(pageReq[0], Integer.parseInt(pageReq[1])));
        }
    }

    private void drawMap(GuiGraphics gg) {
        long frameStarted = MapPerformance.begin();
        ClientLevel level = minecraft == null ? null : minecraft.level;
        gg.fill(mapX, mapY, mapX + mapW, mapY + mapH, 0xFF070A0E);
        if (level == null) {
            gg.drawCenteredString(font, "不在世界中", mapX + mapW / 2, mapY + mapH / 2 - 4, C_MUTED);
            return;
        }

        int cx0 = chunkAtX(mapX);
        int cx1 = chunkAtX(mapX + mapW - 1);
        int cz0 = chunkAtZ(mapY);
        int cz1 = chunkAtZ(mapY + mapH - 1);
        if (camera.showTerrain && !layersOpen && !modalOpen() && !ctxOpen) {
            MapStore.prioritizeViewport(viewport(), mapOcclusions());
        } else {
            MapStore.clearPriority();
        }

        gg.enableScissor(mapX, mapY, mapX + mapW, mapY + mapH);
        // 地形走区域纹理（每方块 1 像素，烘焙后直接贴），不再是每帧采样
        if (camera.showTerrain) {
            MapStore.draw(gg, viewport());
        } else {
            MapStore.hiddenTerrain();
        }
        drawBusinessLayers(gg, cx0, cz0, cx1, cz1);
        if (showGrid) {
            drawGrid(gg, cx0, cx1, cz0, cz1);
        }

        drawMarkersAndGroup(gg);
        drawSelection(gg);
        drawPlayer(gg);
        drawHover(gg);
        drawMapHud(gg);
        drawHeatLegend(gg);
        drawBiomeKey(gg);
        if (camera.showRuntime) {
            gg.drawString(font, fit("区块状态以查询为准 · 青运行 蓝加载 紫冻结 灰卸载", mapW - 12),
                    mapX + 6, mapY + mapH - (camera.heatOn ? 68 : 27), C_MUTED);
        }
        gg.disableScissor();
        MapPerformance.frame(frameStarted, viewport(), camera.showTerrain, MapStore.drawnRegions());
    }

    /** 地图角落：当前中心区块坐标 + 比例尺。像地图模组那样给个"我在看哪儿"的锚点。 */
    private void drawMapHud(GuiGraphics gg) {
        int cx = chunkAtX(mapX + mapW / 2);
        int cz = chunkAtZ(mapY + mapH / 2);
        int y = mapY + mapH - 13;
        gg.drawString(font, "中心 " + cx + ", " + cz + "   地形 " + MapStore.sampledChunks() + " 区块",
                mapX + 4, y, C_MUTED);

        int len = (int) Math.round(64 * camera.pxPerBlock);
        if (len > 18 && len < mapW / 2) {
            int x0 = mapX + mapW - len - 6;
            int yy = y + 6;
            gg.fill(x0, yy, x0 + len, yy + 1, C_MUTED);
            gg.fill(x0, yy - 2, x0 + 1, yy + 2, C_MUTED);
            gg.fill(x0 + len - 1, yy - 2, x0 + len, yy + 2, C_MUTED);
            String label = "64 格";
            gg.drawString(font, label, x0 + (len - font.width(label)) / 2, yy - 10, C_DIM);
        }
    }

    private record OverlayCell(int x, int z, String owner, double cost) { }

    private void drawBusinessLayers(GuiGraphics gg, int x0, int z0, int x1, int z1) {
        if (!camera.showOwners && !camera.showRuntime && !camera.heatOn) {
            MapStore.overlayCells(0, 0);
            return;
        }
        int stride = camera.pxPerBlock * 16 < 1 ? 2 : 1;
        var cells = new java.util.LinkedHashMap<Long, OverlayCell>();
        int[] lookups = {0};
        CgMirror.forOwned(x0, z0, x1, z1, (x, z, owner) -> {
            lookups[0]++;
            int bx = Math.floorDiv(x, stride) * stride;
            int bz = Math.floorDiv(z, stride) * stride;
            long key = CgMirror.pack(bx, bz);
            OverlayCell old = cells.get(key);
            double cost = camera.heatOn ? CostData.mapCost(owner) : -1;
            if (old != null) {
                cost = Math.max(cost, old.cost());
                if (!old.owner().equals(owner) || old.x() != x || old.z() != z) {
                    owner = old.owner().equals(owner) ? owner : "";
                }
            }
            cells.put(key, new OverlayCell(x, z, owner, cost));
        });
        MapStore.overlayCells(lookups[0], cells.size());
        for (var entry : cells.entrySet()) {
            int x = CgMirror.unpackX(entry.getKey());
            int z = CgMirror.unpackZ(entry.getKey());
            int[] box = cellBox(x, z, stride);
            if (box == null) {
                continue;
            }
            OverlayCell cell = entry.getValue();
            if (camera.showOwners) {
                int color = cell.owner().isEmpty() ? 0xff64748b
                        : CgMirror.FOREIGN.equals(cell.owner())
                        ? MapPainter.symbolColor(CgMirror.foreignSymbol(cell.x(), cell.z()))
                        : MapPainter.paletteColor(cell.owner());
                gg.fill(box[0], box[1], box[2], box[3], MapPainter.withAlpha(color, 0x72));
                if (stride == 1 && camera.pxPerBlock * 16 >= 2) {
                    drawOwnershipBorder(gg, box, x, z, cell.owner(), color);
                }
            }
            if (camera.heatOn && cell.cost() >= 0) {
                gg.fill(box[0], box[1], box[2], box[3], MapPainter.withAlpha(CostData.heatColor(cell.cost()), 0x89));
            }
        }
        drawReportedChunks(gg, x0, z0, x1, z1, stride);
        if (camera.heatOn && !CostData.hasData()) {
            heatBanner(gg, "组成本未同步，可按 T 请求", C_WARN);
        }
    }

    private void drawReportedChunks(GuiGraphics gg, int x0, int z0, int x1, int z1, int stride) {
        if (!camera.showRuntime) {
            return;
        }
        var reports = new java.util.HashMap<Long, Integer>();
        ChunkReport.forVisible(x0, z0, x1, z1, System.currentTimeMillis(), (key, snapshot) -> {
            int state = snapshot.runtimeRank();
            if (state != 0) {
                int x = Math.floorDiv(CgMirror.unpackX(key), stride) * stride;
                int z = Math.floorDiv(CgMirror.unpackZ(key), stride) * stride;
                reports.merge(CgMirror.pack(x, z), state, (old, next) -> old.equals(next) ? old : 9);
            }
        });
        reports.forEach((key, state) -> {
            int[] box = cellBox(CgMirror.unpackX(key), CgMirror.unpackZ(key), stride);
            if (box != null) {
                gg.fill(box[0], box[1], box[2], Math.min(box[3], box[1] + 2), runtimeColor(state));
            }
        });
    }

    private static int runtimeColor(int rank) {
        return switch (rank) {
            case 1 -> 0xff4c8dff;
            case 2 -> 0xff3ddc97;
            case 3 -> 0xfff5c044;
            case 4 -> 0xffbc9aff;
            case 5 -> 0xff515b67;
            case 6 -> 0xff8a6660;
            case 7 -> 0xff60a5fa;
            case 8 -> 0xff2dd4bf;
            default -> 0xff788390;
        };
    }

    private void drawOwnershipBorder(GuiGraphics gg, int[] box, int x, int z, String owner, int color) {
        int x0 = box[0], z0 = box[1], x1 = box[2], z1 = box[3];
        if (!owner.equals(CgMirror.ownerOf(x, z - 1))) gg.fill(x0, z0, x1, z0 + 1, color);
        if (!owner.equals(CgMirror.ownerOf(x, z + 1))) gg.fill(x0, z1 - 1, x1, z1, color);
        if (!owner.equals(CgMirror.ownerOf(x - 1, z))) gg.fill(x0, z0, x0 + 1, z1, color);
        if (!owner.equals(CgMirror.ownerOf(x + 1, z))) gg.fill(x1 - 1, z0, x1, z1, color);
    }

    /** 某一格在屏幕上的矩形（已裁进地图区域）；完全在地图外时返回 null。 */
    private int[] cellBox(int cx, int cz, int stride) {
        double chunkPx = 16.0 * camera.pxPerBlock * stride;
        int x0 = (int) Math.round(chunkLeft(cx));
        int x1 = Math.max(x0 + 1, (int) Math.round(chunkLeft(cx) + chunkPx));
        int y0 = (int) Math.round(chunkTop(cz));
        int y1 = Math.max(y0 + 1, (int) Math.round(chunkTop(cz) + chunkPx));
        if (x1 <= mapX || x0 >= mapX + mapW || y1 <= mapY || y0 >= mapY + mapH) {
            return null;
        }
        return new int[]{Math.max(x0, mapX), Math.max(y0, mapY),
                Math.min(x1, mapX + mapW), Math.min(y1, mapY + mapH)};
    }

    private void drawGrid(GuiGraphics gg, int cx0, int cx1, int cz0, int cz1) {
        double chunkPx = 16.0 * camera.pxPerBlock;
        if (chunkPx < 6) {
            return;
        }
        int step = chunkPx < 13 ? 4 : 1;
        int gridColor = 0x22FFFFFF;
        for (int cx = cx0; cx <= cx1 + 1; cx++) {
            if (Math.floorMod(cx, step) != 0) {
                continue;
            }
            int x = (int) Math.round(chunkLeft(cx));
            if (x >= mapX && x < mapX + mapW) {
                gg.fill(x, mapY, x + 1, mapY + mapH, gridColor);
            }
        }
        for (int cz = cz0; cz <= cz1 + 1; cz++) {
            if (Math.floorMod(cz, step) != 0) {
                continue;
            }
            int y = (int) Math.round(chunkTop(cz));
            if (y >= mapY && y < mapY + mapH) {
                gg.fill(mapX, y, mapX + mapW, y + 1, gridColor);
            }
        }
    }

    /** 组级成本热力：按组的 ms 给区块上色（数据来自 /cg cost，不是客户端瞎猜）。 */
    /** 热力图例：绝对档位，不随"当前最贵的组"缩放。 */
    private void drawHeatLegend(GuiGraphics gg) {
        if (!camera.heatOn) {
            return;
        }
        int bandW = Math.max(12, Math.min(30, (mapW - 16) / CostData.HEAT_COLORS.length));
        int x0 = mapX + 8;
        int y0 = mapY + mapH - 44;
        int total = CostData.HEAT_COLORS.length * bandW;
        gg.fill(x0 - 4, y0 - 11, x0 + total + 4, y0 + 18, 0xB80A0F15);
        gg.drawString(font, fit("组级成本 · ms/tick", mapW - 14), x0, y0 - 9, C_DIM);
        for (int i = 0; i < CostData.HEAT_COLORS.length; i++) {
            int bx = x0 + i * bandW;
            gg.fill(bx, y0, bx + bandW - 1, y0 + 6, CostData.HEAT_COLORS[i]);
        }
        String[] marks = {"0.05", "0.15", "0.35", "0.8"};
        for (int i = 0; i < marks.length; i++) {
            int bx = x0 + (i + 1) * bandW;
            gg.drawString(font, marks[i], bx - font.width(marks[i]) / 2, y0 + 8, C_MUTED);
        }
    }

    private void heatBanner(GuiGraphics gg, String text, int color) {
        String shown = fit(text, mapW - 16);
        int w = font.width(shown) + 12;
        int x = mapX + (mapW - w) / 2;
        int y = mapY + mapH - 34;
        gg.fill(x, y, x + w, y + 16, 0xE60A0F15);
        gg.fill(x, y, x + w, y + 1, color);
        gg.drawString(font, shown, x + 6, y + 4, color);
    }

    private void buildLayerButtons() {
        if (!layersOpen) {
            return;
        }
        int w = Math.min(168, mapW - 12);
        int x = mapX + 6;
        int y = mapY + 4;
        int step = Math.max(11, Math.min(18, (height - y - FOOTER_H - 6) / 13));
        layerButtons.add(new Btn(x, y, w, step - 2, "关闭底图", "visibility:terrain-off", !camera.showTerrain, C_ACCENT));
        y += step;
        for (var layer : MapLayerRegistry.values()) {
            if (layer.kind == MapLayerRegistry.Kind.TERRAIN) {
                String label = layer == MapView.layer() ? MapView.label() : layer.label;
                layerButtons.add(new Btn(x, y, w, step - 2, label, "terrain:" + layer.name(),
                        layer == MapView.layer() && camera.showTerrain, C_TEXT));
                y += step;
            }
        }
        if (MapView.layer() == MapLayerRegistry.Y_SLICE && camera.showTerrain) {
            int half = (w - 3) / 2;
            layerButtons.add(new Btn(x + half + 3, y, w - half - 3, step - 2,
                    "应用 Y", "layer:height", false, C_MUTED));
            y += step;
        }
        boolean[] enabled = {camera.showOwners, camera.showRuntime, camera.heatOn, camera.showSelection};
        int index = 0;
        for (var layer : MapLayerRegistry.values()) {
            if (layer.kind != MapLayerRegistry.Kind.TERRAIN) {
                layerButtons.add(new Btn(x, y, w, step - 2, layer.label, "visibility:" + layer.id,
                        enabled[index++], C_OK));
                y += step;
            }
        }
        layerButtons.add(new Btn(x, y, w, step - 2, "区块网格", "rail:grid", showGrid, C_OK));
        layerButtons.add(new Btn(x, y + step, w, step - 2, "成本面板", "rail:cost", costOpen, C_OK));
        layerButtons.add(new Btn(x, y + 2 * step, w, step - 2, "静默显示", "rail:quiet", ChatFilter.hiding(), C_OK));
    }

    private void drawLayers(GuiGraphics gg) {
        if (layerButtons.isEmpty()) {
            return;
        }
        Btn first = layerButtons.getFirst();
        Btn last = layerButtons.getLast();
        gg.fill(first.x() - 3, first.y() - 3, first.x() + first.w() + 3, last.y() + last.h() + 3, C_PANEL);
    }

    private void drawBiomeKey(GuiGraphics gg) {
        if (!camera.showTerrain || MapView.layer() != MapLayerRegistry.BIOME) {
            return;
        }
        int x = hoverBX;
        int z = hoverBZ;
        if (!hasHover) {
            x = (int) Math.floor(camera.centerBX);
            z = (int) Math.floor(camera.centerBZ);
        }
        String biome = MapStore.biomeAt(x, z);
        if (biome == null) {
            return;
        }
        int left = mapX + 6;
        int top = mapY + 29;
        String label = fit(biomeLabel(biome), mapW - 28);
        gg.fill(left, top, left + font.width(label) + 19, top + 14, C_PANEL);
        gg.fill(left + 3, top + 3, left + 12, top + 11, MapStore.colorAt(x, z));
        gg.drawString(font, label, left + 15, top + 3, C_TEXT);
    }

    private static String biomeLabel(String id) {
        return Component.translatableWithFallback("biome." + id.replace(':', '.'), id).getString();
    }

    private void drawDetails(GuiGraphics gg) {
        if (detailX >= width) {
            return;
        }
        int x = camera.selX0;
        int z = camera.selZ0;
        String owner = CgMirror.ownerOf(x, z);
        CgMirror.Group group = CgMirror.group(owner);
        double cost = CostData.mapCost(owner);
        String ownership = owner == null ? (CgMirror.confirmedVacant(x, z) ? "空闲（已确认）" : "未同步")
                : CgMirror.FOREIGN.equals(owner) ? "已占用 · 组名未知" : owner;
        String speed = group == null || !group.speedKnown ? "未知" : group.speedPercent + "%";
        String budget = group == null || !group.budgetKnown ? "未知"
                : group.budgetChunks == 0 ? "不限" : Integer.toString(group.budgetChunks);
        String label = group == null ? "未同步" : group.modeText();
        var report = ChunkReport.at(x, z, System.currentTimeMillis());
        int blockY = MapStore.chunkHeight(x, z);
        gg.fill(detailX, sideY, width, dockTop, C_PANEL);
        gg.fill(detailX, sideY, detailX + 1, dockTop, C_BORDER);
        if (!camera.hasSelection) {
            gg.drawString(font, "地图检查器", detailX + 6, sideY + 26, C_TEXT);
            gg.drawString(font, fit("单击区块查看详情", detailW - 12), detailX + 6, sideY + 41, C_MUTED);
            return;
        }
        gg.enableScissor(detailX + 1, sideY, width, dockTop);
        String[] lines = {
            selArea() == 1 ? "选中区块" : "矩形选区 · " + selArea() + " 个区块",
            "区块 " + x + ", " + z + (selArea() == 1 ? "" : " → " + camera.selX1 + ", " + camera.selZ1),
            "中心 " + (x * 16 + 8) + ", " + (blockY == ChunkSnapshot.EMPTY ? "?" : blockY) + ", " + (z * 16 + 8),
            "归属 " + ownership,
            "地形来源 " + MapStore.sampleStatus(x * 16 + 8, z * 16 + 8),
            "配置模式 " + label,
            "组运行情况 " + (group == null ? "未同步" : group.runtimeText()),
            "速度 " + speed,
            "组成本 " + (cost < 0 ? "未知" : CostData.msText(cost)),
            "组区块预算 " + budget,
            "区块状态 " + (report == null ? "未查询或已过期" : report.stateText()),
            "区块成本 " + (report == null ? "右键查询" : report.costText())
        };
        var details = new ArrayList<>(List.of(lines));
        String biome = MapStore.biomeAt((x << 4) + 8, (z << 4) + 8);
        if (biome != null) {
            details.add(biomeLabel(biome));
        }
        int rows = Math.max(1, (sideH - (sideH >= 75 ? 76 : 28)) / 12);
        inspectorScroll = Math.clamp(inspectorScroll, 0, Math.max(0, details.size() - rows));
        for (int i = inspectorScroll; i < Math.min(details.size(), inspectorScroll + rows); i++) {
            gg.drawString(font, fit(details.get(i), detailW - 12), detailX + 6,
                    sideY + 24 + 12 * (i - inspectorScroll), i == 0 ? C_TEXT : C_MUTED);
        }
        gg.disableScissor();
    }

    void showTeamGroup(String name) {
        minecraft.setScreenAndShow(this);
        CgMirror.focus(name);
        locateGroup(name);
    }

    private void locateGroup(String name) {
        var group = CgMirror.group(name);
        if (group == null || group.chunks.isEmpty()) {
            toast("该组暂无已知区块");
            return;
        }
        long nearest = group.chunks.stream().min(java.util.Comparator.comparingDouble(cell ->
                Math.hypot(CgMirror.unpackX(cell) * 16.0 + 8 - camera.centerBX,
                        CgMirror.unpackZ(cell) * 16.0 + 8 - camera.centerBZ))).orElseThrow();
        camera.followPlayer = false;
        camera.centerBX = CgMirror.unpackX(nearest) * 16.0 + 8;
        camera.centerBZ = CgMirror.unpackZ(nearest) * 16.0 + 8;
    }

    private void drawCostPanel(GuiGraphics gg) {
        var bounds = costPanelBounds();
        int x = bounds.left();
        int y = bounds.top();
        int w = bounds.right() - x;
        gg.fill(x, y, bounds.right(), bounds.bottom(), C_PANEL);
        gg.drawString(font, "服务器开销", x + 5, y + 4, C_TEXT);
        if (!CostData.hasData()) {
            gg.drawString(font, fit("尚未同步 · T 请求", w - 10), x + 5, y + 18, C_MUTED);
            return;
        }
        String budget = CostData.mapBudget() > 0 ? " / " + CostData.msText(CostData.mapBudget()) : "";
        String mspt = CostData.mapMspt() >= 0 ? CostData.msText(CostData.mapMspt()) + budget : "未知";
        gg.drawString(font, fit("MSPT " + mspt, w - 10), x + 5, y + 16, C_MUTED);
        gg.drawString(font, fit("成本合计 " + CostData.msText(CostData.totalMs()), w - 10), x + 5, y + 28, C_MUTED);
    }

    private int layoutAnswer() {
        ansY = dockTop + 22;
        return Math.max(0, (height - FOOTER_H - ansY - 14) / 11);
    }

    private void drawSelection(GuiGraphics gg) {
        boolean preview = pressActive && pressSelect;
        if (!preview && !camera.hasSelection) {
            return;
        }
        int ax = preview ? pressCX : camera.selX0;
        int az = preview ? pressCZ : camera.selZ0;
        int bx = preview ? previewCX : camera.selX1;
        int bz = preview ? previewCZ : camera.selZ1;
        int x0 = Math.min(ax, bx);
        int x1 = Math.max(ax, bx);
        int z0 = Math.min(az, bz);
        int z1 = Math.max(az, bz);
        int sx0 = (int) Math.round(chunkLeft(x0));
        int sx1 = Math.max(sx0 + 1, (int) Math.round(chunkLeft(x1 + 1)));
        int sy0 = (int) Math.round(chunkTop(z0));
        int sy1 = Math.max(sy0 + 1, (int) Math.round(chunkTop(z1 + 1)));
        if (sx1 <= mapX || sy1 <= mapY || sx0 >= mapX + mapW || sy0 >= mapY + mapH) {
            return;
        }
        if (camera.showSelection || preview) {
            gg.fill(sx0, sy0, sx1, sy1, preview ? 0x487BBE96 : 0x367BBE96);
        }
        if (preview) {
            for (int x = Math.max(sx0, mapX); x < Math.min(sx1, mapX + mapW); x += 6) {
                gg.fill(x, sy0, Math.min(x + 3, sx1), sy0 + 1, C_OK);
                gg.fill(x, sy1 - 1, Math.min(x + 3, sx1), sy1, C_OK);
            }
            for (int y = Math.max(sy0, mapY); y < Math.min(sy1, mapY + mapH); y += 6) {
                gg.fill(sx0, y, sx0 + 1, Math.min(y + 3, sy1), C_OK);
                gg.fill(sx1 - 1, y, sx1, Math.min(y + 3, sy1), C_OK);
            }
            return;
        }
        outline(gg, sx0, sy0, sx1, sy1, 0xFFE0F7D9);
    }

    private void drawMarkersAndGroup(GuiGraphics gg) {
        MapViewport view = viewport();
        for (long key : camera.markers()) {
            double x = view.screenX(MapRegion.x(key) * 16.0 + 8);
            double y = view.screenZ(MapRegion.z(key) * 16.0 + 8);
            if (view.contains(x, y)) {
                int sx = (int) Math.round(x);
                int sy = (int) Math.round(y);
                gg.fill(sx - 2, sy - 2, sx + 3, sy + 3, C_WARN);
            }
        }
        if (camera.showOwners && camera.hasSelection && camera.pxPerBlock >= 0.3) {
            String group = CgMirror.ownerOf(camera.selX0, camera.selZ0);
            double x = view.screenX(camera.selX0 * 16.0 + 8);
            double y = view.screenZ(camera.selZ0 * 16.0 + 8);
            if (group != null && !CgMirror.FOREIGN.equals(group) && view.contains(x, y)) {
                gg.drawString(font, fit(group, Math.min(95, mapW - 8)), (int) x + 3, (int) y - 9, C_TEXT);
            }
        }
    }

    private void drawPlayer(GuiGraphics gg) {
        if (minecraft == null || minecraft.player == null) {
            return;
        }
        int px = (int) Math.round(mapX + mapW / 2.0 + (minecraft.player.getX() - camera.centerBX) * camera.pxPerBlock);
        int py = (int) Math.round(mapY + mapH / 2.0 + (minecraft.player.getZ() - camera.centerBZ) * camera.pxPerBlock);
        if (px < mapX - 6 || px > mapX + mapW + 6 || py < mapY - 6 || py > mapY + mapH + 6) {
            return;
        }
        gg.fill(px - 1, py - 3, px + 1, py + 3, 0xFFFFFFFF);
        gg.fill(px - 3, py - 1, px + 3, py + 1, 0xFFFFFFFF);
        gg.fill(px - 1, py - 1, px + 1, py + 1, C_ACCENT);
        gg.drawString(font, "玩家", px + 5, py - 4, C_TEXT);
    }

    private void drawHover(GuiGraphics gg) {
        if (!hasHover) {
            return;
        }
        double chunkPx = 16.0 * camera.pxPerBlock;
        int x0 = (int) Math.round(chunkLeft(hoverCX));
        int y0 = (int) Math.round(chunkTop(hoverCZ));
        int x1 = (int) Math.round(x0 + chunkPx);
        int y1 = (int) Math.round(y0 + chunkPx);
        int color = C_ACCENT;
        String focused = CgMirror.focused();
        if (focused != null && CgMirror.owns(focused, hoverCX, hoverCZ)) {
            color = C_OK;
        }
        gg.fill(x0, y0, x1, y0 + 1, color);
        gg.fill(x0, y1 - 1, x1, y1, color);
        gg.fill(x0, y0, x0 + 1, y1, color);
        gg.fill(x1 - 1, y0, x1, y1, color);
    }

    private void addWorkspaceButtons() {
        String[] labels = {"图层", "机器组", "刷新缓存", "刷新", "框选", "居中", "−", "+"};
        String[] actions = {"rail:layers", "rail:groups", "rail:refresh-cache", "rail:sync",
                "workspace:box", "workspace:center", "workspace:out", "workspace:in"};
        boolean[] active = {layersOpen, panelOpen || compactInspector, MapStore.refreshingCache(), false, boxTool,
                camera.followPlayer, false, false};
        int x = WorkspaceUi.mapToolStart(width);
        for (int i = 0; i < 5; i++) {
            String label = labels[i];
            int w = font.width(label) + 12;
            railButtons.add(btn(x, WorkspaceUi.HEADER + 3, w, 18, label, actions[i], active[i], C_OK));
            x += w + 3;
        }
        toolbarEnd = x;
        int end = mapX + mapW - 5;
        for (int i = labels.length - 1; i >= 5; i--) {
            int w = font.width(labels[i]) + 10;
            end -= w;
            railButtons.add(btn(end, mapY + 5, w, 18, labels[i], actions[i], active[i], C_OK));
            end -= 3;
        }
        int dockWidth = Math.min(97, Math.max(24, (width - 124) / 3));
        for (Dock tab : Dock.values()) {
            railButtons.add(btn(5 + dockWidth * tab.ordinal(), dockTop + 3, dockWidth - 3, 16,
                    dockWidth < 49 ? tab.label.substring(0, 2) : tab.label,
                    "dock:" + tab.name(), tab == dock && dockOpen, C_OK));
        }
        if (dockOpen && dock == Dock.QUERY) {
            railButtons.add(btn(width - 99, dockTop + 3, 91, 16,
                    queryRaw ? "标准化结果" : "命令行回执", "query:raw", queryRaw, C_OK));
        }
        if (mapX > 0 && mapH >= 104) {
            railButtons.add(btn(8, mapY + 65, mapX - 16, 17, "区块网格", "rail:grid", showGrid, C_OK));
            railButtons.add(btn(8, mapY + 85, mapX - 16, 17, "成本面板", "rail:cost", costOpen, C_OK));
        }
    }

    private void groupControls(int x, int width, int y, int h, CgMirror.Group group,
                               String[] labels, String[] actions) {
        int step = width / labels.length;
        for (int i = 0; i < labels.length; i++) {
            boolean selected = switch (actions[i]) {
                case "state:pause" -> group != null && "PAUSED".equals(group.configuredMode);
                case "state:always" -> group != null && "ALWAYS".equals(group.configuredMode);
                case "state:normal" -> group != null && "NORMAL".equals(group.configuredMode);
                case "state:unload" -> group != null && "UNLOADED".equals(group.configuredMode);
                default -> false;
            };
            sideButtons.add(btn(x + step * i, y, step - 2, h, labels[i], actions[i], selected, C_OK));
        }
    }

    private void drawWorkspace(GuiGraphics gg) {
        WorkspaceUi.header(gg, font, width);
        int headerX = width >= 350 ? 103 : 32;
        gg.drawString(font, fit(dimensionLabel() + "  ·  " + syncText(), width - headerX - 66),
                headerX, 10, C_MUTED);
        gg.fill(0, WorkspaceUi.HEADER, width, mapY, 0xFF131C17);
        int hintX = toolbarEnd + 6;
        gg.drawString(font, fit(dimensionLabel() + " · Shift + 左拖框选 · 左拖平移", width - hintX - 4),
                hintX, WorkspaceUi.HEADER + 8, C_MUTED);
        if (mapX > 0) {
            gg.fill(0, mapY, mapX, dockTop, C_PANEL);
            gg.fill(mapX - 1, mapY, mapX, dockTop, C_BORDER);
            gg.drawString(font, "地图上下文", 8, mapY + 8, C_TEXT);
            gg.drawString(font, fit(dimensionLabel(), mapX - 16), 8, mapY + 23, C_MUTED);
            gg.drawString(font, "选区 " + (camera.hasSelection ? selArea() : 0), 8, mapY + 36, C_MUTED);
            gg.drawString(font, fit(syncText(), mapX - 16), 8, mapY + 49, C_MUTED);
        }
    }

    private String dimensionLabel() {
        if (minecraft == null || minecraft.level == null) {
            return "未进入世界";
        }
        var dimension = minecraft.level.dimension().identifier();
        return switch (dimension.toString()) {
            case "minecraft:overworld" -> "主世界";
            case "minecraft:the_nether" -> "下界";
            case "minecraft:the_end" -> "末地";
            default -> dimension.toString();
        };
    }

    private void drawDock(GuiGraphics gg) {
        int rows = layoutAnswer();
        gg.fill(0, dockTop, width, height - FOOTER_H, 0xFF11191E);
        gg.fill(0, dockTop, width, dockTop + 1, C_BORDER);
        if (!dockOpen) {
            return;
        }
        gg.fill(0, ansY - 1, width, ansY, C_BORDER);
        gg.enableScissor(0, ansY, width, height - FOOTER_H);
        switch (dock) {
            case QUERY -> {
                if (!queryRaw) {
                    drawStructuredQuery(gg);
                    break;
                }
                if (!ServerAnswer.visible()) {
                    gg.drawString(font, "右键区块或选区发起查询", 8, ansY + 5, C_MUTED);
                    break;
                }
                String title = ServerAnswer.title().replace("===", "").strip();
                gg.drawString(font, fit(title, width - 16), 8, ansY + 3,
                        ServerAnswer.isError() ? C_DANGER : C_OK);
                List<String> lines = ServerAnswer.lines();
                int from = Math.min(ServerAnswer.scroll(), Math.max(0, lines.size() - rows));
                for (int i = 0; i < rows && from + i < lines.size(); i++) {
                    gg.drawString(font, fit(lines.get(from + i), width - 16), 8, ansY + 14 + i * 11, C_TEXT);
                }
            }
            case COMMANDS -> {
                gg.drawString(font, "待发送 " + Cmd.pending() + "  ·  以下命令已发送", 8, ansY + 3, C_MUTED);
                List<CommandJournal.Row> sent = Cmd.journal();
                int from = Math.min(commandScroll, Math.max(0, sent.size() - rows));
                for (int i = 0; i < rows && i + from < sent.size(); i++) {
                    gg.drawString(font, fit(sent.get(i + from).display(), width - 16), 8, ansY + 14 + i * 11, C_TEXT);
                }
            }
            case TASKS -> {
                gg.drawString(font, "待回执区块批次 " + CgMirror.pendingFills(), 8, ansY + 3, C_MUTED);
                String receipt = CgMirror.lastFillMessage();
                if (receipt != null) {
                    gg.drawString(font, fit(receipt, width - 16), 8, ansY + 14,
                            CgMirror.lastFillFailed() ? C_DANGER : C_TEXT);
                }
            }
        }
        gg.disableScissor();
    }

    private void openQuery(String command, String group, Long chunk) {
        dock = Dock.QUERY;
        dockOpen = true;
        queryRaw = false;
        queryScroll = 0;
        queryGroup = group;
        queryChunk = chunk;
        if (compactLayout()) {
            panelOpen = false;
            compactInspector = false;
        }
        ServerAnswer.clear();
        if (group != null && !CgMirror.FOREIGN.equals(group)) {
            refreshSummary();
        }
        Cmd.queue(command);
    }

    private void drawStructuredQuery(GuiGraphics gg) {
        List<List<String>> fields = queryFields();
        WorkspaceTable.render(gg, font, 8, ansY + 2, width - 16, queryHeight(),
                List.of("字段", "结果"), fields, queryScroll,
                ServerAnswer.visible() ? "此回执没有可识别字段，可打开命令行回执" : "等待查询结果");
    }

    private int queryHeight() {
        return height - FOOTER_H - ansY - 2;
    }

    private List<List<String>> queryFields() {
        var fields = new ArrayList<List<String>>();
        CgMirror.Group group = queryGroup == null ? null : CgMirror.group(queryGroup);
        if (queryGroup != null && !CgMirror.FOREIGN.equals(queryGroup)) {
            fields.add(List.of("机器组", queryGroup));
        }
        if (group != null) {
            fields.add(List.of("配置模式", group.modeText()));
            fields.add(List.of("实际运行", group.runtimeText()));
            fields.add(List.of("执行速度", group.speedKnown ? group.speedPercent + "%" : "未同步"));
            fields.add(List.of("区块预算", group.budgetKnown ? group.budgetChunks == 0
                    ? "不限" : Integer.toString(group.budgetChunks) : "未同步"));
            double cost = CostData.mapCost(group.name);
            fields.add(List.of("组级成本", cost < 0 ? "未同步" : CostData.msText(cost)));
        }
        if (queryChunk != null) {
            int x = CgMirror.unpackX(queryChunk);
            int z = CgMirror.unpackZ(queryChunk);
            var chunk = ChunkReport.at(x, z, System.currentTimeMillis());
            fields.add(0, List.of("区块坐标", x + ", " + z));
            fields.add(List.of("区块执行", chunk == null ? "未同步" : chunk.stateText()));
            fields.add(List.of("区块成本", chunk == null ? "未同步" : chunk.costText()));
        }
        if (ServerAnswer.visible() && !ServerAnswer.isError()) {
            fields.addAll(ReplyFields.readReply(ServerAnswer.title(), ServerAnswer.lines()));
        }
        if (ServerAnswer.isError()) {
            fields.add(0, List.of("服务端拒绝", ServerAnswer.title()));
        }
        return fields;
    }

    /** 按像素宽度硬折行（中文没有空格，只能逐字量）。 */
    private List<String> wrapText(String text, int maxWidth, int maxLines) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        int start = 0;
        while (start < text.length() && out.size() < maxLines) {
            int end = start + 1;
            while (end < text.length() && font.width(text.substring(start, end + 1)) <= maxWidth) {
                end++;
            }
            // 别把 "576" 这种数字/英文词从中间劈开：退到词边界再折
            while (end < text.length() && end > start + 1
                    && isWordChar(text.charAt(end - 1)) && isWordChar(text.charAt(end))) {
                end--;
            }
            if (out.size() == maxLines - 1 && end < text.length()) {
                // 最后一行还有剩余：截断并加省略号
                String rest = text.substring(start);
                while (!rest.isEmpty() && font.width(rest + "…") > maxWidth) {
                    rest = rest.substring(0, rest.length() - 1);
                }
                out.add(rest + "…");
                return out;
            }
            out.add(text.substring(start, end));
            start = end;
        }
        return out;
    }

    private static boolean isWordChar(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                || c == '.' || c == '%';
    }

    /** 左侧图标栏。 */
    /** 底部状态条：坐标 / 缩放 / MSPT / 待发。 */
    private void drawStatusBar(GuiGraphics gg) {
        int y = height - FOOTER_H;
        gg.fill(0, y, width, height, 0xF00C1118);
        gg.fill(0, y, width, y + 1, C_BORDER);

        int cx = chunkAtX(mapX + mapW / 2);
        int cz = chunkAtZ(mapY + mapH / 2);
        String left = "区块 " + cx + ", " + cz + "   " + Math.round(camera.pxPerBlock * 100) + "%"
                + (camera.followPlayer ? "  跟随" : "  自由")
                + "   " + MapView.label();
        if (camera.hasSelection) {
            left = left + "   选区 " + (Math.abs(camera.selX1 - camera.selX0) + 1) + "×" + (Math.abs(camera.selZ1 - camera.selZ0) + 1)
                    + "=" + selArea();
        }
        left = "地图工作台 · " + dimensionLabel() + " · " + left;
        if (width >= 720) {
            left += "  v" + VERSION;
        }

        String right = "MSPT —（T 取成本）";
        int color = C_DIM;
        // 数据多久没更新：超过 12 秒就明说，别把旧数字当成实时值
        long stale = CostData.staleness(System.currentTimeMillis());
        String staleTag = "";
        if (stale >= 12_000L) {
            staleTag = String.format(java.util.Locale.ROOT, "  (%.0fs 前)", stale / 1000.0);
        }
        if (CostData.hasData() && CostData.serverMspt() <= 0) {
            right = "组成本 " + CostData.msText(CostData.totalMs()) + "（无 OP，MSPT 不可见）";
            color = C_WARN;
        } else if (CostData.hasData()) {
            right = String.format(java.util.Locale.ROOT, "MSPT %.2f/%.0f  ", CostData.serverMspt(),
                    CostData.serverBudgetMs()) + CostData.msText(CostData.totalMs());
            double budget = Math.max(1, CostData.serverBudgetMs());
            double ratio = CostData.serverMspt() / budget;
            color = ratio > 0.85 ? C_DANGER : ratio > 0.65 ? C_WARN : C_OK;
        }
        if (!staleTag.isEmpty()) {
            right = right + staleTag;
            color = C_WARN;
        }
        int pending = Cmd.pending();
        if (pending > 0) {
            right = right + "  待发" + pending;
        }
        int rightX = Math.max(width / 2, width - font.width(right) - 4);
        gg.drawString(font, fit(left, rightX - 8), 4, y + 4, C_MUTED);
        gg.drawString(font, fit(right, width - rightX - 4), rightX, y + 4, color);
    }

    /** 自测用：设定缩放。 */
    public void debugZoom(double ppb) {
        camera.pxPerBlock = Math.max(PPB_MIN, Math.min(PPB_MAX, ppb));
        layout();
    }

    /** 自测用：直接进"新建组名"状态，验证原版输入框。 */
    public void debugNaming() {
        namingMode = "create";
        nameBuf = "test";
        layout();
        if (nameBox != null) {
            nameBox.setValue("test");
            setFocused(nameBox);
        }
    }

    /** 自测用：打开"更多设置"浮层，验证遮罩、输入框与点击拦截。 */
    public void debugAdv() {
        advOpen = true;
        layout();
        org.slf4j.LoggerFactory.getLogger("cgmap").info(
                "[cgmap][dbg] debugAdv adv={} buttons={} left={} top={} w={} modal={}",
                advOpen, advButtons.size(), advLeft, advTop, advW, modalOpen());
    }

    /** 自测用：截图前回读浮层状态，确认它没在中途被关掉。 */
    public String debugAdvState() {
        return "adv=" + advOpen + " buttons=" + advButtons.size() + " modal=" + modalOpen()
                + " widgets=" + children().size();
    }

    /** 自测用：把光标钉在第二行组上，验证组行详情 tooltip。 */
    public void debugHoverGroup() {
        if (groupRows.size() < 2) {
            layout();
        }
        if (groupRows.isEmpty()) {
            return;
        }
        Row row = groupRows.get(Math.min(1, groupRows.size() - 1));
        forcedMouse = new int[]{row.x() + row.w() / 2, row.y() + row.h() / 2};
    }

    /** 自测用：打开右键菜单（验证遮罩是否盖住下层、下层控件是否还注册着）。 */
    public void debugCtx() {
        ctxOpen = true;
        camera.hasSelection = true;
        camera.selX0 = 0;
        camera.selZ0 = 0;
        camera.selX1 = 2;
        camera.selZ1 = 2;
        ctxX = mapX + 90;
        ctxY = mapY + 70;
        layout();
    }

    /** 当前注册了哪些原版控件（模态时为证只应有浮层自己的）。 */
    public String debugModalState() {
        StringBuilder sb = new StringBuilder();
        for (var child : children()) {
            if (child instanceof Button b) {
                sb.append('[').append(b.getMessage().getString().replace("\u00a7", "")).append(']');
            } else if (child instanceof EditBox) {
                sb.append("[edit]");
            }
        }
        return "modal=" + modalOpen() + " n=" + children().size() + " " + sb;
    }

    /** 自测用：打开成本面板 + 热力层。 */
    public void debugShowCost() {
        costOpen = true;
        camera.heatOn = true;
    }

    /** 自测用：模拟"单击某一格"，走和 mouseReleased 完全同一条路径。 */
    public void debugPick(int cx, int cz) {
        adoptGroupAt(cx, cz);
    }

    /** 自测用：立刻重跑一次全量同步（list + dump 全部分页）。验证"服务端变了，图能收敛"。 */
    public void debugSync() {
        syncAll();
    }

    /** 自测用：把视图中心挪到指定区块（纯客户端视角，不改变任何服务端状态）。 */
    public void debugCenter(int cx, int cz) {
        camera.followPlayer = false;
        camera.centerBX = cx * 16 + 8;
        camera.centerBZ = cz * 16 + 8;
        layout();
    }

    /**
     * 自测用：走一遍真实的“方向键平移”路径（{@link #nudge}），并把前后的中心/跟随态打出来。
     * 用来证明方向键真的把视图挪走了，而不是下一帧被 layout() 拉回玩家。
     */
    public void debugNudge(double dxBlocks, double dzBlocks) {
        boolean followBefore = camera.followPlayer;
        double bx0 = camera.centerBX;
        double bz0 = camera.centerBZ;
        nudge(dxBlocks, dzBlocks);
        layout();
        CgMapClient.LOGGER.info("[cgmap][selftest] nudge {} , {} : follow {} -> {} , center ({}, {}) -> ({}, {})",
                dxBlocks, dzBlocks, followBefore, camera.followPlayer, bx0, bz0, camera.centerBX, camera.centerBZ);
    }

    /**
     * 自测用：走一遍真实的 ESC 分支（{@code keyPressed(ESC) → onClose()}）。
     *
     * <p>关键证据是 {@link MapStore#debugStats()} 里的 {@code dirtyRegions}：
     * 关屏前 >0、关屏后归 0，说明这次采样真的落盘了；旧实现直接调 {@code super.onClose()}，
     * 关屏后脏区域还在内存里，进程一退就全丢。
     */
    public void debugEscClose() {
        CgMapClient.LOGGER.info("[cgmap][selftest] esc before {}", MapStore.debugStats());
        onClose();
        CgMapClient.LOGGER.info("[cgmap][selftest] esc after {}", MapStore.debugStats());
    }

    /**
     * 自测用：以视图中心为左上角框选 n×n 并加入组，走的是玩家真实路径
     * （submitFill → 拆批 → 排队 → 回执记账），用来验证"大批量框选"到底有没有生效。
     */
    public void debugFill(int n, String group) {
        int cx = chunkAtX(mapX + mapW / 2);
        int cz = chunkAtZ(mapY + mapH / 2);
        setSelection(cx, cz);
        camera.selX1 = cx + n - 1;
        camera.selZ1 = cz + n - 1;
        camera.hasSelection = true;
        CgMirror.focus(group);
        submitFill(group, camera.selX0, camera.selZ0, camera.selX1, camera.selZ1);
        layout();
    }

    /** 自测用：只框选不发命令（验证工具条布局）。 */
    public void debugSelect(int n) {
        int cx = chunkAtX(mapX + mapW / 2);
        int cz = chunkAtZ(mapY + mapH / 2);
        setSelection(cx, cz);
        camera.selX1 = cx + n - 1;
        camera.selZ1 = cz + n - 1;
        camera.hasSelection = true;
        layout();
    }

    /** 自测用：选区状态（给日志断言用）。 */
    public String debugSelection() {
        return "sel=" + camera.selX0 + "," + camera.selZ0 + "→" + camera.selX1 + "," + camera.selZ1 + " area=" + selArea();
    }

    /** 自测用：把当前布局几何压成一行，方便在日志里核对小分辨率下的排布。 */
    public String debugGeometry() {
        return "w=" + width + " h=" + height
                + " sideX=" + sideX + " sideW=" + sideW + " sideH=" + sideH
                + " mapX=" + mapX + " mapY=" + mapY + " mapW=" + mapW + " mapH=" + mapH
                + " advOpen=" + advOpen + " rows=" + groupRows.size();
    }

    private String syncText() {
        if (CgMirror.pagesPending()) {
            return "分页同步中 · " + CgMirror.pendingPages();
        }
        if (CgMirror.failedPages() > 0) {
            return "有未同步的组 · R 重试";
        }
        long last = CgMirror.lastSyncMillis();
        if (last == 0) {
            return "未同步·R";
        }
        return "同步" + ((System.currentTimeMillis() - last) / 1000L) + "s";
    }

    private void drawSidebar(GuiGraphics gg, int mouseX, int mouseY) {
        gg.fill(sideX, sideY, sideX + sideW, sideY + sideH, C_PANEL);
        gg.fill(sideX, sideY, sideX + 1, sideY + sideH, C_BORDER);

        String focused = CgMirror.focusedOrFirst();
        CgMirror.Group group = CgMirror.group(focused);

        int totalGroups = CgMirror.groups().size();
        String listHead = groupRows.isEmpty() || totalGroups <= groupRows.size()
                ? "组 " + totalGroups
                : "组 " + (groupScroll + 1) + "-" + (groupScroll + groupRows.size()) + "/" + totalGroups;
        gg.drawString(font, fit(listHead, sideW - 10), sideX + 5, sideY + 22, C_MUTED);
        if (CgMirror.groups().isEmpty()) {
            gg.drawString(font, "还没有组", sideX + 5, sideY + 50, C_DIM);
        }

        for (Row row : groupRows) {
            boolean hover = row.hit(mouseX, mouseY);
            int rx0 = row.x() - 1;
            int ry0 = row.y() - 1;
            int rx1 = row.x() + row.w() + 1;
            int ry1 = row.y() + row.h() + 1;
            int groupArgb = MapPainter.paletteColor(row.group());
            // 描边**常驻**：不管选没选中，都用这一组自己的识别色画边 + 内侧半透同色。
            // 以前是"选中才白边、未选中只有一圈暗色"，小分辨率下一眼只能看出"当前那个"，
            // 别的组等于没有颜色；现在颜色是恒定的标识，选中另有提示（见下面的白色书签条）。
            int edge = groupArgb;
            int fill = MapPainter.withAlpha(groupArgb, row.selected() ? 0x40 : (hover ? 0x24 : 0x0F));
            gg.fill(rx0, ry0, rx1, ry1, fill);
            outline(gg, rx0, ry0, rx1, ry1, edge);
            // 内侧再压 1px 半透同色：GUI 缩放 3 时只画 1px 会像"没有边"
            outline(gg, rx0 + 1, ry0 + 1, rx1 - 1, ry1 - 1, MapPainter.withAlpha(edge, 0x66));
            CgMirror.Group g = CgMirror.group(row.group());
            String count = g == null ? "" : String.valueOf(g.chunkCount);
            // 左侧色条：未选中是 3px 组色，选中加宽成 5px 纯白 —— 这才是"被选中"的提示，
            // 不再去动描边（描边是组的身份，不该随选择状态变来变去）。
            int swatch = groupArgb;
            int barW = row.selected() ? 5 : 3;
            gg.fill(row.x(), row.y() + 2, row.x() + barW, row.y() + row.h() - 1,
                    row.selected() ? 0xFFFFFFFF : swatch);
            int nameW = row.w() - font.width(count) - barW - 8;
            gg.drawString(font, fit(row.group(), nameW), row.x() + barW + 4, row.y() + 4,
                    row.selected() ? 0xFFFFFFFF : C_MUTED);
            if (row.selected()) {
                // 一个"当前"小字标在计数左边，扫一眼就知道这条是正在编辑的组
                String cur = "当前";
                int curX = row.x() + row.w() - font.width(count) - font.width(cur) - 6;
                if (curX > row.x() + barW + 6) {
                    gg.drawString(font, cur, curX, row.y() + 4, MapPainter.withAlpha(groupArgb, 0xFF));
                }
            }
            gg.drawString(font, count, row.x() + row.w() - font.width(count) - 2, row.y() + 4, C_DIM);
        }

        gg.fill(sideX + 5, panelTopY - 4, sideX + sideW - 5, panelTopY - 3, C_BORDER);
        if (group != null) {
            String head = group.name + "  " + group.modeText() + " · " + group.runtimeText()
                    + "  " + group.chunkCount + (group.budgetChunks == 0 ? "" : "/" + group.budgetChunks);
            gg.drawString(font, fit(head, sideW - 12), sideX + 5, panelTopY, C_TEXT);
        } else {
            gg.drawString(font, "未选中组", sideX + 5, panelTopY, C_DIM);
        }

        gg.drawString(font, "速度 %", sideX + 6, speedY + (speedHeight - 8) / 2, C_TEXT);
        for (Btn b : sideButtons) {
            drawButton(gg, b, mouseX, mouseY);
        }
    }

    /**
     * 按钮全部交给原版 {@link Button} 渲染，这里只保留壳子（旧代码路径已不再绘制）。
     * 原版控件由 {@code super.render()} 统一画，所以它们总在最上层。
     */
    private void drawButton(GuiGraphics gg, Btn b, int mouseX, int mouseY) {
    }

    /**
     * 按当前状态生成/更新原版控件。
     *
     * <p>原版控件的生命周期是 {@code init()} 里注册、状态变了 {@code clearWidgets()} 重建；
     * 而我们的按钮位置/文案每帧都可能变（组列表、速度、高亮态），所以用"签名变了才重建"来折中：
     * 没有变化时不重建，避免每帧重新分配。
     */
    private void syncWidgets() {
        StringBuilder sb = new StringBuilder(256);
        appendSig(sb, railButtons);
        appendSig(sb, sideButtons);
        appendSig(sb, toolButtons);
        appendSig(sb, ctxButtons);
        appendSig(sb, advButtons);
        appendSig(sb, layerButtons);
        sb.append(namingMode == null ? "-" : namingMode).append('|').append(width).append('x').append(height)
                .append('|').append(Op.hasCgCommands()).append('|').append(CgMirror.focusedOrFirst());
        String sig = sb.toString();
        boolean op = Op.allowed();
        if (sig.equals(widgetSig) && lastOp == op) {
            updateSpeedReadback();
            return;
        }
        widgetSig = sig;
        lastOp = op;

        EditBox previous = speedBox;
        String previousGroup = speedGroup;
        boolean wasEditing = previous != null && previous.isFocused();
        clearWidgets();
        speedBox = null;
        speedGroup = null;
        groupSearch = null;
        nameBox = null;
        radiusBox = null;
        budgetBox = null;

        // 浮层打开时只注册浮层自己的控件：原版按钮一旦注册就会画在最上层，
        // 否则它们会盖在遮罩之上，看着"没被盖住"，而且还能点。
        if (advOpen) {
            addAll(advButtons);
            addInputs();
            return;
        }
        if (ctxOpen) {
            addAll(ctxButtons);
            return;
        }
        if (layersOpen) {
            addAll(layerButtons);
            sliceBox = null;
            for (Btn button : layerButtons) {
                if ("layer:height".equals(button.action())) {
                    int left = layerButtons.getFirst().x();
                    sliceBox = new EditBox(font, left, button.y(), button.x() - left - 3, button.h(),
                            Component.literal("Y 高度"));
                    sliceBox.setMaxLength(7);
                    sliceBox.setValue(Integer.toString(MapView.sliceY()));
                    addRenderableWidget(sliceBox);
                    break;
                }
            }
            return;
        }
        if (namingMode != null) {
            int w = Math.min(200, width - 24);
            int x = (width - w) / 2;
            int y = height / 2 - 12;
            nameBox = new EditBox(font, x, y, w, BTN_H, Component.literal("组名"));
            nameBox.setMaxLength(32);
            nameBox.setValue(nameBuf);
            nameBox.setResponder(v -> nameBuf = v);
            addRenderableWidget(nameBox);
            setFocused(nameBox);
            return;
        }

        WorkspaceUi.navigation(this::addRenderableWidget, font, width, WorkspaceUi.Page.MAP, this, this);
        addAll(railButtons);
        addAll(sideButtons);
        addAll(toolButtons);
        if (panelOpen) {
            groupSearch = new EditBox(font, sideX + 6, sideY + 30, sideW - 12, 17,
                    Component.literal("搜索名称或配置模式"));
            groupSearch.setHint(Component.literal("搜索名称或配置模式"));
            groupSearch.setValue(groupQuery);
            groupSearch.setResponder(value -> {
                groupQuery = value;
                groupScroll = 0;
            });
            addRenderableWidget(groupSearch);
            speedGroup = CgMirror.focusedOrFirst();
            speedBox = new EditBox(font, sideX + 90, speedY, sideW - 130, speedHeight, Component.literal("执行速度"));
            speedBox.setMaxLength(3);
            speedBox.setHint(Component.literal("未同步"));
            speedBox.setFilter(value -> value.chars().allMatch(c -> c >= '0' && c <= '9'));
            speedBox.active = speedGroup != null && Op.hasCgCommands();
            speedBox.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
                    Component.literal("输入 0–500，按回车提交")));
            addRenderableWidget(speedBox);
            if (wasEditing && speedBox.active && java.util.Objects.equals(previousGroup, speedGroup)) {
                speedBox.setValue(previous.getValue());
                setFocused(speedBox);
            } else {
                updateSpeedReadback();
            }
        }
    }

    private void updateSpeedReadback() {
        if (speedBox != null && !speedBox.isFocused()) {
            var group = CgMirror.group(speedGroup);
            String value = group != null && group.speedKnown ? Integer.toString(group.speedPercent) : "";
            if (!value.equals(speedBox.getValue())) {
                speedBox.setValue(value);
            }
        }
    }

    private void submitInlineSpeed(int delta) {
        var group = CgMirror.group(speedGroup);
        if (speedBox == null || group == null || !Op.hasCgCommands()) {
            return;
        }
        int value = parseIntOr(speedBox.getValue(), -1);
        if (value < 0 || value > 500) {
            toast("请输入 0–500 的整数");
            return;
        }
        Cmd.queue(Cg.speed(group.name, Math.clamp(value + delta, 0, 500)));
        setFocused(null);
        updateSpeedReadback();
        requestSync();
        toast("已提交速度，等待服务端回执");
    }

    private void appendSig(StringBuilder sb, List<Btn> list) {
        for (Btn b : list) {
            sb.append(b.action()).append('/').append(b.label()).append('/').append(b.active())
                    .append('@').append(b.x()).append(',').append(b.y()).append(',').append(b.w()).append(',').append(b.h())
                    .append(';');
        }
    }

    private void addAll(List<Btn> list) {
        // 右键菜单是一次性操作：点完任何一项都要收起，否则菜单会一直挂在那儿
        boolean fromContext = list == ctxButtons;
        for (Btn b : list) {
            String disabled = unavailableReason(b.action());
            Button widget = WorkspaceUi.button(font, b.x(), b.y(), b.w(), b.h(), b.label(),
                    b.active(), b.color(), () -> {
                        doAction(b.action());
                        if (fromContext && ctxOpen && !b.action().matches("context:[0123]")) {
                            ctxOpen = false;
                            layout();
                        }
                    });
            if (disabled != null) {
                widget.active = false;
                widget.setTooltip(Tooltip.create(Component.literal(disabled)));
            } else if (!fromContext) {
                widget.setTooltip(Tooltip.create(Component.literal(tooltipFor(b.action()))));
            }
            addRenderableWidget(widget);
        }
    }

    private String unavailableReason(String action) {
        boolean focusedAction = action.startsWith("state:") || action.startsWith("speed:")
                || action.startsWith("speed-inline:") || action.startsWith("param:")
                || action.startsWith("rt:") || action.startsWith("auto:") || action.startsWith("later:")
                || action.equals("sel:add") || action.equals("sel:rm") || action.equals("sel:xor")
                || action.equals("toggle:here") || action.equals("grp:settings") || action.equals("grp:details")
                || action.equals("grp:clear") || action.equals("grp:del") || action.equals("grp:copy")
                || action.equals("grp:merge") || action.equals("rail:panel");
        if (focusedAction && CgMirror.focusedOrFirst() == null) {
            return "请先选择机器组";
        }
        if ((focusedAction || action.startsWith("batch:") || action.startsWith("occ:")
                || action.equals("inspect:batch") || action.equals("inspect:group")) && !Op.hasCgCommands()) {
            return "当前连接未公开 ChunkGovernor 命令";
        }
        return null;
    }

    private void drawAdvanced(GuiGraphics gg, int mouseX, int mouseY) {
        if (!advOpen || advButtons.isEmpty()) {
            return;
        }
        int left = advLeft - 5;
        int top = advTop;
        int right = advLeft + advW;
        int bottom = advTop + 146;
        gg.fill(left, top - 12, right, bottom, 0xF7101720);
        gg.fill(left, top - 12, right, top - 11, C_ACCENT);
        gg.drawString(font, "更多设置", left + 6, top - 9, C_TEXT);
        gg.drawString(font, "邻近激活", advLeft, top + 5, C_DIM);
        gg.drawString(font, "激活半径（区块）", advLeft, top + 42, C_DIM);
        gg.drawString(font, "区块预算上限", advLeft, top + 78, C_DIM);
        for (Btn b : advButtons) {
            drawButton(gg, b, mouseX, mouseY);
        }
    }

    private void drawContextMenu(GuiGraphics gg, int mouseX, int mouseY) {
        if (!ctxOpen || ctxButtons.isEmpty()) {
            return;
        }
        Btn first = ctxButtons.get(0);
        int h = ctxButtons.size() * (BTN_H + BTN_GAP) + (contextItems > contextRows ? 12 : 4);
        gg.fill(first.x() - 3, first.y() - 3, first.x() + first.w() + 3, first.y() + h, 0xF5121820);
        gg.fill(first.x() - 3, first.y() - 3, first.x() + first.w() + 3, first.y() - 2, C_BORDER);
        gg.fill(first.x() - 3, first.y() + h - 1, first.x() + first.w() + 3, first.y() + h, C_BORDER);
        for (Btn b : ctxButtons) {
            drawButton(gg, b, mouseX, mouseY);
        }
        if (contextItems > contextRows) {
            gg.drawString(font, "滚轮  " + (contextScroll + 1) + "/" + contextItems,
                    first.x() + 4, first.y() + h - 12, C_MUTED);
        }
    }

    private void drawNaming(GuiGraphics gg) {
        if (namingMode == null) {
            return;
        }
        int w = Math.min(200, width - 24);
        int x = (width - w) / 2;
        int y = height / 2 - 12;
        gg.fill(x - 5, y - 14, x + w + 5, y + BTN_H + 18, 0xF5101720);
        gg.fill(x - 5, y - 14, x + w + 5, y - 13, C_ACCENT);
        String title = switch (namingMode) {
            case "merge" -> "并入当前组 · 输入源组名";
            case "copy" -> "复制当前组 · 输入新目标组名";
            case "fill" -> "选区建组 · 输入新组名";
            default -> "新建组名（留空由服务器命名）";
        };
        gg.drawString(font, title, x, y - 10, C_MUTED);
        gg.drawString(font, "Enter 确认 · Esc 取消", x, y + BTN_H + 6, C_DIM);
    }

    private void drawTooltip(GuiGraphics gg, int mouseX, int mouseY) {
        if (hasHover && inMap(mouseX, mouseY) && !pressActive && !panning
                && !layersOpen && !ctxOpen && !advOpen && namingMode == null) {
            String owner = CgMirror.ownerOf(hoverCX, hoverCZ);
            String ownerText = owner == null ? (CgMirror.confirmedVacant(hoverCX, hoverCZ) ? "空闲（已确认）" : "未同步")
                    : (CgMirror.FOREIGN.equals(owner) ? "其他组" : owner);
            List<Component> lines = new ArrayList<>();
            lines.add(Component.literal("区块 " + CgMirror.describeCell(hoverCX, hoverCZ)));
            lines.add(Component.literal("归属: " + ownerText));
            var view = viewport();
            int probeX = (int) Math.floor(view.worldX(mouseX));
            int probeZ = (int) Math.floor(view.worldZ(mouseY));
            String terrain = MapStore.sampleStatus(probeX, probeZ);
            lines.add(Component.literal(terrain));
            int surface = MapStore.blockHeight(probeX, probeZ);
            if (surface != ChunkSnapshot.EMPTY) {
                lines.add(Component.literal(MapView.label() + " Y=" + surface));
            }
            String biome = MapStore.biomeAt(probeX, probeZ);
            if (biome != null) {
                lines.add(Component.literal(fit(biomeLabel(biome), Math.max(20, mapW - 20))));
            }
            double cost = CostData.mapCost(owner);
            lines.add(Component.literal("组成本 " + (cost < 0 ? "未知" : CostData.msText(cost))));
            var report = ChunkReport.at(hoverCX, hoverCZ, System.currentTimeMillis());
            if (report != null) {
                lines.add(Component.literal(report.stateText() + " · 区块成本 " + report.costText()));
            }

            // 原版 tooltip 只会躲屏幕边缘，不知道右边有侧栏，光标靠近地图右边界时会整块盖住
            // 冻结/-25/auto 这些按钮。这里自己把它夹在地图区域内：先尝试放光标右侧，
            // 放不下就翻到左侧，再不行就贴住地图右边界。
            int tw = 0;
            for (Component line : lines) {
                tw = Math.max(tw, font.width(line));
            }
            tw += 8;
            int th = lines.size() * 10 + 6;
            int tx = mouseX + 12;
            int limitX = panelOpen ? Math.min(mapX + mapW, sideX) : mapX + mapW;
            if (tx + tw > limitX - 2) {
                tx = mouseX - tw - 6;
            }
            if (tx + tw > limitX - 2) {
                tx = limitX - tw - 2;
            }
            tx = Math.max(mapX + 2, tx);
            int ty = mouseY - 10;
            ty = Math.min(ty, mapY + mapH - th - 2);
            ty = Math.max(mapY + 2, ty);
            gg.setComponentTooltipForNextFrame(font, lines, tx, ty);
            return;
        }
        // 组行 hover：把服务端能告诉我们的一切都摊开——所有者/预算/速度/随机刻/成本
        for (Row row : groupRows) {
            if (!row.hit(mouseX, mouseY)) {
                continue;
            }
            CgMirror.Group g = CgMirror.group(row.group());
            List<Component> lines = new ArrayList<>();
            if (g == null) {
                lines.add(Component.literal(row.group()));
            } else {
                lines.add(Component.literal(g.name + " · " + g.label));
                lines.add(Component.literal("队 " + g.owner + " · 已知 " + g.chunks.size() + " 格"
                        + (g.chunksComplete ? "" : "（服务端只报前 200 / 13×13 窗口）")));
                lines.add(Component.literal("区块 " + g.chunkCount
                        + (g.countKnown ? "" : "（本地估算）")
                        + " · 预算 " + (!g.budgetKnown ? "未知" : g.budgetChunks == 0 ? "不限" : g.budgetChunks)));
                lines.add(Component.literal(speedText(g) + " · 随机刻 " + randomTickText(g)));
                lines.add(Component.literal("邻近 " + (g.autoActivate ? "开" : "关")
                        + " · 半径 " + (g.nearRadius <= 0 ? "默认" : g.nearRadius)));
                double cost = CostData.mapCost(g.name);
                lines.add(Component.literal("组成本 " + (cost < 0 ? "未知" : CostData.msText(cost))));
                if (CgMirror.FOREIGN.equals(CgMirror.focused())) {
                    lines.add(Component.literal("§8（当前是「其他组」视图）"));
                }
            }
            gg.setComponentTooltipForNextFrame(font, lines, mouseX, mouseY);
            return;
        }
        for (Btn b : railButtons) {
            if (b.hit(mouseX, mouseY)) {
                gg.setTooltipForNextFrame(font, Component.literal(tooltipFor(b.action())), mouseX, mouseY);
                return;
            }
        }
        for (Btn b : sideButtons) {
            if (b.hit(mouseX, mouseY)) {
                gg.setTooltipForNextFrame(font, Component.literal(tooltipFor(b.action())), mouseX, mouseY);
                return;
            }
        }
    }

    private String tooltipFor(String action) {
        if (action == null) {
            return "";
        }
        return switch (action) {
            case "state:pause" -> "/cg pause —— 保持加载等级但停止 tick（不抗卸载结构优先用这个）";
            case "state:always" -> "/cg always —— 常加载并一直运行，受预算与准入检查";
            case "state:normal" -> "/cg normal —— 撤掉组票，交回原版";
            case "state:unload" -> "/cg unload —— 交给服务器自然卸载，会触发重载";
            case "adv" -> "邻近激活 / 激活半径 / 区块预算 / 新建-清空-复制-删除";
            case "rail:groups" -> "组面板（组列表 / 冻结-常载-原版-卸载 / 速度 / 随机刻）";
            case "rail:layers" -> "地图图层与切片高度";
            case "rail:grid" -> "区块网格（默认开）";
            case "rail:heat" -> "成本热力（可选层）：按组的 ms 给区块上色，数据来自 /cg cost";
            case "rail:cost" -> "成本总览：服务器 MSPT、最贵的组、四类耗时";
            case "rail:refresh-cache" -> "更新当前图层中已缓存的区块";
            case "speed-inline:down" -> "速度降低 25 个百分点";
            case "speed-inline:up" -> "速度提高 25 个百分点";
            case "workspace:center" -> "回到玩家位置";
            case "workspace:in" -> "放大地图";
            case "workspace:out" -> "缩小地图";
            case "dock:QUERY" -> "服务端查询结果";
            case "dock:COMMANDS" -> "本客户端发送的命令";
            case "dock:TASKS" -> "区块填充批次回执";
            case "rail:sync" -> "/cg list —— 重新同步组与归属";
            case "rail:quiet" -> "静默显示 CG 数据行";
            case "rail:panel" -> "/cg menu —— 打开 CG 自带的聊天面板";
            case "sel:add" -> "/cg fillat —— 把选区加入当前组，大选区分批提交";
            case "sel:rm" -> "/cg removefillat —— 从当前组移除选区，大选区分批提交";
            case "sel:xor" -> "/cg xorbit —— 翻转选区内属于当前组或可加入的区块";
            case "sel:cancel" -> "清除本地选区，不发送命令";
            case "grp:settings" -> "编辑速度、随机刻、激活半径与区块预算";
            case "grp:details" -> "查询机器组配置与实际运行状态";
            case "grp:locate" -> "在地图上定位机器组，只移动镜头";
            case "speed:-25" -> "/cg speed —— 降低本组 tick 频率";
            case "speed:+25" -> "/cg speed —— 提高本组 tick 频率（受预算与安全阈限制）";
            case "speed:show" -> "当前速度（本地镜像，按 R 校准）";
            case "rt:auto" -> "auto = 随机刻倍率跟随加速档位：≤100% 时恒为 1×，200%/300% 才变 2×/3×。它不会在降速时补偿";
            case "rt:0" -> "0 = 完全不跑随机刻（作物不长、雪不化）";
            case "rt:1" -> "1 = 原版速率";
            case "rt:2" -> "2 = 两倍随机刻（更贵，注意预算）";
            case "rt:4" -> "4 = 四倍随机刻（很贵，仅限小范围组）";
            case "radius:apply" -> "/cg radius —— 按输入框的值设激活半径（0=默认，最大 32 区块）";
            case "budget:apply" -> "/cg budget —— 按输入框的值设区块预算（0=不限，最大 4096）";
            default -> action;
        };
    }

    private void drawToast(GuiGraphics gg) {
        if (toast == null || System.currentTimeMillis() > toastUntil) {
            return;
        }
        String text = fit(toast, width - 60);
        int w = font.width(text) + 14;
        int x = (width - w) / 2;
        int y = height - FOOTER_H - 18;
        gg.fill(x, y, x + w, y + 14, 0xE61B2430);
        gg.fill(x, y, x + w, y + 1, C_ACCENT);
        gg.drawString(font, text, x + 7, y + 3, C_TEXT);
    }

    private String fit(String text, int maxWidth) {
        if (text == null) {
            return "";
        }
        if (font.width(text) <= maxWidth) {
            return text;
        }
        String s = text;
        while (!s.isEmpty() && font.width(s + "…") > maxWidth) {
            s = s.substring(0, s.length() - 1);
        }
        return s + "…";
    }

    // ---------------------------------------------------------------- 输入

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        layout();
        double mx = event.x();
        double my = event.y();
        int button = event.button();

        if (namingMode != null) {
            // 输入框是原版控件，点击由它自己处理
            super.mouseClicked(event, doubled);
            return true;
        }

        if (layersOpen) {
            if (!super.mouseClicked(event, doubled)) {
                layersOpen = false;
                layout();
            }
            return true;
        }
        if (super.mouseClicked(event, doubled)) {
            return true;
        }

        if (ctxOpen) {
            // 点在菜单外就关掉（菜单内的点击已被原版按钮吃掉）
            ctxOpen = false;
            layout();
            return true;
        }

        if (advOpen) {
            if (!advContains(mx, my)) {
                advOpen = false;
                layout();
                return true;
            }
            return true;
        }

        if (button == Keys.MOUSE_MIDDLE && inMap(mx, my)) {
            // 一律先进入"可能拖拽"状态：拖动就是平移，没拖动（自由视角下）才回中。
            // 原来自由视角下按中键会立刻回中，导致根本没法用中键挪中心。
            panning = true;
            panButton = button;
            panDragged = false;
            panWasFree = !camera.followPlayer;
            return true;
        }

        if (button == Keys.MOUSE_LEFT && my >= dockTop) {
            return true;
        }
        for (Row row : groupRows) {
            if (button == Keys.MOUSE_LEFT && row.hit(mx, my)) {
                // 先清掉上一个组的答案面板：不清就会"选了新组，屏幕上一个旧组一个组"
                ServerAnswer.clear();
                CgMirror.focus(row.group());
                if (doubled) {
                    locateGroup(row.group());
                }
                layout();
                return true;
            }
        }

        if (inMap(mx, my)) {
            hoverCX = chunkAtX(mx);
            hoverCZ = chunkAtZ(my);
            if (button == Keys.MOUSE_RIGHT) {
                boolean inSel = camera.hasSelection
                        && hoverCX >= Math.min(camera.selX0, camera.selX1) && hoverCX <= Math.max(camera.selX0, camera.selX1)
                        && hoverCZ >= Math.min(camera.selZ0, camera.selZ1) && hoverCZ <= Math.max(camera.selZ0, camera.selZ1);
                if (!inSel) {
                    setSelection(hoverCX, hoverCZ);
                }
                ctxX = (int) mx;
                ctxY = (int) my;
                ctxCX = hoverCX;
                ctxCZ = hoverCZ;
                ctxOpen = true;
                contextPage = 0;
                dock = Dock.QUERY;
                contextScroll = 0;
                layout();
                return true;
            }
            if (button == Keys.MOUSE_LEFT) {
                pressActive = true;
                pressDragged = false;
                pressScreenX = mx;
                pressScreenY = my;
                pressCX = hoverCX;
                pressCZ = hoverCZ;
                pressSelect = boxTool || event.hasShiftDown();
                previewCX = pressCX;
                previewCZ = pressCZ;
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (modalOpen() || layersOpen) {
            pressActive = false;
            panning = false;
            super.mouseDragged(event, dragX, dragY);
            return true;
        }
        if (panning && event.button() == panButton) {
            panDragged = true;
            camera.apply(viewport().drag(dragX, dragY));
            return true;
        }
        if (pressActive && event.button() == Keys.MOUSE_LEFT) {
            boolean first = !pressDragged;
            pressDragged |= Math.abs(event.x() - pressScreenX) > 2 || Math.abs(event.y() - pressScreenY) > 2;
            if (pressDragged && pressSelect) {
                previewCX = chunkAtX(Math.clamp(event.x(), mapX, mapX + mapW - 1));
                previewCZ = chunkAtZ(Math.clamp(event.y(), mapY, mapY + mapH - 1));
            } else if (pressDragged) {
                camera.apply(first ? viewport().drag(event.x() - pressScreenX, event.y() - pressScreenY)
                        : viewport().drag(dragX, dragY));
            }
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (modalOpen() || layersOpen) {
            pressActive = false;
            panning = false;
            super.mouseReleased(event);
            return true;
        }
        if (panning && event.button() == panButton) {
            panning = false;
            if (!panDragged && panWasFree) {
                camera.followPlayer = true;
                toast("已回到玩家位置");
            }
            panDragged = false;
            return true;
        }
        if (pressActive && event.button() == Keys.MOUSE_LEFT) {
            pressActive = false;
            if (!pressDragged) {
                setSelection(pressCX, pressCZ);
                adoptGroupAt(pressCX, pressCZ);
                openGroupInspector();
            } else if (pressSelect) {
                setSelection(pressCX, pressCZ);
                camera.selX1 = previewCX;
                camera.selZ1 = previewCZ;
                openGroupInspector();
            }
            pressDragged = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    /**
     * 单击地图某一格时，自动把"这一格所属的组"设为当前组。
     *
     * <p>以前单击只落一个 1×1 选区，当前组仍是上一次选的那个：想给 g3 补一格，
     * 得先回侧栏点 g3、再回地图点这一格——多一步而且很容易记错自己在改哪个组。
     *
     * <p>只在"没拖动"时触发：拖拽框选常常横跨好几个组，跟着光标一路跳组反而是干扰。
     */
    private void adoptGroupAt(int cx, int cz) {
        // 点选是低频动作，先按服务端全量对一次账：把"其实已经不属于任何组"的格子当场清掉，
        // 不给它留到 1 秒后的定时对账 —— 否则切组那一瞬间它还会被画出来（"幽灵闪一下"）。
        CgMirror.reconcile();
        String owner = CgMirror.ownerOf(cx, cz);
        if (owner == null && CgMirror.pendingPages() > 0) {
            // 同步还在路上（dump 分页还没取完），这一格此刻在镜像里确实是空的。
            // 以前这里会报"不属于任何组"，玩家以为点选失效 —— 说实话更好。
            toast("同步中，还有 " + CgMirror.pendingPages() + " 组没取完，稍等再点");
            CgMapClient.LOGGER.info("点选 " + cx + "," + cz + " → 同步未完成，暂不判定归属");
            return;
        }
        if (owner == null || CgMirror.FOREIGN.equals(owner)) {
            // 点了空地/别人的组不能一声不响：玩家点了看不出任何变化，会以为"这功能没做"。
            // 明确回一句"这一格不归任何组"，比什么都不做诚实。
            toast(CgMirror.FOREIGN.equals(owner)
                    ? "这一格属于别的组"
                    : "这一格不属于任何组");
            CgMapClient.LOGGER.info("点选 " + cx + "," + cz + " → " +
                    (owner == null ? "无归属（空地或未同步）" : "别的组"));
            return;
        }
        if (owner.equals(CgMirror.focused())) {
            toast("已是 " + owner);
            CgMapClient.LOGGER.info("点选 " + cx + "," + cz + " → 已在该组 " + owner);
            return;
        }
        CgMirror.focus(owner);
        layout();
        toast("当前组 → " + owner);
        CgMapClient.LOGGER.info("点选 " + cx + "," + cz + " → 当前组切到 " + owner);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (vertical == 0) {
            return false;
        }
        if (ctxOpen) {
            contextScroll = Math.clamp(contextScroll - (int) Math.signum(vertical), 0, Math.max(0, contextItems - contextRows));
            layout();
            return true;
        }
        if (layersOpen && MapView.layer() == MapLayerRegistry.Y_SLICE) {
            MapView.adjust((int) Math.signum(vertical));
            MapStore.reloadView();
            return true;
        }
        if (layersOpen || modalOpen()) {
            return true;
        }
        if (mouseY >= dockTop && mouseY < height - FOOTER_H) {
            int rows = layoutAnswer();
            if (dock == Dock.QUERY) {
                int delta = (int) -Math.signum(vertical);
                if (queryRaw) {
                    ServerAnswer.scroll(delta, rows);
                } else {
                    queryScroll = Math.clamp(queryScroll + delta, 0,
                            WorkspaceTable.maxOffset(queryFields().size(), queryHeight()));
                }
            } else if (dock == Dock.COMMANDS) {
                commandScroll = Math.clamp(commandScroll - (int) Math.signum(vertical), 0,
                        Math.max(0, Cmd.journal().size() - rows));
            }
            return true;
        }
        if (detailX < width && mouseX >= detailX && mouseY >= sideY && mouseY < dockTop) {
            inspectorScroll = Math.max(0, inspectorScroll - (int) Math.signum(vertical));
            return true;
        }
        if (panelOpen && mouseX >= sideX && mouseX <= sideX + sideW
                && mouseY >= sideY && mouseY <= sideY + sideH) {
            groupScroll = Math.max(0, groupScroll - (int) Math.signum(vertical));
            layout();
            return true;
        }
        if (!inMap(mouseX, mouseY)) {
            return false;
        }
        double factor = Math.pow(1.2, vertical);
        double next = Math.clamp(camera.pxPerBlock * factor, PPB_MIN, PPB_MAX);
        if (next != camera.pxPerBlock) {
            camera.apply(viewport().zoomAt(mouseX, mouseY, next));
        }
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (namingMode != null) {
            super.charTyped(event);
            return true;
        }
        return super.charTyped(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (speedBox != null && speedBox.isFocused()) {
            if (event.key() == Keys.ENTER) {
                submitInlineSpeed(0);
            } else if (event.key() == Keys.ESC) {
                setFocused(null);
                updateSpeedReadback();
            } else {
                super.keyPressed(event);
            }
            return true;
        }
        if (groupSearch != null && groupSearch.isFocused() && event.key() != Keys.ESC) {
            super.keyPressed(event);
            return true;
        }
        if (namingMode != null) {
            if (event.key() == Keys.ESC) {
                namingMode = null;
                nameBuf = "";
                layout();
                return true;
            }
            // KP_ENTER 与 ENTER 是同一个键码（Keys.KP_ENTER = ENTER），比一次就够
            if (event.key() == Keys.ENTER) {
                commitNaming();
                return true;
            }
            // 退格/方向键/输入都交给原版输入框
            super.keyPressed(event);
            return true;
        }

        if ((modalOpen() || layersOpen) && event.key() != Keys.ESC) {
            super.keyPressed(event);
            return true;
        }
        switch (event.key()) {
            case Keys.ESC -> {
                if (ctxOpen) {
                    ctxOpen = false;
                } else if (layersOpen) {
                    layersOpen = false;
                } else if (advOpen) {
                    advOpen = false;
                } else if (pressActive || panning) {
                    pressActive = false;
                    panning = false;
                } else if (dockOpen) {
                    dockOpen = false;
                } else if (panelOpen || compactInspector) {
                    panelOpen = false;
                    compactInspector = false;
                } else if (camera.hasSelection) {
                    camera.hasSelection = false;
                } else {
                    onClose();
                }
                return true;
            }
            case com.mojang.blaze3d.platform.InputConstants.KEY_SPACE -> {
                doAction("workspace:center");
                return true;
            }
            case Keys.R -> {
                doAction("rail:sync");
                return true;
            }
            case Keys.T -> {
                if (!Op.hasCgCommands()) {
                    toast("当前连接没有公开 /cg 命令");
                    return true;
                }
                costOpen = true;
                Cmd.queue(Cg.cost());
                lastCostReq = System.currentTimeMillis();
                toast("正在取 /cg cost …");
                return true;
            }
            case Keys.N -> {
                namingMode = "create";
                nameBuf = "";
                return true;
            }
            case Keys.TAB -> {
                cycleGroup();
                return true;
            }
            case Keys.G -> {
                doAction("dock:COMMANDS");
                return true;
            }
            case Keys.LEFT -> {
                nudge(-16.0, 0);
                return true;
            }
            case Keys.RIGHT -> {
                nudge(16.0, 0);
                return true;
            }
            case Keys.UP -> {
                nudge(0, -16.0);
                return true;
            }
            case Keys.DOWN -> {
                nudge(0, 16.0);
                return true;
            }
            case Keys.C -> {
                if (camera.hasSelection && minecraft != null) {
                    minecraft.keyboardHandler.setClipboard(camera.selX0 + " " + camera.selZ0 + " " + camera.selX1 + " " + camera.selZ1);
                    toast("选区区块坐标已复制");
                }
                return true;
            }
            default -> {
                return super.keyPressed(event);
            }
        }
    }

    // ---------------------------------------------------------------- 行为

    private void openGroupInspector() {
        panelOpen = true;
        compactInspector = false;
        if (compactLayout()) {
            dockOpen = false;
        }
        layout();
    }

    private void setSelection(int cx, int cz) {
        inspectorScroll = 0;
        camera.selX0 = cx;
        camera.selZ0 = cz;
        camera.selX1 = cx;
        camera.selZ1 = cz;
        camera.hasSelection = true;
    }

    /**
     * 键盘平移。
     *
     * <p>必须同时退出“跟随玩家”：layout() 每帧都会把视图中心拉回玩家，
     * 不退出的话方向键按下去下一帧就被扯回来——表现就是“方向键没反应”。
     *
     * <p>参数单位是<b>方块</b>，直接加到 {@code camera.centerBX/camera.centerBZ}（这两个字段就是方块坐标）。
     * 早期版本写成 {@code dxBlocks / camera.pxPerBlock}，把“块”当成了“像素”：
     * 放大到 4 px/块时按一下只移动半格，缩到 0.25 px/块时又跳 8 格——同一个键在不同缩放级别下手感完全不同。
     */
    private void nudge(double dxBlocks, double dzBlocks) {
        camera.followPlayer = false;
        camera.centerBX += dxBlocks;
        camera.centerBZ += dzBlocks;
    }

    private void cycleGroup() {
        List<String> names = CgMirror.names();
        if (names.isEmpty()) {
            return;
        }
        String current = CgMirror.focusedOrFirst();
        int idx = names.indexOf(current);
        String next = names.get((idx + 1) % names.size());
        CgMirror.focus(next);
        layout();
    }

    private void syncNow() {
        syncAll();
    }

    /**
     * 全量同步：{@code /cg list}（组的权威清单）+ 每个组从第 1 页开始拉全部区块。
     *
     * <p>为什么"全量"：以前每个组只拉前 200 格，3000 格的组在图上只有一小片有颜色，
     * 剩下全是"空闲"。现在按 {@code 第 p/n 页} 一路拉到底，OWNER 是完整的。
     * 拉到的东西只进镜像，不弹答案面板（{@code beginQuietSync}），连开十几个组也不会糊屏。
     */
    private void syncAll() {
        syncAll(true);
    }

    private void syncAll(boolean announce) {
        if (!Op.hasCgCommands()) {
            toast("当前连接未提供 /cg 命令");
            return;
        }
        CgMirror.beginQuietSync(15000L);
        refreshSummary();
        Cmd.queue(Cg.list());
        CgMirror.enqueueAllChunks();
        if (announce) {
            toast("正在同步组列表和各组区块");
        }
    }

    private void refreshSummary() {
        nextSummaryRefresh = System.currentTimeMillis() + 5000L;
        Cmd.queue(Cg.listJson());
    }

    /** 写操作之后排一次自动同步（1.2 秒后跑，给服务端留出处理时间）。 */
    private void requestSync() {
        nextSyncAt = System.currentTimeMillis() + 1200L;
    }

    private void commitNaming() {
        String name = nameBuf.trim();
        String mode = namingMode;
        namingMode = null;
        if ("copy".equals(mode)) {
            String source = CgMirror.focusedOrFirst();
            if (source == null || !name.matches("[A-Za-z0-9_.-]+") || CgMirror.known(name)) {
                toast("复制需要明确源组，以及一个未使用的合法目标组名");
                return;
            }
            String command = Cg.copy(source, name);
            confirmCommands("复制机器组 · " + source + " → " + name, "创建新目标组并复制区块", List.of(command), () -> {
                Cmd.queue(command);
                requestSync();
            });
            return;
        }
        if ("merge".equals(mode)) {
            String target = CgMirror.focusedOrFirst();
            if (name.isEmpty()) {
                toast("要填一个组名");
                return;
            }
            if (!name.matches("[A-Za-z0-9_.\\-]+")) {
                toast("组名只能包含字母、数字和 _ . -");
                return;
            }
            if (target == null) {
                toast("没有可合并的目标组");
                return;
            }
            if (target.equals(name)) {
                toast("源和目标不能是同一个组");
                return;
            }
            // 服务端顺序：merge <源> <目标>；源组会被删掉，所以镜像里也要把它摘掉
            confirmGroupChange("合并", name + " → " + target, Cg.merge(name, target));
            return;
        }
        if ("fill".equals(mode)) {
            if (name.isEmpty() || !name.matches("[A-Za-z0-9_.\\-]+")) {
                toast("组名只能包含字母、数字和 _ . -");
                return;
            }
            if (!camera.hasSelection) {
                toast("选区已经没了，重新框一个");
                return;
            }
            if (CgMirror.known(name)) {
                toast("组 " + name + " 已存在（要往里加格子就用右键「加入选区」）");
                return;
            }
            int total = selArea();
            if (total > 4096) {
                toast("选区超过 4096 格，不能原子建组");
                return;
            }
            int x1 = camera.selX0;
            int z1 = camera.selZ0;
            int x2 = camera.selX1;
            int z2 = camera.selZ1;
            int foreign = selForeignCount();
            String command = Cg.createFill(name, x1, z1, x2, z2);
            confirmCommands("按选区创建 · " + name, "原子创建并加入 " + total + " 格", List.of(command), () -> {
                CgMirror.beginExpect(total, foreign);
                Cmd.queue(command);
                Cmd.queue(Cg.list());
                dock = Dock.COMMANDS;
                dockOpen = true;
            });
            return;
        }
        if (name.isEmpty()) {
            Cmd.now(Cg.newGroup());
            toast("已请求自动命名建组，等待服务端回执");
            return;
        }
        if (!name.matches("[A-Za-z0-9_.\\-]+")) {
            toast("组名只能包含字母、数字和 _ . -");
            return;
        }
        Cmd.now(Cg.create(name));

        toast("已请求创建 " + name + "，等待服务端回执");
    }

    /**
     * 把选区拆成若干条 {@code /cg fillat} 排队发出。
     *
     * <p>为什么不能只发一条：
     * <ul>
     *   <li>服务端有单次面积上限（4096 区块），超了整条拒绝，界面上却已经画好了——看起来"地图上有但不生效"；</li>
     *   <li>队伍配额/组上限也是整条判断，篮子越小越不容易被一刀切；</li>
     *   <li>拆开之后每条的回执都能对上，失败能精确退回那一块，而不是整片谎报。</li>
     * </ul>
     */
    private void submitFill(String group, int x1, int z1, int x2, int z2) {
        queueRect(RectCommandPlan.Operation.ADD, group, x1, z1, x2, z2);
    }

    private void queueRect(RectCommandPlan.Operation operation, String group, int x1, int z1, int x2, int z2) {
        if (!Op.hasCgCommands() || group == null) {
            toast("需要已连接的 ChunkGovernor 与明确的目标组");
            return;
        }
        RectCommandPlan plan;
        try {
            plan = RectCommandPlan.create(operation, group, x1, z1, x2, z2);
        } catch (IllegalArgumentException invalid) {
            toast(invalid.getMessage());
            return;
        }
        String title = switch (operation) {
            case ADD -> "加入选区";
            case REMOVE -> "移除选区";
            case XOR -> "翻转选区";
        };
        confirmCommands(title + " · " + group, "选区 " + plan.area() + " 格，端点包含",
                plan.parts().stream().map(RectCommandPlan.Part::command).toList(), () -> {
                    for (var part : plan.parts()) {
                        Cmd.queue(part.command());
                    }
                    Cmd.queue(Cg.list());
                    dock = operation == RectCommandPlan.Operation.ADD ? Dock.TASKS : Dock.COMMANDS;
                    dockOpen = true;
                });
    }

    /** 图标栏几何命中：返回该位置上的 action（{@code rail:xxx}），没命中返回 null。 */
    private void doAction(String action) {
        String group = CgMirror.focusedOrFirst();
        CgMirror.Group info = CgMirror.group(group);
        if (action == null) {
            return;
        }
        String[] parts = action.split(":", 2);
        String kind = parts[0];
        String arg = parts.length > 1 ? parts[1] : "";

        switch (kind) {
            case "query" -> queryRaw = !queryRaw;
            case "dock" -> {
                Dock next = Dock.valueOf(arg);
                dockOpen = !dockOpen || dock != next;
                dock = next;
                if (dockOpen && compactLayout()) {
                    panelOpen = false;
                    compactInspector = false;
                }
            }
            case "context" -> {
                if ("owner".equals(arg)) {
                    String owner = CgMirror.ownerOf(ctxCX, ctxCZ);
                    if (owner == null || CgMirror.FOREIGN.equals(owner) || !Op.hasCgCommands()) {
                        toast("该区块没有可查询的已确认组名");
                    } else {
                        openQuery(Cg.statusOf(owner), owner, null);
                    }
                } else {
                    contextPage = Integer.parseInt(arg);
                    contextScroll = 0;
                }
            }
            case "batch" -> {
                String command = Cg.stateAll(arg, List.of("*"));
                confirmCommands("批量切换状态 · " + arg, "影响当前维度内全部可管理组（*）", List.of(command), () -> {
                    Cmd.queue(command);
                    requestSync();
                    dock = Dock.COMMANDS;
                    dockOpen = true;
                });
                return;
            }
            case "workspace" -> {
                switch (arg) {
                    case "box" -> boxTool = !boxTool;
                    case "selection-tab" -> {
                        compactInspector = true;
                        panelOpen = false;
                    }
                    case "group-tab" -> {
                        panelOpen = true;
                        compactInspector = false;
                    }
                    case "close-inspector" -> {
                        panelOpen = false;
                        compactInspector = false;
                    }
                    case "center" -> camera.followPlayer = true;
                    case "in", "out" -> {
                        double next = Math.clamp(camera.pxPerBlock * ("in".equals(arg) ? 1.2 : 1 / 1.2),
                                PPB_MIN, PPB_MAX);
                        camera.apply(viewport().zoomAt(mapX + mapW / 2.0, mapY + mapH / 2.0, next));
                    }
                    default -> { }
                }
            }
            case "rail" -> {
                switch (arg) {
                    case "groups" -> {
                        panelOpen = !panelOpen;
                        compactInspector = false;
                        if (panelOpen && compactLayout()) {
                            dockOpen = false;
                        }
                    }
                    case "layers" -> layersOpen = !layersOpen;
                    case "grid" -> showGrid = !showGrid;
                    case "heat" -> {
                        camera.heatOn = !camera.heatOn;
                        if (camera.heatOn && !CostData.hasData()) {
                            long now = System.currentTimeMillis();
                            if (CostData.fullAlive(now) || CostData.shouldProbeFull(now)) {
                                CostData.noteFullRequest(now);
                                Cmd.queue(Cg.cost());
                            } else {
                                Cmd.queue(Cg.myTop());
                            }
                        }
                    }
                    case "cost" -> {
                        costOpen = !costOpen;
                        if (costOpen) {
                            Cmd.queue(Cg.cost());
                        }
                    }
                    case "sync" -> syncNow();
                    case "refresh-cache" -> confirmCacheRefresh();
                    case "quiet" -> {
                        ChatFilter.toggle();
                        toast(ChatFilter.hiding()
                                ? "静默显示：开（CG 数据行不再刷聊天栏，地图照常取数）"
                                : "静默显示：关（服务端面板/列表重新显示在聊天栏）");
                    }
                    case "panel" -> {
                        if (group != null) {
                            Cmd.now(Cg.panel(group));
                            toast("已请求 /cg menu " + group);
                        } else {
                            toast("先选一个组");
                        }
                    }
                    default -> {
                    }
                }
            }
            case "adv" -> advOpen = !advOpen;
            case "speed-inline" -> submitInlineSpeed("up".equals(arg) ? 25 : -25);
            case "param" -> {
                openParameter(arg, info);
                return;
            }
            case "inspect" -> inspectAction(arg);
            case "visibility" -> {
                switch (arg) {
                    case "terrain" -> camera.showTerrain = !camera.showTerrain;
                    case "terrain-off" -> camera.showTerrain = false;
                    case "ownership" -> camera.showOwners = !camera.showOwners;
                    case "runtime" -> camera.showRuntime = !camera.showRuntime;
                    case "cost" -> camera.heatOn = !camera.heatOn;
                    case "selection" -> camera.showSelection = !camera.showSelection;
                    default -> { }
                }
            }
            case "marker" -> camera.toggleMarker(ctxCX, ctxCZ);
            case "terrain" -> {
                MapView.select(MapLayerRegistry.valueOf(arg));
                camera.showTerrain = true;
                MapStore.reloadView();
            }
            case "layer" -> {
                switch (arg) {
                    case "height" -> {
                        int value = parseIntOr(sliceBox == null ? null : sliceBox.getValue(), Integer.MIN_VALUE);
                        if (MapView.setSlice(value)) {
                            MapStore.reloadView();
                        } else {
                            toast("Y 高度须为 " + MapView.minY() + "–" + MapView.maxY() + " 的整数");
                        }
                    }
                    case "mode" -> {
                        MapView.toggle();
                        MapStore.reloadView();
                        toast("图层 → " + MapView.label());
                    }
                    case "-1", "+1" -> {
                        MapView.adjust(Integer.parseInt(arg));
                        MapStore.reloadView();
                    }
                    case "-8" -> {
                        MapView.adjust(-8);
                        MapStore.reloadView();
                        toast("图层 → " + MapView.label());
                    }
                    case "+8" -> {
                        MapView.adjust(8);
                        MapStore.reloadView();
                        toast("图层 → " + MapView.label());
                    }
                    default -> {
                    }
                }
            }
            // 单区块占用：服务端 /cg cost chunk <x> <z>（结果进面板，聊天里也能看）
            case "occ" -> {
                if (!Op.hasCgCommands()) {
                    toast("当前连接没有公开 /cg 命令");
                    return;
                }
                if ("area".equals(arg) && camera.hasSelection) {
                    openQuery(Cg.costArea(camera.selX0, camera.selZ0, camera.selX1, camera.selZ1), null, null);
                } else {
                    openQuery(Cg.costChunk(ctxCX, ctxCZ), CgMirror.ownerOf(ctxCX, ctxCZ), CgMirror.pack(ctxCX, ctxCZ));
                }
                toast("查询已排队");
            }
            case "state" -> {
                if (group == null) {
                    toast("先选一个组");
                    return;
                }
                switch (arg) {
                    case "pause" -> {
                        sendNow(Cg.pause(group));
                    }
                    case "always" -> {
                        sendNow(Cg.always(group));
                    }
                    case "normal" -> {
                        sendNow(Cg.normal(group));
                    }
                    case "unload" -> {
                        sendNow(Cg.unload(group));
                    }
                    default -> {
                    }
                }
                // 发送后请求服务端返回当前组状态。
                requestAuthority(group);
            }
            case "speed" -> {
                if ("show".equals(arg)) {
                    if (group != null) {
                        requestAuthority(group);
                    }
                    return;
                }
                if (group == null) {
                    toast("先选一个组");
                    return;
                }
                int delta = arg.startsWith("+") ? Integer.parseInt(arg.substring(1)) : Integer.parseInt(arg);
                int base = info == null ? 100 : info.speedPercent;
                int next = Math.max(0, Math.min(500, base + delta));
                sendNow(Cg.speed(group, next));
                toast("已请求 " + group + " 速度 " + next + "%");
                requestAuthority(group);
            }
            case "rt" -> {
                if (group == null) {
                    toast("先选一个组");
                    return;
                }
                Cmd.now(Cg.randomTick(group, arg));
            }
            case "auto" -> {
                if (group == null) {
                    toast("先选一个组");
                    return;
                }
                boolean on = "on".equals(arg);
                Cmd.now(Cg.auto(group, on));
            }
            // 定时切换（服务端 /cg later <组> <秒> <状态>，off 取消）。
            // 秒数先给固定档：5 分钟，够覆盖"今晚想让它冻结"这类用法，又不至于要开输入框。
            case "later" -> {
                if (group == null) {
                    toast("先选一个组");
                    return;
                }
                if ("off".equals(arg)) {
                    Cmd.now(Cg.laterOff(group));
                    toast(group + " 的定时已取消");
                    return;
                }
                String[] lp = arg.split(":", 2);
                int seconds = lp.length > 1 ? parseIntOr(lp[1], 300) : 300;
                String state = lp[0];
                Cmd.now(Cg.later(group, seconds, state));
                toast(group + " → " + (seconds / 60) + " 分钟后切到 " + state);
            }
            // 全服排行（服务端 /cg top ...）：结果走答案面板，不占主面板的布局
            case "top" -> {
                Cmd.now(Cg.topGroups());
                toast("正在取全服排行…");
            }
            case "radius" -> {
                if (group == null) {
                    toast("先选一个组");
                    return;
                }
                int value;
                if ("apply".equals(arg)) {
                    value = parseIntOr(radiusBox == null ? null : radiusBox.getValue(), -1);
                    if (value < 0 || value > 32) {
                        toast("激活半径须为 0–32 的整数");
                        return;
                    }
                    if (radiusBox != null) {
                        radiusBox.setValue(String.valueOf(value));
                    }
                } else {
                    value = parseIntOr(arg, 0);
                }
                Cmd.now(Cg.radius(group, value));
                toast(group + " 激活半径 = " + (value == 0 ? "默认" : value + " 区块"));
            }
            case "budget" -> {
                if (group == null) {
                    toast("先选一个组");
                    return;
                }
                int value;
                if ("apply".equals(arg)) {
                    value = parseIntOr(budgetBox == null ? null : budgetBox.getValue(), -1);
                    if (value < 0 || value > 4096) {
                        toast("区块预算须为 0–4096 的整数");
                        return;
                    }
                    if (budgetBox != null) {
                        budgetBox.setValue(String.valueOf(value));
                    }
                } else {
                    value = parseIntOr(arg, 0);
                }
                Cmd.now(Cg.budget(group, value));
                toast("区块预算 → " + (value == 0 ? "不限" : value));
            }
            case "sel" -> handleSelectionAction(arg, group);
            case "grp" -> {
                if ("settings".equals(arg) || "details".equals(arg) || "locate".equals(arg)) {
                    if (group == null) {
                        toast("先选一个组");
                    } else if ("settings".equals(arg)) {
                        openGroupSettings(group);
                    } else if ("locate".equals(arg)) {
                        locateGroup(group);
                    } else if (Op.hasCgCommands()) {
                        openQuery(Cg.statusOf(group), group, null);
                    }
                    return;
                }
                handleGroupAction(arg, group);
            }
            case "toggle" -> {
                if (group == null) {
                    toast("先选一个组");
                    return;
                }
                Cmd.now(Cg.toggle(group, ctxCX, ctxCZ));
                toast("已请求翻转 [" + ctxCX + "," + ctxCZ + "]");
            }
            default -> {
            }
        }
        // 写操作之后自动再同步一次：删组/清空/填充/改状态都会改变服务端归属，
        // 不同步就会出现"删掉了、地图上那一片标记还亮着"。
        if (kind.equals("state") || kind.equals("speed") || kind.equals("rt")
                || kind.equals("auto") || kind.equals("radius") || kind.equals("budget")
                || kind.equals("toggle")) {
            requestSync();
        }
        layout();
    }

    private void inspectAction(String action) {
        if ("locate".equals(action) && camera.hasSelection) {
            String owner = CgMirror.ownerOf(camera.selX0, camera.selZ0);
            if (owner == null || CgMirror.FOREIGN.equals(owner)) {
                toast("没有已确认的所属组");
            } else {
                locateGroup(owner);
            }
            return;
        }
        if (!camera.hasSelection || !Op.hasCgCommands()) {
            toast("需要有效选区和 ChunkGovernor 连接");
            return;
        }
        int x = camera.selX0;
        int z = camera.selZ0;
        String owner = CgMirror.ownerOf(x, z);
        String command = switch (action) {
            case "status" -> Cg.costChunk(x, z);
            case "cost" -> selArea() == 1 ? Cg.costChunk(x, z)
                    : Cg.costArea(Math.min(x, camera.selX1), Math.min(z, camera.selZ1),
                            Math.max(x, camera.selX1), Math.max(z, camera.selZ1));
            case "group" -> owner == null || CgMirror.FOREIGN.equals(owner) ? null : Cg.statusOf(owner);
            case "ranking" -> Cg.myTop();
            default -> null;
        };
        if ("batch".equals(action)) {
            minecraft.setScreenAndShow(new SelectionActionsScreen(this, selectionText(), CgMirror.focused(),
                    this::doAction));
        } else if (command != null) {
            boolean chunk = "status".equals(action) || ("cost".equals(action) && selArea() == 1);
            openQuery(command, chunk || "group".equals(action) ? owner : null, chunk ? CgMirror.pack(x, z) : null);
        } else {
            toast("没有已确认的所属组");
        }
    }

    private void handleSelectionAction(String arg, String group) {
        if (!camera.hasSelection) {
            return;
        }
        if (group == null && !"cancel".equals(arg)) {
            toast("先选一个组");
            return;
        }
        switch (arg) {
            case "add" -> {
                submitFill(group, camera.selX0, camera.selZ0, camera.selX1, camera.selZ1);
            }
            case "rm", "xor" -> queueRect("rm".equals(arg) ? RectCommandPlan.Operation.REMOVE
                    : RectCommandPlan.Operation.XOR, group, camera.selX0, camera.selZ0, camera.selX1, camera.selZ1);
            case "cancel" -> {
                camera.hasSelection = false;
                toast("已取消选区");
            }
            default -> {
            }
        }
    }

    private void openGroupSettings(String group) {
        if (minecraft == null || !Op.hasCgCommands()) {
            return;
        }
        var world = minecraft.level;
        minecraft.setScreenAndShow(new SettingsScreen(this, "调整机器组 · " + group, "保存机器组参数",
                List.of(SettingsScreen.Field.integer("执行速度（%）", 0, 500, value -> Cg.speed(group, value)),
                        new SettingsScreen.Field("随机刻", "auto 或 0–5", input -> {
                            if ("auto".equalsIgnoreCase(input)) {
                                return Cg.randomTick(group, "auto");
                            }
                            int value = Integer.parseInt(input);
                            if (value < 0 || value > 5) {
                                throw new IllegalArgumentException();
                            }
                            return Cg.randomTick(group, Integer.toString(value));
                        }),
                        SettingsScreen.Field.integer("激活半径（0 = 默认）", 0, 32, value -> Cg.radius(group, value)),
                        SettingsScreen.Field.integer("区块预算（0 = 不限）", 0, 4096, value -> Cg.budget(group, value))),
                false, () -> minecraft.level == world && Op.hasCgCommands(), command -> {
                    Cmd.queue(command);
                    requestSync();
                }));
    }

    private void confirmCacheRefresh() {
        if (MapStore.refreshingCache()) {
            toast("正在刷新地形缓存");
            return;
        }
        minecraft.setScreenAndShow(new net.minecraft.client.gui.screens.ConfirmScreen(confirmed -> {
            minecraft.setScreenAndShow(this);
            if (confirmed && MapStore.refreshCache()) {
                toast("正在刷新当前维度和图层的地形缓存");
            }
        }, Component.literal("刷新当前图层缓存？"),
                Component.literal("已加载区块会重新采样，未加载区块会从这一图层的缓存删除。")));
    }

    private void openParameter(String parameter, CgMirror.Group group) {
        if (group == null || !Op.hasCgCommands()) {
            toast("请先选择机器组");
            return;
        }
        var level = minecraft.level;
        var connection = minecraft.getConnection();
        switch (parameter) {
            case "random" -> parameterScreen("随机刻（-1 = 自动）", group, group.randomTicksKnown ? group.randomTicks : null,
                    -1, 8, 1, value -> Cg.randomTick(group.name, value == -1 ? "auto" : Integer.toString(value)),
                    level, connection);
            case "radius" -> parameterScreen("邻近半径（0 = 默认）", group, group.radiusKnown ? group.nearRadius : null,
                    0, 32, 1, value -> Cg.radius(group.name, value), level, connection);
            case "budget" -> parameterScreen("区块预算（0 = 不限）", group, group.budgetKnown ? group.budgetChunks : null,
                    0, 4096, 16, value -> Cg.budget(group.name, value), level, connection);
            default -> { }
        }
    }

    private void parameterScreen(String title, CgMirror.Group group, Integer current, int min, int max, int step,
                                 java.util.function.IntFunction<String> command, ClientLevel level,
                                 net.minecraft.client.multiplayer.ClientPacketListener connection) {
        minecraft.setScreenAndShow(new GroupParameterScreen(this, title, group.name, current, min, max, step, value -> {
            if (minecraft.level == level && minecraft.getConnection() == connection && Op.hasCgCommands()) {
                Cmd.queue(command.apply(value));
                requestSync();
                toast("已提交，等待服务端回执");
            }
        }));
    }

    private void handleGroupAction(String arg, String group) {
        switch (arg) {
            case "new" -> {
                namingMode = "create";
                nameBuf = "";
            }
            case "merge" -> {
                if (group == null) {
                    toast("先选一个组（合并的目标）");
                    return;
                }
                // 语义固定为"把别人并进来"：源组会被服务端删掉，当前组保持不变
                namingMode = "merge";
                nameBuf = "";
                toast("输入要并入 " + group + " 的组名");
            }
            case "clear" -> {
                if (group == null) {
                    return;
                }
                confirmGroupChange("清空", group, Cg.clear(group));
            }
            case "del" -> {
                if (group == null) {
                    return;
                }
                confirmGroupChange("删除", group, Cg.delete(group));
            }
            case "copy" -> {
                if (group == null) {
                    return;
                }
                namingMode = "copy";
                nameBuf = freeCopyName(group);
            }
            case "newfill" -> {
                if (!camera.hasSelection) {
                    toast("先框一个选区，再建组");
                    return;
                }
                // 走服务端 createfill：建组 + 填格是一个事务，失败了不会留下一个空组
                namingMode = "fill";
                nameBuf = "";
                toast("输入新组名（选区会一起建好，最多 4096 格原子完成）");
            }
            case "undo" -> {
                Cmd.now(Cg.undo());
                requestSync();
                toast("已请求 /cg undo");
            }
            case "panel" -> {
                if (group != null) {
                    Cmd.now(Cg.panel(group));
                    toast("已请求原生面板");
                }
            }
            default -> {
            }
        }
    }

    private void confirmGroupChange(String action, String group, String command) {
        if (minecraft == null || !Op.hasCgCommands()) {
            return;
        }
        String impact = switch (action) {
            case "清空" -> "移除组内全部区块，保留组本身";
            case "删除" -> "删除组及其区块归属";
            case "合并" -> "按源组 → 目标组转移区块，源组会被移除";
            default -> "修改服务端机器组";
        };
        confirmCommands(action + "机器组 · " + group, impact, List.of(command), () -> {
            Cmd.queue(command);
            requestSync();
            dock = Dock.COMMANDS;
            dockOpen = true;
        });
    }

    private void confirmCommands(String title, String impact, List<String> commands, Runnable submit) {
        if (!Op.hasCgCommands()) {
            toast("当前没有 ChunkGovernor 命令");
            return;
        }
        var connection = minecraft.getConnection();
        var level = minecraft.level;
        closeAll();
        minecraft.setScreenAndShow(new CommandConfirmScreen(this, title, impact, commands, () -> {
            if (minecraft.getConnection() == connection && minecraft.level == level && Op.hasCgCommands()) {
                submit.run();
            }
        }));
    }

    private String freeCopyName(String source) {
        String base = source + "_c";
        if (!CgMirror.known(base)) {
            return base;
        }
        for (int i = 2; i < 100; i++) {
            if (!CgMirror.known(base + i)) {
                return base + i;
            }
        }
        return base + "_x";
    }

    private void toast(String message) {
        toast = message;
        toastUntil = System.currentTimeMillis() + 2600;
    }

    /**
     * 发一条"玩家明确点了一下"的命令，并在动作栏回显它到底发了什么。
     *
     * <p>回显的理由：以前点侧栏只是发一条命令，玩家看不到任何"服务端收到了"的证据，
     * 一旦被拒（配额/权限/组名），观感就是"点了没反应"。现在动作栏直接写 {@code → /cg pause g1}，
     * 有问题时截这张图就能定位。
     */
    private void sendNow(String command) {
        Cmd.now(command);
        // 26.3 的 LocalPlayer 没有 displayClientMessage，直接用地图自己的提示条回显
        toast("→ /" + command);
    }

    /**
     * 改完状态/速度后请求一份"服务端权威"的面板。
     *
     * <p>用 {@link Cmd#queue} 而不是 {@code now}：服务端面板有 4 tick 防刷屏冷却，
     * 紧跟 {@code now} 发的第二条会被吞回执，等于白问。
     */
    private void requestAuthority(String group) {
        if (group == null) {
            return;
        }
        Cmd.queue(Cg.panel(group));
        Cmd.queue(Cg.list());
    }

    // ---------------------------------------------------------------- 自测入口（只给 -Dcgmap.selftest.* 用）

    /** 走和侧栏图层按钮**完全同一条**路径切换视图层（arg = {@code mode} / {@code -8} / {@code +8}）。 */
    public void debugLayer(String arg) {
        doAction("layer:" + arg);
    }

    /** 当前视图层 + 一个基准点（区块 0,0 的方块 0,0）的采样结果，用来验证"改图层后重采样"。 */
    public String debugView() {
        var lvl = net.minecraft.client.Minecraft.getInstance().level;
        if (lvl == null) {
            return MapView.viewId() + " no-level";
        }
        int y = MapStore.chunkHeight(0, 0);
        return MapView.viewId() + " label=" + MapView.label()
                + " y@0,0=" + (y == MapView.NOTHING ? "-" : String.valueOf(y))
                + " stats=" + MapStore.debugStats();
    }

    /** 右键"查此区块占用"的同一条路径：把光标格定到玩家脚下，再发 /cg cost chunk。 */
    public void debugQueryOccupied() {
        var lvl = net.minecraft.client.Minecraft.getInstance().level;
        if (lvl == null) {
            return;
        }
        var p = net.minecraft.client.Minecraft.getInstance().player;
        if (p == null) {
            return;
        }
        ctxCX = p.chunkPosition().x;
        ctxCZ = p.chunkPosition().z;
        doAction("occ");
    }

    /** 服务端问答面板（{@code /cg cost chunk}、{@code /cg log ...}）的当前内容。 */
    public String debugAnswer() {
        if (!ServerAnswer.visible()) {
            return "none";
        }
        List<String> lines = ServerAnswer.lines();
        String head = lines.isEmpty() ? "" : lines.get(0);
        return ServerAnswer.title() + " | " + lines.size() + " 行 | " + head;
    }

    /**
     * 从 mod 元数据取 {@code x.y.z}（去掉 {@code +26.3} 这种 MC 版本后缀）。
     *
     * <p>取不到时返回 {@code "dev"}：本地（未打包/IDE 跑）时宁可显示 dev，也不写死一个可能过期的号。
     */
    private static String modVersion(String modId) {
        return FabricLoader.getInstance().getModContainer(modId)
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .map(version -> version.split("\\+")[0])
                .orElse("dev");
    }
}


