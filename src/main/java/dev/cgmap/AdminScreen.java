package dev.cgmap;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * OP 管理界面：ChunkGovernor 的 {@code /cg admin} 系命令的图形壳子。
 *
 * <p>定位和地图界面一样——<b>只发包，不做权威判断</b>：
 * <ul>
 *   <li>每个按钮 = 一条真实的 {@code /cg ...} 命令（全部集中在 {@link Cg}）；</li>
 *   <li>面板里显示的文字是服务端原话（剥掉颜色码），不是本地推测；</li>
 *   <li>服务端拒绝（未知命令/无权限）时立刻退出并提示，别让玩家对着一个空面板点。</li>
 * </ul>
 *
 * <p>入口在 {@link ChunkMapScreen} 左侧图标栏的「管」，只有命令树里存在 {@code /cg admin}
 * 的玩家（权限等级 ≥2）才打得开——见 {@link Op#allowed()}。
 */
public final class AdminScreen extends Screen {

    private static final int PAD = 6;
    private static final int BTN_H = 18;
    private static final int GAP = 3;
    private static final int ROW_STEP = 20;
    private static final int LINE = 10;

    private static final int C_BG = 0xF0080B10;
    private static final int C_PANEL = 0xF0131922;
    private static final int C_PANEL_HI = 0xFF1B2430;
    private static final int C_BORDER = 0xFF28323E;
    private static final int C_TEXT = 0xFFE6EDF3;
    private static final int C_MUTED = 0xFF8B98A5;
    private static final int C_DIM = 0xFF5A6674;
    private static final int C_ACCENT = 0xFF4C8DFF;
    private static final int C_OK = 0xFF3DDC97;
    private static final int C_WARN = 0xFFF5C044;
    private static final int C_DANGER = 0xFFFF6B6B;

    private static final String[] TAB_NAMES = {
            "总览", "配额", "队伍", "审批", "成本与随机刻", "诊断与维护", "限制设置", "日志与诊断", "计量设置"};
    private static final int[] MAIN_TABS = {0, 1, 2, 3, 4, 7};

    /**
     * 每个页签有几行按钮（输入框另算）。和 {@link #layout()} 里的 switch 必须一致。
     *
     * <p>以前"维护"一页塞了 9 行按钮，而这里只声明了 5 行，于是输入框和文本区按 5 行算，
     * <b>按钮压到输入框和日志区上</b>——用户看到的"按钮互相覆盖"就是这来的。现在拆成
     * 「维护」（重载/诊断/日志工具）与「调参」（限额/一刀切/预算/模式/排查），每页都不超过 4 行。
     */
    private static int btnRows(int tab) {
        return switch (tab) {
            case 0 -> 2;
            case 1 -> 2;
            case 2 -> 3;
            case 3 -> 2;
            case 4 -> 2;
            case 5 -> 3;
            case 6 -> 1;
            case 7 -> 2;
            case 8 -> 3;
            default -> 5;
        };
    }

    /** 输入框占几行：日志页要"人/组/区块"一行 + "关键词"一行。 */
    private static int inputRows(int tab) {
        if (!hasInputs(tab)) {
            return 0;
        }
        return tab == 7 ? 2 : 1;
    }

    /**
     * 这个页签下面有没有输入框。
     *
     * <p>维护页 1.8.0 起只剩"重载/诊断/日志工具"，没有数值框（那些都搬去调参页了），
     * 所以这里要把它排掉，否则会白留一行空位把文字区往下推。
     */
    private static boolean hasInputs(int tab) {
        return tab != 0 && tab != 4 && tab != 5 && tab != 6;
    }

    // ---------------------------------------------------------------- 跨开关保留的服务端文本

    /** 服务端原话（已剥颜色码）。服务器换文案最多导致这里难看，不会崩。 */
    private static final List<String> LOG = new ArrayList<>();
    /** {@code /cg quota list} 与 {@code /cg team list} 里解析出的队伍名。 */
    private static final List<String> TEAMS = new ArrayList<>();
    /** {@code /cg apply list} 里解析出的申请编号。 */
    private static final List<Long> APPLY_IDS = new ArrayList<>();
    /** 这几毫秒内到达的系统消息算作"我们刚发的命令的回执"。 */
    private static long captureUntil;

    private static final Pattern TEAM_LINE = Pattern.compile("^(.+?)\\s+([\\d.]+)/([\\d.]+)ms\\s+(?:\\[|组=)");
    private static final Pattern APPLY_LINE = Pattern.compile("^#(\\d+)\\s+");
    private static final Pattern APPROVAL_ROW =
            Pattern.compile("^#(\\d+)\\s+(\\S+)\\s+(.*?)(?:\\s*\\[批准].*)?$");

    private final ChunkMapScreen parent;

    private int tab;
    private int scroll;
    private boolean rawReplies;
    private Button replyToggle;
    private String selectedTeam = "";
    private long selectedApply = -1;
    private String toast;
    private long toastUntil;

    private int builtTab = -1;
    private int builtW = -1;
    private int builtH = -1;

    private EditBox msBox;
    private EditBox teamBox;
    private EditBox playerBox;
    private EditBox groupBox;
    private EditBox idBox;
    private EditBox limitBox;
    /** 日志页：人 / 组 / 区块 / 关键词，四个框拼成 {@code /cg log q} 的 spec。 */
    private EditBox logByBox;
    private EditBox logGroupBox;
    private EditBox logChunkBox;
    private EditBox logTextBox;
    /** 日志页当前页码（1 = 最新一页）。 */
    private int logPage = 1;

    private record Btn(int x, int y, int w, int h, String label, String action, boolean active, int color) {
        boolean hit(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private final List<Btn> navButtons = new ArrayList<>();
    private final List<Btn> actButtons = new ArrayList<>();

    /** 文字区里"点这一行可以选中队伍 / 申请"的热区。 */
    private record TeamHit(int y0, int y1, String team, long applyId) {
    }

    private final List<TeamHit> teamHits = new ArrayList<>();

    public AdminScreen(ChunkMapScreen parent) {
        super(Component.literal("ChunkGovernor OP"));
        this.parent = parent;
    }

    // ---------------------------------------------------------------- 入口 / 聊天捕获

    /** 打开管理界面；没有权限返回 false（调用方负责提示）。 */
    public static boolean open(ChunkMapScreen parent) {
        if (!Op.allowed()) {
            return false;
        }
        Minecraft.getInstance().setScreenAndShow(new AdminScreen(parent));
        // 一进来就取总览：面板上永远先有服务端真实数字
        request(Cg.adminPanel(), false);
        return true;
    }

    /** 让下一次服务端输出落进 LOG（6 秒窗口）。 */
    private static void arm() {
        captureUntil = System.currentTimeMillis() + 6000L;
    }

    private static void request(String command, boolean clear) {
        if (clear) {
            LOG.clear();
        }
        arm();
        Cmd.queue(command);
    }

    /** 由 {@link CgMapClient} 转发所有系统消息（玩家聊天不走这里）。 */
    public static void onGameMessage(Component message) {
        if (System.currentTimeMillis() > captureUntil) {
            return;
        }
        String plain;
        try {
            plain = ChatFormatting.stripFormatting(message.getString());
        } catch (Throwable t) {
            return;
        }
        // stripFormatting 的返回值没有 @Nonnull 保证，先挡住再 split
        if (plain == null) {
            return;
        }
        boolean denial = false;
        for (String raw : plain.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (Op.looksLikeDenial(line)) {
                denial = true;
            }
            // 服务端给聊天栏配的可点击按钮 / "点击坐标 = 移出/加入"说明行：
            // 在管理页里既点不动也看不懂，纯占行数，直接不进日志。
            if (ServerAnswer.isChatChrome(line)) {
                continue;
            }
            LOG.add(line);
            Matcher team = TEAM_LINE.matcher(line);
            if (team.find()) {
                String name = team.group(1).trim();
                if (!name.isEmpty() && !TEAMS.contains(name)) {
                    TEAMS.add(name);
                }
            }
            Matcher apply = APPLY_LINE.matcher(line);
            if (apply.find()) {
                try {
                    long id = Long.parseLong(apply.group(1));
                    if (!APPLY_IDS.contains(id)) {
                        APPLY_IDS.add(id);
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        while (LOG.size() > 400) {
            LOG.remove(0);
        }
        if (denial) {
            // 命令树里有 admin 但服务端仍然拒绝：说明权限判断不在这棵树上（代理/权限插件）
            Op.markDenied();
            try {
                if (Minecraft.getInstance().gui != null
                        && Minecraft.getInstance().screen instanceof AdminScreen admin) {
                    admin.onClose();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** 自测用：切到某个页签并拉一次该页签的数据。 */
    public void debugTab(int t) {
        tab = Math.max(0, Math.min(TAB_NAMES.length - 1, t));
        rebuild();
        switch (tab) {
            case 0 -> request(Cg.adminPanel(), true);
            case 1 -> {
                TEAMS.clear();
                request(Cg.quotaList(), true);
            }
            case 2 -> {
                TEAMS.clear();
                request(Cg.teamList(), true);
            }
            case 3 -> {
                APPLY_IDS.clear();
                request(Cg.applyList(), true);
            }
            case 4 -> request(Cg.topGroups(), true);
            case 8 -> request(Cg.randomTickGlobal(), true);
            case 7 -> {
                logPage = 1;
                sendLogQuery();
            }
            default -> request(Cg.auditLog(), true);
        }
    }

    // ---------------------------------------------------------------- 布局

    private int contentX() {
        return width >= 700 ? 24 : PAD + 4;
    }

    private int contentW() {
        return width - 2 * contentX();
    }

    private int actionsY() {
        int offset = dashboardCards() ? 46 : 0;
        return ((tab == 1 || tab == 6 || tab == 5 || tab == 7 || tab == 4 || tab == 8) ? 86 : 66) + offset;
    }

    private boolean dashboardCards() {
        return height >= 325 && (tab == 0 || tab == 1 || tab == 6);
    }

    private int textY(int rows) {
        return actionsY() + rows * ROW_STEP + 2;
    }

    private void layout() {
        navButtons.clear();
        actButtons.clear();

        int tabStep = (width - 2 * PAD) / MAIN_TABS.length;
        int selected = tab == 6 ? 1 : tab == 5 ? 7 : tab == 8 ? 4 : tab;
        for (int i = 0; i < MAIN_TABS.length; i++) {
            int target = MAIN_TABS[i];
            navButtons.add(new Btn(PAD + tabStep * i, 45, tabStep - 2, 18,
                    TAB_NAMES[target], "tab:" + target, selected == target, C_ACCENT));
        }
        if (selected == 1 || selected == 7 || selected == 4) {
            int other = selected == 1 ? 6 : selected == 7 ? 5 : 8;
            String label = selected == 1 ? "队伍配额" : selected == 7 ? "审计日志" : "成本报告";
            navButtons.add(new Btn(PAD, 65, 90, 17, label, "tab:" + selected, tab == selected, C_ACCENT));
            navButtons.add(new Btn(PAD + 94, 65, 90, 17, TAB_NAMES[other],
                    "tab:" + other, tab == other, C_ACCENT));
        }

        int x = contentX();
        int w = contentW();
        int y = actionsY();
        int bw3 = (w - 2 * GAP) / 3;
        int bw2 = (w - GAP) / 2;

        switch (tab) {
            case 0 -> {
                addRow(x, y, w, "刷新全服概览", "q:admin", "服务器队伍", "q:server", "全服机器组", "q:groups");
                addRow(x, y + ROW_STEP, w, "打开排行与报告", "jump:4", "打开审批中心", "jump:3",
                        "打开配额与限制", "jump:1");
            }
            case 1 -> {
                addRow(x, y, w, "刷新队伍配额", "q:quota", "设定队伍配额", "settings:team",
                        "增减队伍配额", "settings:team-delta");
                addRow(x, y + ROW_STEP, w, "恢复自动额度", "quota:auto", "设定默认额度", "settings:default",
                        "增减默认额度", "settings:default-delta");
            }
            case 2 -> {
                actButtons.add(new Btn(x, y, bw3, BTN_H, "队伍列表", "q:teams", false, C_ACCENT));
                actButtons.add(new Btn(x + bw3 + GAP, y, bw3, BTN_H, "队伍信息", "team:info", false, C_ACCENT));
                actButtons.add(new Btn(x + (bw3 + GAP) * 2, y, bw3, BTN_H, "加人", "team:add", false, C_OK));
                y += ROW_STEP;
                actButtons.add(new Btn(x, y, bw3, BTN_H, "新建(用配额)", "team:create", false, C_OK));
                actButtons.add(new Btn(x + bw3 + GAP, y, bw3, BTN_H, "删除队伍", "team:delete", false, C_DANGER));
                actButtons.add(new Btn(x + (bw3 + GAP) * 2, y, bw3, BTN_H, "踢出", "team:kick", false, C_DANGER));
                y += ROW_STEP;
                actButtons.add(new Btn(x, y, bw3, BTN_H, "改归属(组→队)", "team:own", false, C_ACCENT));
                actButtons.add(new Btn(x + bw3 + GAP, y, bw3, BTN_H, "静默移除", "team:remove", false, C_MUTED));
                actButtons.add(new Btn(x + (bw3 + GAP) * 2, y, bw3, BTN_H, "队伍面板", "q:pteam", false, C_ACCENT));
            }
            case 3 -> {
                actButtons.add(new Btn(x, y, bw2, BTN_H, "待处理申请", "q:apply", false, C_ACCENT));
                actButtons.add(new Btn(x + bw2 + GAP, y, bw2, BTN_H, "处理历史", "q:applyhist", false, C_MUTED));
                y += ROW_STEP;
                addRow(x, y, w, "批准 (编号)", "apply:approve", "驳回 (编号)", "apply:reject",
                        "全部批准", "apply:all");
            }
            case 4 -> {
                addRow(x, y, w, "机器组排行", "q:topg", "队伍排行", "q:topt", "区块排行", "q:topc");
                addRow(x, y + ROW_STEP, w, "高成本排行", "l:top", "刷新成本报告", "l:cost",
                        "开启成本实测设置", "jump:8");
            }
            case 5 -> {
                // 维护页：只放"重载 / 诊断 / 日志工具"，原来 9 行全挤在这，压住了输入框和文本区
                actButtons.add(new Btn(x, y, bw3, BTN_H, "重载配置", "m:reload", false, C_WARN));
                actButtons.add(new Btn(x + bw3 + GAP, y, bw3, BTN_H, "重挂票据", "m:sync", false, C_ACCENT));
                actButtons.add(new Btn(x + (bw3 + GAP) * 2, y, bw3, BTN_H, "诊断", "m:diag", false, C_ACCENT));
                y += ROW_STEP;
                actButtons.add(new Btn(x, y, bw3, BTN_H, "probe 脚下", "m:probe", false, C_ACCENT));
                actButtons.add(new Btn(x + bw3 + GAP, y, bw3, BTN_H, "chunk 状态", "m:chunkdbg", false, C_ACCENT));
                actButtons.add(new Btn(x + (bw3 + GAP) * 2, y, bw3, BTN_H, "内存 heap", "m:mem", false, C_MUTED));
                y += ROW_STEP;
                actButtons.add(new Btn(x, y, bw3, BTN_H, "审计日志", "m:log", false, C_MUTED));
                actButtons.add(new Btn(x + bw3 + GAP, y, bw3, BTN_H, "日志统计", "m:logstat", false, C_MUTED));
                actButtons.add(new Btn(x + (bw3 + GAP) * 2, y, bw3, BTN_H, "导出日志", "m:logexport", false, C_ACCENT));
            }
            case 6 -> {
                actButtons.add(new Btn(x, y, bw2, BTN_H, "全局配额参数", "settings:global", false, C_ACCENT));
                actButtons.add(new Btn(x + bw2 + GAP, y, bw2, BTN_H, "其他限制", "settings:limits", false, C_WARN));
            }
            case 8 -> {
                addRow(x, y, w, "查询全局随机刻", "l:rt", "开启真实计时", "l:realon");
                addRow(x, y + ROW_STEP, w, "随机刻跟随速度", "l:rtfollow", "随机刻原版对齐", "l:rtvanilla",
                        "关闭随机刻", "l:rtoff");
                addRow(x, y + 2 * ROW_STEP, w, "调整随机刻上限", "l:rtmax", "清空成本采样", "l:reset");
            }
            case 7 -> {
                // 日志页：一切查询都是 /cg log q <page> <spec>，分页由服务端做
                int bw4 = (w - 3 * GAP) / 4;
                actButtons.add(new Btn(x, y, bw4, BTN_H, "最新一页", "g:latest", false, C_ACCENT));
                actButtons.add(new Btn(x + bw4 + GAP, y, bw4, BTN_H, "按条件搜", "g:search", false, C_OK));
                actButtons.add(new Btn(x + (bw4 + GAP) * 2, y, bw4, BTN_H, "日志统计", "g:stat", false, C_MUTED));
                actButtons.add(new Btn(x + (bw4 + GAP) * 3, y, bw4, BTN_H, "导出", "g:export", false, C_ACCENT));
                y += ROW_STEP;
                actButtons.add(new Btn(x, y, bw3, BTN_H, "上一页", "g:prev", false, C_MUTED));
                actButtons.add(new Btn(x + bw3 + GAP, y, bw3, BTN_H, "下一页", "g:next", false, C_OK));
                actButtons.add(new Btn(x + (bw3 + GAP) * 2, y, bw3, BTN_H, "清空条件", "g:clear", false, C_MUTED));
            }
            default -> {
            }
        }
    }

    private void addRow(int x, int y, int width, String... pairs) {
        int step = width / (pairs.length / 2);
        for (int i = 0; i < pairs.length; i += 2) {
            actButtons.add(new Btn(x + i / 2 * step, y, step - GAP, BTN_H,
                    pairs[i], pairs[i + 1], false, C_ACCENT));
        }
    }

    // ---------------------------------------------------------------- 控件

    @Override
    protected void init() {
        super.init();
        arm();
        rebuild();
    }

    @Override
    public void tick() {
        super.tick();
        if (builtTab != tab || builtW != width || builtH != height) {
            rebuild();
        }
    }

    private void rebuild() {
        builtTab = tab;
        builtW = width;
        builtH = height;
        layout();
        clearWidgets();
        msBox = null;
        teamBox = null;
        playerBox = null;
        groupBox = null;
        idBox = null;
        limitBox = null;
        logByBox = null;
        logGroupBox = null;
        logChunkBox = null;
        logTextBox = null;

        WorkspaceUi.navigation(this::addRenderableWidget, font, width, WorkspaceUi.Page.OP, parent, this);
        if (!diagnosticOutput()) {
            replyToggle = WorkspaceUi.button(font, width - 98, WorkspaceUi.HEADER + 2, 91, 18,
                    replyToggleLabel(), false, C_OK, () -> {
                        rawReplies = !rawReplies;
                        scroll = 0;
                        replyToggle.setMessage(Component.literal(replyToggleLabel()));
                    });
            addRenderableWidget(replyToggle);
        }
        for (Btn b : navButtons) {
            addRenderableWidget(button(b, () -> {
                int target = Integer.parseInt(b.action().substring(4));
                if (tab != target && Op.allowed()) {
                    scroll = 0;
                    debugTab(target);
                }
            }));
        }
        for (Btn b : actButtons) {
            addRenderableWidget(button(b, () -> doAction(b.action())));
        }
        addInputs();
    }

    private Button button(Btn b, Runnable onClick) {
        Button button = WorkspaceUi.button(font, b.x(), b.y(), b.w(), b.h(), b.label(), b.active(),
                WorkspaceUi.AMBER, onClick);
        if (!b.action().startsWith("tab:")) {
            button.setTooltip(Tooltip.create(Component.literal(tooltipFor(b.action()))));
        }
        return button;
    }

    private void addInputs() {
        int x = contentX();
        int w = contentW();
        // 输入框放在"本页所有按钮行"的下面：维护页有 4 行按钮，不能压在按钮上
        int y = actionsY() + btnRows(tab) * ROW_STEP;
        switch (tab) {
            case 1 -> {
                teamBox = smallBox(x, y, w, "队伍名（可点击下面的结果选择）");
            }
            case 2 -> {
                int g3 = (w - 2 * GAP) / 3;
                groupBox = smallBox(x, y, g3, "组名（改归属用）");
                teamBox = smallBox(x + g3 + GAP, y, g3, "队伍名");
                playerBox = smallBox(x + (g3 + GAP) * 2, y, Math.max(60, w - 2 * (g3 + GAP)), "玩家名");
            }
            case 3 -> idBox = smallBox(x, y, 70, "编号");
            case 8 -> limitBox = smallBox(x, y, 110, "随机刻上限 1-8");
            case 7 -> {
                int g3 = (w - 2 * GAP) / 3;
                logByBox = smallBox(x, y, g3, "操作者（玩家名）");
                logGroupBox = smallBox(x + g3 + GAP, y, g3, "组名");
                logChunkBox = smallBox(x + (g3 + GAP) * 2, y, Math.max(70, w - 2 * (g3 + GAP)),
                        "区块 x,z");
                int y2 = y + ROW_STEP;
                logTextBox = smallBox(x, y2, w, "关键词（组名/玩家/动作/备注里的字）");
            }
            default -> {
            }
        }
    }

    private EditBox smallBox(int x, int y, int w, String hint) {
        EditBox box = new EditBox(font, x, y, w, BTN_H, Component.literal(hint));
        box.setMaxLength(48);
        box.setHint(Component.literal(hint).withStyle(ChatFormatting.DARK_GRAY));
        addRenderableWidget(box);
        return box;
    }

    // ---------------------------------------------------------------- 行为

    private void doAction(String action) {
        if (!Op.allowed()) {
            toast("当前没有 OP 权限");
            return;
        }
        String[] parts = action.split(":", 2);
        String kind = parts[0];
        String arg = parts.length > 1 ? parts[1] : "";
        switch (kind) {
            case "jump" -> {
                debugTab(Integer.parseInt(arg));
                return;
            }
            case "settings" -> openSettings(arg);
            case "q" -> {
                // 维护页上的 quota pool/budget/reserve/mode 也复用 quotaAction
                if (arg.startsWith("pool") || arg.startsWith("budget")
                        || arg.startsWith("reserve") || arg.startsWith("mode")) {
                    quotaAction(arg);
                    break;
                }
                switch (arg) {
                    case "admin" -> request(Cg.adminPanel(), true);
                    case "server" -> request(Cg.panelServer(), true);
                    case "groups" -> request(Cg.adminGroups(), true);
                    case "topg" -> request(Cg.topGroups(), true);
                    case "topc" -> request(Cg.topChunks(), true);
                    case "topt" -> request(Cg.topTeams(), true);
                    case "quota" -> {
                        TEAMS.clear();
                        request(Cg.quotaList(), true);
                    }
                    case "teams" -> {
                        TEAMS.clear();
                        request(Cg.teamList(), true);
                    }
                    case "apply" -> {
                        APPLY_IDS.clear();
                        request(Cg.applyList(), true);
                    }
                    case "applyhist" -> request(Cg.applyHistory(), true);
                    case "pteam" -> {
                        String t = targetTeam();
                        if (needTeam(t)) {
                            request(Cg.panelTeam(t), true);
                        }
                    }
                    case "newgroup" -> request(Cg.adminNewGroup(), true);
                    case "addchunk" -> {
                        String g = chosenGroup();
                        if (g.isEmpty()) {
                            toast("先在队伍页的「组名」框里填一个组");
                            return;
                        }
                        request(Cg.adminAddChunk(g), true);
                    }
                    case "rmchunk" -> {
                        String g = chosenGroup();
                        if (g.isEmpty()) {
                            toast("先在队伍页的「组名」框里填一个组");
                            return;
                        }
                        request(Cg.adminRemoveChunk(g), true);
                    }
                    default -> {
                    }
                }
            }
            case "l" -> loadAction(arg);
            case "quota" -> quotaAction(arg);
            case "team" -> teamAction(arg);
            case "apply" -> applyAction(arg);
            case "m" -> maintenanceAction(arg);
            case "g" -> logAction(arg);
            default -> {
            }
        }
        layout();
    }

    private String targetTeam() {
        String typed = teamBox == null ? "" : teamBox.getValue().trim();
        return typed.isEmpty() ? selectedTeam : typed;
    }

    /** 「组名」框，留空时退回地图里当前选中的组。 */
    private String chosenGroup() {
        String typed = groupBox == null ? "" : groupBox.getValue().trim();
        if (!typed.isEmpty()) {
            return typed;
        }
        String focused = CgMirror.focusedOrFirst();
        return focused == null ? "" : focused;
    }

    /** 负载页：成本计时 / 全局随机刻。 */
    private void loadAction(String arg) {
        switch (arg) {
            case "cost" -> request(Cg.cost(), true);
            case "top" -> request(Cg.costTop(), true);
            case "realon" -> request(Cg.costReal(true), true);
            case "reset" -> confirmAdmin("清空成本采样", "影响全服历史成本统计", Cg.costReset());
            case "rt" -> request(Cg.randomTickGlobal(), true);
            case "rtfollow" -> request(Cg.randomTickMode("FOLLOW_SPEED"), true);
            case "rtvanilla" -> request(Cg.randomTickMode("VANILLA_PARITY"), true);
            case "rtoff" -> request(Cg.randomTickMode("OFF"), true);
            case "rtmax" -> {
                int n = (int) number(limitBox == null ? "" : limitBox.getValue(), -1);
                if (n < 1) {
                    toast("先在输入框里填 1-8 的上限");
                    return;
                }
                request(Cg.randomTickMax(n), true);
            }
            case "rtgroup" -> {
                String g = chosenGroup();
                if (g.isEmpty()) {
                    toast("先在队伍页的「组名」框里填一个组（或在地图上选中一个）");
                    return;
                }
                request(Cg.randomTickOf(g), true);
            }
            case "status" -> {
                String g = chosenGroup();
                if (g.isEmpty()) {
                    toast("先在队伍页的「组名」框里填一个组（或在地图上选中一个）");
                    return;
                }
                request(Cg.statusOf(g), true);
            }
            default -> {
            }
        }
    }

    private void openSettings(String section) {
        if (minecraft == null || !Op.allowed()) {
            return;
        }
        SettingsScreen screen;
        switch (section) {
            case "team" -> {
                String team = targetTeam();
                if (!needTeam(team)) {
                    return;
                }
                var quota = new SettingsScreen.Field("队伍配额（ms/t）", "0–10000",
                        input -> Cg.quotaSet(team, absolute(input, 10000)));
                screen = new SettingsScreen(this, "调整配额 · " + team, "保存队伍配额",
                        List.of(quota), false, command -> request(command, true));
            }
            case "team-delta" -> {
                String team = targetTeam();
                if (!needTeam(team)) {
                    return;
                }
                var delta = new SettingsScreen.Field("队伍配额增量（ms/t）", "带符号小数，如 +1 或 -0.2",
                        input -> Cg.quotaAdd(team, signedDelta(input)));
                screen = new SettingsScreen(this, "增减队伍配额 · " + team, "保存增量",
                        List.of(delta), false, command -> request(command, true));
            }
            case "default", "default-delta" -> {
                boolean relative = "default-delta".equals(section);
                var field = new SettingsScreen.Field(relative ? "默认额度增量" : "默认额度（ms/t）",
                        relative ? "带符号小数，如 +0.2" : "0–1000", input -> {
                            if (relative) {
                                return Cg.quotaDefault(signedDelta(input));
                            }
                            absolute(input, 1000);
                            return Cg.quotaDefault(input);
                        });
                screen = new SettingsScreen(this, relative ? "增减默认额度" : "设定默认额度", "保存",
                        List.of(field), false, command -> request(command, true));
            }
            case "global" -> screen = new SettingsScreen(this, "全局配额参数", "保存全局设置",
                    List.of(SettingsScreen.Field.integer("配额池（ms/t）", 0, 500, Cg::quotaPool),
                            SettingsScreen.Field.integer("服务器预算（ms/t）", 0, 500, Cg::quotaBudget),
                            SettingsScreen.Field.integer("服务器预留（ms/t）", 0, 50, Cg::quotaReserve)),
                    true, command -> request(command, false));
            case "limits" -> screen = new SettingsScreen(this, "其他限制 · 影响全服", "应用服务器限制",
                    List.of(SettingsScreen.Field.integer("单组区块上限（0 = 不限）", 0, 100000, Cg::limitChunks),
                            SettingsScreen.Field.integer("单队区块上限（0 = 不限）", 0, 100000, Cg::limitTeam),
                            SettingsScreen.Field.integer("批量降低超限组速度（%）", 0, 500, Cg::limitSpeedCap),
                            SettingsScreen.Field.integer("批量设定所有组随机刻", 0, 5, Cg::limitRandForce)),
                    false, command -> request(command, false));
            default -> {
                return;
            }
        }
        minecraft.setScreenAndShow(screen);
    }

    private static double absolute(String input, double max) {
        if (!input.matches("[0-9]+(?:\\.[0-9]+)?")) {
            throw new IllegalArgumentException();
        }
        double value = Double.parseDouble(input);
        if (!Double.isFinite(value) || value > max) {
            throw new IllegalArgumentException();
        }
        return value;
    }

    private static String signedDelta(String input) {
        if (!input.matches("[+-][0-9]+(?:\\.[0-9]+)?") || !Double.isFinite(Double.parseDouble(input))) {
            throw new IllegalArgumentException();
        }
        return input;
    }

    private void quotaAction(String arg) {
        String team = targetTeam();
        switch (arg) {
            case "add-1", "add+1" -> {
                if (needTeam(team)) {
                    request(Cg.quotaAdd(team, arg.substring(3)), false);
                }
            }
            case "set" -> {
                double ms = number(msBox == null ? "" : msBox.getValue(), -1);
                if (!needTeam(team)) {
                    return;
                }
                if (ms < 0) {
                    toast("先在 ms 框里填一个数（如 10）");
                    return;
                }
                request(Cg.quotaSet(team, ms), false);
            }
            case "auto" -> {
                if (needTeam(team)) {
                    request(Cg.quotaAuto(team), false);
                }
            }
            case "def+0.2" -> request(Cg.quotaDefault("+0.2"), true);
            case "def-0.2" -> request(Cg.quotaDefault("-0.2"), true);
            case "pool", "budget", "reserve" -> {
                int n = (int) number(limitBox == null ? "" : limitBox.getValue(), -1);
                if (n < 0) {
                    toast("先在输入框里填一个整数（ms）");
                    return;
                }
                request(switch (arg) {
                    case "pool" -> Cg.quotaPool(n);
                    case "budget" -> Cg.quotaBudget(n);
                    default -> Cg.quotaReserve(n);
                }, true);
            }
            default -> {
                if (arg.startsWith("mode")) {
                    request(Cg.quotaMode(arg.substring(4)), true);
                }
            }
        }
    }

    private void teamAction(String arg) {
        String team = targetTeam();
        String player = playerBox == null ? "" : playerBox.getValue().trim();
        switch (arg) {
            case "info" -> {
                if (needTeam(team)) {
                    request(Cg.teamInfo(team), true);
                }
            }
            case "create" -> {
                double ms = number(msBox == null ? "" : msBox.getValue(), -1);
                if (!needTeam(team)) {
                    return;
                }
                request(Cg.teamCreate(team, ms < 0 ? 5 : ms), true);
            }
            case "delete" -> {
                if (needTeam(team)) {
                    confirmAdmin("删除队伍 · " + team, "解散队伍并影响其成员和组归属", Cg.teamDelete(team));
                }
            }
            case "add", "kick", "remove" -> {
                if (!needTeam(team)) {
                    return;
                }
                if (player.isEmpty()) {
                    toast("先填玩家名");
                    return;
                }
                request(switch (arg) {
                    case "add" -> Cg.teamAdd(team, player);
                    case "kick" -> Cg.teamKick(team, player);
                    default -> Cg.teamRemove(team, player);
                }, true);
            }
            case "own" -> {
                if (!needTeam(team)) {
                    return;
                }
                String g = chosenGroup();
                if (g.isEmpty()) {
                    toast("先在「组名」框里填一个组（或在地图上选中一个）");
                    return;
                }
                request(Cg.teamOwn(g, team), true);
            }
            default -> {
            }
        }
    }

    private void applyAction(String arg) {
        if ("all".equals(arg)) {
            confirmAdmin("全部批准申请", "批准服务端当前全部待处理申请", Cg.applyApproveAll());
            return;
        }
        String typed = idBox == null ? "" : idBox.getValue().strip();
        long id;
        try {
            id = typed.isEmpty() ? selectedApply : Long.parseLong(typed);
        } catch (NumberFormatException invalid) {
            toast("申请编号必须是整数");
            return;
        }
        if (id <= 0) {
            toast("先填申请编号（或点上面 #编号 那行）");
            return;
        }
        boolean approve = "approve".equals(arg);
        String command = approve ? Cg.applyApprove(id) : Cg.applyReject(id);
        var connection = minecraft.getConnection();
        minecraft.setScreenAndShow(new net.minecraft.client.gui.screens.ConfirmScreen(confirmed -> {
            minecraft.setScreenAndShow(this);
            if (confirmed && minecraft.getConnection() == connection && Op.allowed()) {
                request(command, true);
            }
        }, Component.literal((approve ? "批准" : "驳回") + "申请 #" + id), Component.literal("/" + command)));
    }

    private void maintenanceAction(String arg) {
        int n = (int) number(limitBox == null ? "" : limitBox.getValue(), -1);
        switch (arg) {
            case "reload" -> confirmAdmin("重载服务端配置", "影响整个 ChunkGovernor 服务端", Cg.reload());
            case "sync" -> request(Cg.sync(), true);
            case "diag" -> request(Cg.diag(), true);
            case "probe" -> {
                int[] pos = ownChunk();
                request(Cg.probe(pos[0], pos[1]), true);
            }
            case "chunkdbg" -> {
                int[] pos = ownChunk();
                request(Cg.chunkDebug(pos[0], pos[1]), true);
            }
            case "mem" -> request(Cg.mem(), true);
            case "log" -> request(Cg.auditLog(), true);
            case "logstat" -> request(Cg.logStat(), true);
            case "logexport" -> request(Cg.logExport(), true);
            case "capspeed" -> request(Cg.limitSpeedCap(100), true);
            case "randone" -> request(Cg.limitRandForce(1), true);
            case "limitg" -> {
                if (n < 0) {
                    toast("先在输入框里填上限（0 = 不限）");
                    return;
                }
                request(Cg.limitChunks(n), true);
            }
            case "limitt" -> {
                if (n < 0) {
                    toast("先在输入框里填上限（0 = 不限）");
                    return;
                }
                request(Cg.limitTeam(n), true);
            }
            default -> {
            }
        }
    }

    // ---------------------------------------------------------------- 日志页

    /**
     * 日志页的所有按钮最终都归到一条命令：{@code /cg log q <page> <spec>}。
     *
     * <p>为什么不给每个过滤条件单开一条命令：服务端要按页从磁盘尾部倒着读，过滤与分页必须
     * <b>同时</b>交给服务端做；拼成一个 spec 之后，"某人 + 某组 + 第二页"这种组合才成立。
     */
    private void logAction(String arg) {
        switch (arg) {
            case "latest", "search" -> {
                logPage = 1;
                sendLogQuery();
            }
            case "prev" -> {
                logPage = Math.max(1, logPage - 1);
                sendLogQuery();
            }
            case "next" -> {
                logPage++;
                sendLogQuery();
            }
            case "stat" -> request(Cg.logStat(), true);
            case "export" -> request(Cg.logExport(), true);
            case "clear" -> {
                for (EditBox box : new EditBox[]{logByBox, logGroupBox, logChunkBox, logTextBox}) {
                    if (box != null) {
                        box.setValue("");
                    }
                }
                logPage = 1;
                toast("过滤条件已清空");
            }
            default -> {
            }
        }
    }

    private void sendLogQuery() {
        request(Cg.logQuery(logPage, logSpec()), true);
    }

    /** 把四个输入框拼成 spec：{@code by= / group= / chunk=x,z} + 末尾裸文字。 */
    private String logSpec() {
        StringBuilder sb = new StringBuilder();
        String by = logByBox == null ? "" : logByBox.getValue().trim();
        if (!by.isEmpty()) {
            sb.append(" by=").append(by.replace(' ', '_'));
        }
        String group = logGroupBox == null ? "" : logGroupBox.getValue().trim();
        if (!group.isEmpty()) {
            sb.append(" group=").append(group.replace(' ', '_'));
        }
        String chunk = logChunkBox == null ? "" : logChunkBox.getValue().trim();
        if (!chunk.isEmpty()) {
            String normalized = chunk.replace(' ', ',');
            if (!normalized.contains(",")) {
                toast("区块框要写 x,z（例如 12,-34），已忽略这一项");
            } else {
                sb.append(" chunk=").append(normalized);
            }
        }
        String text = logTextBox == null ? "" : logTextBox.getValue().trim();
        if (!text.isEmpty()) {
            sb.append(' ').append(text);
        }
        return sb.toString().trim();
    }

    private void confirmAdmin(String title, String impact, String command) {
        var connection = minecraft.getConnection();
        minecraft.setScreenAndShow(new CommandConfirmScreen(this, title, impact, List.of(command), () -> {
            if (minecraft.getConnection() == connection && Op.allowed()) {
                request(command, true);
            }
        }));
    }

    private boolean needTeam(String team) {
        if (team == null || team.isEmpty()) {
            toast("先选一个队伍：点下面的队伍行，或在输入框里填名字");
            return false;
        }
        if (team.indexOf('"') >= 0 || team.indexOf('\\') >= 0 || team.codePoints().anyMatch(Character::isISOControl)) {
            toast("队伍名不能包含引号、反斜杠或控制字符");
            return false;
        }
        return true;
    }

    /** 玩家脚下的区块坐标（probe / debug 都按区块坐标，不是方块坐标）。 */
    private static int[] ownChunk() {
        try {
            var player = Minecraft.getInstance().player;
            if (player != null) {
                var pos = player.chunkPosition();
                return new int[]{pos.x, pos.z};
            }
        } catch (Throwable ignored) {
        }
        return new int[]{0, 0};
    }

    private static double number(String raw, double fallback) {
        try {
            return Double.parseDouble(raw.trim());
        } catch (Throwable t) {
            return fallback;
        }
    }

    private void toast(String text) {
        toast = text;
        toastUntil = System.currentTimeMillis() + 3000L;
    }

    // ---------------------------------------------------------------- 绘制

    @Override
    public void render(GuiGraphics gg, int mouseX, int mouseY, float partialTick) {
        gg.fill(0, 0, width, height, WorkspaceUi.BACKGROUND);
        WorkspaceUi.header(gg, font, width);
        WorkspaceUi.title(gg, font, width, "OP 控制台", "全服视角 · " + TAB_NAMES[tab]);

        if (dashboardCards()) {
            int y = actionsY() - 42;
            if (tab == 0) {
                WorkspaceUi.metrics(gg, font, contentX(), y, contentW(),
                        "服务端 MSPT", metric(CostData.mapMspt()), "服务器预算", metric(CostData.mapBudget()),
                        "已知机器组", Integer.toString(CgMirror.groups().size()), "待发送命令", Integer.toString(Cmd.pending()));
            } else {
                WorkspaceUi.metrics(gg, font, contentX(), y, contentW(), "服务器预算", metric(CostData.mapBudget()),
                        "配额编辑目标", targetTeam().isEmpty() ? "未选择" : targetTeam());
            }
        }
        drawText(gg);
        drawToast(gg);
        super.render(gg, mouseX, mouseY, partialTick);
    }

    private static String metric(double amount) {
        return amount < 0 ? "待同步" : CostData.msText(amount);
    }

    private void drawText(GuiGraphics gg) {
        // 热区每帧重建：它跟着滚动/换行走，留着旧的就是"点空白也选中"
        teamHits.clear();
        int x = contentX();
        int w = contentW();
        // 文字区起点 = 按钮行 + 输入行（总览页没有输入框；日志页有两行输入框）
        int y0 = actionsY() + btnRows(tab) * ROW_STEP
                + inputRows(tab) * ROW_STEP + 2;
        int y1 = height - 14 - (tab == 7 ? 0 : 12);

        if (y1 <= y0) {
            return;
        }
        if (!rawReplies && !diagnosticOutput()) {
            if (tab == 3 && LOG.stream().anyMatch(line -> line.contains("=== 申请单"))) {
                drawApprovals(gg, x, y0, w, y1 - y0);
            } else {
                drawReplyTable(gg, x, y0, w, y1 - y0);
            }
            drawSelectedTeam(gg, x, w);
            return;
        }
        gg.fill(x - 4, y0 - 3, x + w + 2, y1, WorkspaceUi.PANEL);
        gg.drawString(font, diagnosticOutput() ? "日志与诊断" : "命令行回执", x, y0 + 2, C_TEXT);
        y0 += 17;
        if (y1 <= y0) {
            return;
        }
        gg.enableScissor(x - 4, y0, x + w + 2, y1);
        if (LOG.isEmpty()) {
            gg.drawString(font, "尚无输出：点上面的按钮查询一次。", x, y0, C_DIM);
            gg.drawString(font, "（这里显示的是服务端原话，不是本地推测）", x, y0 + LINE + 2, C_DIM);
        } else {
            int lineH = LINE;
            int perLine = Math.max(1, (y1 - y0) / lineH);
            int maxScroll = Math.max(0, LOG.size() - perLine);
            if (scroll > maxScroll) {
                scroll = maxScroll;
            }
            int from = Math.max(0, LOG.size() - perLine - scroll);
            int drawY = y0;
            for (int i = from; i < LOG.size() && drawY + lineH <= y1; i++) {
                String line = LOG.get(i);
                boolean selected = !selectedTeam.isEmpty() && line.contains(selectedTeam);
                // 含自己名字的行一般是"自己提的申请"或"自己当审批人"的记录：标琥珀色，
                // 提醒 OP——这条要用 apply approve 走一遍，才会留下 by <你> 的审计
                int color = selected ? C_OK : (ownLine(line) ? C_WARN : colorOf(line));
                if ((i & 1) == 0 || selected) {
                    gg.fill(x - 2, drawY - 1, x + w, drawY + lineH - 1, selected ? 0xFF22382F : 0xFF19242B);
                }
                Matcher m = TEAM_LINE.matcher(line);
                boolean teamRow = m.find();
                gg.drawString(font, fit(line, w), x, drawY, color);
                if (teamRow) {
                    teamHits.add(new TeamHit(drawY - 1, drawY + lineH - 1, m.group(1).trim(), -1));
                }
                Matcher a = APPLY_LINE.matcher(line);
                if (a.find()) {
                    try {
                        long id = Long.parseLong(a.group(1));
                        teamHits.add(new TeamHit(drawY - 1, drawY + lineH - 1, null, id));
                    } catch (NumberFormatException ignored) {
                    }
                }
                drawY += lineH;
            }
            if (maxScroll > 0) {
                String hint = "↑↓ 滚轮 " + (scroll > 0 ? "+" + scroll : "");
                gg.drawString(font, hint, x + w - font.width(hint), y1 - LINE, C_DIM);
            }
        }
        gg.disableScissor();

        if (tab == 7) {
            // 日志页底部被"下一页 / 已到最后一页"的提示占着，不再画目标队伍那一行，免得叠在一起
            return;
        }
        // 当前目标队伍：一眼看到"我接下来会改谁"
        drawSelectedTeam(gg, x, w);
    }

    private String replyToggleLabel() {
        return rawReplies ? "标准化结果" : "命令行回执";
    }

    private boolean diagnosticOutput() {
        return tab == 7;
    }

    private void drawSelectedTeam(GuiGraphics gg, int x, int w) {
        String team = targetTeam();
        String target = "目标队伍：" + (team.isEmpty() ? "（未选）" : team);
        gg.drawString(font, fit(target, w), x, height - 12, team.isEmpty() ? C_WARN : C_OK);
    }

    private void drawReplyTable(GuiGraphics gg, int x, int y, int width, int height) {
        List<List<String>> rows = new ArrayList<>();
        List<String> teams = new ArrayList<>();
        if (tab == 1 || tab == 2) {
            for (String line : LOG) {
                Matcher match = TEAM_LINE.matcher(line);
                if (match.find()) {
                    String team = match.group(1).trim();
                    teams.add(team);
                    rows.add(List.of(team, match.group(2) + " ms/t", match.group(3) + " ms/t"));
                }
            }
        }
        boolean teamTable = !rows.isEmpty();
        if (!teamTable) {
            rows = ReplyFields.read(LOG);
        }
        scroll = Math.clamp(scroll, 0, WorkspaceTable.maxOffset(rows.size(), height));
        List<String> columns = teamTable ? List.of("队伍", "当前成本", "当前配额") : List.of("字段", "结果");
        WorkspaceTable.render(gg, font, x, y, width, height, columns, rows, scroll, ReplyFields.emptyText(LOG));
        int top = y + 19;
        for (int i = scroll; i < teams.size() && top + 19 <= y + height; i++, top += 19) {
            teamHits.add(new TeamHit(top, top + 18, teams.get(i), -1));
        }
    }

    private void drawApprovals(GuiGraphics gg, int x, int y, int width, int height) {
        List<List<String>> rows = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (String line : LOG) {
            var row = APPROVAL_ROW.matcher(line);
            if (row.matches()) {
                try {
                    ids.add(Long.parseLong(row.group(1)));
                    rows.add(List.of("#" + row.group(1), row.group(2), row.group(3), "待审批"));
                } catch (NumberFormatException ignored) {
                    // A malformed reply must not become an actionable request.
                }
            }
        }
        scroll = Math.clamp(scroll, 0, WorkspaceTable.maxOffset(rows.size(), height));
        int offset = scroll;
        WorkspaceTable.render(gg, font, x, y, width, height, List.of("编号", "申请人", "申请内容", "状态"),
                rows, offset, "暂无待审批申请");
        int top = y + 19;
        for (int i = offset; i < ids.size() && top + 19 <= y + height; i++, top += 19) {
            teamHits.add(new TeamHit(top, top + 18, null, ids.get(i)));
        }
    }

    /** 这一行里有没有当前玩家的名字（按空白切词比对，避免子串误判）。 */
    private static boolean ownLine(String line) {
        try {
            var player = Minecraft.getInstance().player;
            if (player == null || line == null) {
                return false;
            }
            String me = player.getName().getString();
            for (String token : line.split("\\s+")) {
                if (token.equals(me)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private int colorOf(String line) {
        if (line.startsWith("✖") || line.contains("失败") || line.contains("超分") || line.contains("没有")) {
            return C_DANGER;
        }
        if (line.startsWith("✔") || line.contains("已") || line.contains("→")) {
            return C_OK;
        }
        if (line.startsWith("===") || line.startsWith("…")) {
            return C_WARN;
        }
        return C_MUTED;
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

    private void drawToast(GuiGraphics gg) {
        if (toast == null || System.currentTimeMillis() > toastUntil) {
            return;
        }
        String text = fit(toast, width - 40);
        int w = font.width(text) + 14;
        int x = (width - w) / 2;
        int y = height - 30;
        gg.fill(x, y, x + w, y + 14, 0xE61B2430);
        gg.fill(x, y, x + w, y + 1, C_ACCENT);
        gg.drawString(font, text, x + 7, y + 3, C_TEXT);
    }

    private String tooltipFor(String action) {
        return switch (action) {
            case "q:admin" -> "/cg admin —— 服务器总览（占用/MSPT/预留/池）";
            case "q:server" -> "/cg panel server —— server 队面板";
            case "q:groups" -> "/cg admin groups —— 所有组";
            case "q:topg" -> "/cg top groups —— 最贵的组";
            case "q:topc" -> "/cg top chunks —— 最贵的区块";
            case "q:topt" -> "/cg top teams —— 各队占用";
            case "q:quota" -> "/cg quota list —— 各队 已用/配额";
            case "q:teams" -> "/cg team list —— 队伍、组数、成员数";
            case "q:apply" -> "/cg apply list —— 全部待处理申请（含自己提的；批准会记 by <批准人>）";
            case "q:applyhist" -> "/cg apply history —— 最近处理过的申请";
            case "q:pteam" -> "/cg panel team \"队\" —— 单个队伍面板";
            case "q:newgroup" -> "/cg admin newgroup —— 在脚下建一个 server 队的组（srv_x_z）";
            case "q:addchunk" -> "/cg admin addchunk <组> —— 把脚下区块加进该组";
            case "q:rmchunk" -> "/cg admin removechunk <组> —— 把脚下区块移出该组";
            case "l:cost" -> "/cg cost —— 成本表（组/模式/速度/估算/峰值）";
            case "l:top" -> "/cg cost top —— 最贵的组";
            case "l:realon" -> "/cg cost real on —— 逐组精确计时（会略增开销）";
            case "l:reset" -> "/cg cost reset —— 清空成本采样";
            case "l:rt" -> "/cg randomtick mode —— 全局随机刻模式 + 上限";
            case "l:rtfollow" -> "/cg randomtick mode FOLLOW_SPEED —— 随机刻跟随组速度百分比";
            case "l:rtvanilla" -> "/cg randomtick mode VANILLA_PARITY —— 原版速率，不受组速度影响";
            case "l:rtoff" -> "/cg randomtick mode OFF —— 完全不控制随机刻";
            case "l:rtmax" -> "/cg randomtick max <1-8> —— 组内随机刻档位上限";
            case "l:rtgroup" -> "/cg randomtick <组> —— 该组当前档位（含 auto→速度 换算）";
            case "l:status" -> "/cg status <组> —— 服务端视角的组状态";
            case "quota:add-1" -> "/cg quota add \"队\" -1 —— 配额 −1ms";
            case "quota:add+1" -> "/cg quota add \"队\" +1 —— 配额 +1ms";
            case "quota:set" -> "/cg quota set \"队\" <ms> —— 直接设额度";
            case "quota:auto" -> "/cg quota auto \"队\" —— 改回默认×人数";
            case "quota:def+0.2" -> "/cg quota default +0.2 —— 每人的默认额度 +0.2ms";
            case "team:info" -> "/cg team info \"队\"";
            case "team:create" -> "/cg team create \"队\" <ms>";
            case "team:delete" -> "/cg team delete \"队\"（组会被释放）";
            case "team:add" -> "/cg team add \"队\" <玩家>";
            case "team:kick" -> "/cg team kick \"队\" <玩家>";
            case "team:remove" -> "/cg team remove \"队\" <玩家> —— 静默移除（不通知）";
            case "team:own" -> "/cg team own <组> \"队\" —— 把组改挂到这个队";
            case "apply:approve" -> "/cg apply approve <编号>";
            case "apply:reject" -> "/cg apply reject <编号>";
            case "m:reload" -> "/cg reload —— 重读 chunkgroups.json";
            case "m:sync" -> "/cg sync —— 按状态重挂票据";
            case "m:diag" -> "/cg diag —— 计数器";
            case "m:log" -> "/cg log —— 审计日志";
            case "m:capspeed" -> "/cg limit speed 100 —— 把所有 speed>100% 的组拉回 100%（只降不升）";
            case "m:randone" -> "/cg limit rand 1 —— 把所有随机刻≠1 的组改成 1×（auto/0/2/4/5 都会被改）";
            case "m:limitg" -> "/cg limit chunks <n> —— 单组区块上限（0=不限）";
            case "m:limitt" -> "/cg limit team <n> —— 单队区块上限（0=不限）";
            case "m:probe" -> "/cg probe <x> <z> —— 排查脚下区块的 holder/票据/等级";
            case "m:chunkdbg" -> "/cg debug <x> <z> —— 区块完整状态（UNLOADED / FULL…）";
            case "m:mem" -> "/cg mem —— 堆内存快照（会触发一次 GC）";
            case "m:logstat" -> "/cg log stat —— 总条数、内存缓存、分类计数";
            case "m:logexport" -> "/cg log export —— 把全部日志导出成 jsonl 文件";
            case "g:latest" -> "/cg log q 1 —— 最新一页（每页 20 条）";
            case "g:search" -> "/cg log q <页> by=人 group=组 chunk=x,z 关键词 —— 组合过滤";
            case "g:prev" -> "/cg log q <上一页> —— 往回翻";
            case "g:next" -> "/cg log q <下一页> —— 往后翻";
            case "g:stat" -> "/cg log stat —— 日志库概况";
            case "g:export" -> "/cg log export —— 导出全库，方便离线 grep";
            case "g:clear" -> "清空四个过滤框（不发命令）";
            case "q:modeSOFT" -> "/cg quota mode SOFT —— 超配额只告警 + 降速，不停机";
            case "q:modeENFORCE" -> "/cg quota mode ENFORCE —— 超配额拒绝加入并停机";
            case "q:modeOFF" -> "/cg quota mode OFF —— 只统计，不干预";
            case "q:pool" -> "/cg quota pool <ms> —— 可分配池（总预算 = 池 + 预留）";
            case "q:budget" -> "/cg quota budget <ms> —— 服务器总预算（默认 50ms）";
            case "q:reserve" -> "/cg quota reserve <ms> —— 给非组内容预留（默认 20ms）";
            default -> action;
        };
    }

    // ---------------------------------------------------------------- 输入

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        if (super.mouseClicked(event, doubled)) {
            return true;
        }
        double mx = event.x();
        double my = event.y();
        for (TeamHit hit : teamHits) {
            if (mx >= contentX() - 4 && my >= hit.y0() && my <= hit.y1()) {
                if (hit.team() != null) {
                    selectedTeam = hit.team();
                    if (teamBox != null) {
                        teamBox.setValue(selectedTeam);
                    }
                    if (tab == 1 && contentW() >= 500 && mx >= contentX() + contentW() * 82 / 100
                            && mx <= contentX() + contentW()) {
                        openSettings("team");
                    } else {
                        toast("目标队伍 → " + selectedTeam);
                    }
                } else if (hit.applyId() > 0) {
                    selectedApply = hit.applyId();
                    if (idBox != null) {
                        idBox.setValue(String.valueOf(selectedApply));
                    }
                    toast("申请 #" + selectedApply);
                }
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (vertical == 0) {
            return false;
        }
        scroll = Math.max(0, scroll + (int) Math.signum(rawReplies || diagnosticOutput() ? vertical : -vertical));
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == Keys.ESC) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        LOG.clear();
        teamHits.clear();
        if (parent != null) {
            minecraft.setScreenAndShow(parent);
        } else {
            super.onClose();
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
