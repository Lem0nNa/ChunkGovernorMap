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

/**
 * 普通玩家（无 OP）的「我的」界面：队伍 + 申请。
 *
 * <p>为什么单独做一屏而不是塞进 {@link AdminScreen}：
 * OP 界面是"能改服务端状态"的东西，非 OP 不该看到；但玩家仍然需要
 * <b>看自己的配额</b> 和 <b>向管理员提申请</b>——这两件事服务端都给了普通玩家可用的命令：
 * <ul>
 *   <li>{@code /cg my}、{@code /cg status}、{@code /cg team list}</li>
 *   <li>{@code /cg apply quota <ms>}、{@code apply chunks <n>}、{@code apply group <组>}</li>
 *   <li>{@code /cg apply list}、{@code apply history}</li>
 *   <li>{@code /cg team accept|deny|leave|invite}</li>
 * </ul>
 *
 * <p>规则和地图界面一致：只发包，文字区显示服务端原话（剥颜色码）。
 */
public final class TeamScreen extends Screen {

    private static final int PAD = 6;
    private static final int BTN_H = 22;
    private static final int GAP = 3;
    private static final int ROW_STEP = 24;
    private static final int LINE = 10;
    private static final int TABS_Y = 49;
    private static final int ACTIONS_Y = 73;
    private static final String[] PERSONAL = {"个人概览", "我的机器组", "我的成本排行", "邀请与通知", "我的申请"};
    private static final String[] TEAM = {"队伍概览", "成员", "队伍机器组", "队伍申请", "队伍设置"};
    private static final String MY_TEAM_HEADER = "=== 我的队伍 ";
    private static final java.util.regex.Pattern APPLICANT = java.util.regex.Pattern.compile("^#\\d+\\s+(\\S+)");
    private static final java.util.regex.Pattern HISTORY_OWNER =
            java.util.regex.Pattern.compile("^#\\d+\\s+\\S+\\s+(\\S+)\\s+[-0-9.]+\\s+→\\s+.*");
    private static final java.util.regex.Pattern GROUP_ROW =
            java.util.regex.Pattern.compile("^(?:\\d+\\. )?(\\S+)\\s+(\\d+)区块\\s+(\\d+)%\\s+([\\d.]+)ms.*");
    private static final java.util.regex.Pattern APPLICATION_ROW =
            java.util.regex.Pattern.compile("^#(\\d+)\\s+(\\S+)\\s+(.*?)\\s*(?:\\[批准].*)?$");
    private static final java.util.regex.Pattern HISTORY_ROW =
            java.util.regex.Pattern.compile("^#(\\d+)\\s+(\\S+)\\s+\\S+\\s+[-0-9.]+\\s+→\\s+(\\S+) by (\\S+)$");
    private static String currentTeam;
    private static String latestInvite;
    private static Object connection;

    private static final int C_BG = 0xF0080B10;
    private static final int C_PANEL = 0xF0131922;
    private static final int C_BORDER = 0xFF28323E;
    private static final int C_TEXT = 0xFFE6EDF3;
    private static final int C_MUTED = 0xFF8B98A5;
    private static final int C_DIM = 0xFF5A6674;
    private static final int C_ACCENT = 0xFF4C8DFF;
    private static final int C_OK = 0xFF3DDC97;
    private static final int C_WARN = 0xFFF5C044;
    private static final int C_DANGER = 0xFFFF6B6B;

    /** 服务端原话（剥颜色码）。 */
    private static final List<String> LOG = new ArrayList<>();
    private static long captureUntil;

    private final ChunkMapScreen parent;
    private final WorkspaceUi.Page page;
    private int tab;
    private String lastAction = "";
    private String teamName = "";
    private String invitePlayer = "";

    private int scroll;
    private boolean rawReplies;
    private String toast;
    private long toastUntil;

    private EditBox teamBox;
    private EditBox playerBox;

    private record Btn(int x, int y, int w, int h, String label, String action, int color) {
        boolean hit(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private final List<Btn> buttons = new ArrayList<>();

    private TeamScreen(ChunkMapScreen parent, WorkspaceUi.Page page) {
        super(Component.literal(page.label));
        this.parent = parent;
        this.page = page;
    }

    public static boolean open(ChunkMapScreen parent) {
        return open(parent, WorkspaceUi.Page.MY);
    }

    static boolean open(ChunkMapScreen parent, WorkspaceUi.Page page) {
        Minecraft client = Minecraft.getInstance();
        checkConnection(client);
        TeamScreen screen = new TeamScreen(parent, page);
        client.setScreenAndShow(screen);
        screen.refresh();
        return true;
    }

    private static void checkConnection(Minecraft client) {
        if (connection != client.getConnection()) {
            connection = client.getConnection();
            currentTeam = null;
            latestInvite = null;
            captureUntil = 0;
            LOG.clear();
        }
    }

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

    /** 由 {@link CgMapClient} 转发所有系统消息。 */
    public static void onGameMessage(Component message) {
        Minecraft client = Minecraft.getInstance();
        checkConnection(client);
        boolean shown = client.screen instanceof TeamScreen;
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
        for (String raw : plain.split("\n")) {
            String line = raw.trim();
            if (line.startsWith(MY_TEAM_HEADER) && line.endsWith(" ===")) {
                currentTeam = line.substring(MY_TEAM_HEADER.length(), line.length() - 4).strip();
            }
            if (line.startsWith("队伍 ") && line.contains("邀请你加入：")) {
                latestInvite = line;
            }
            if (shown && System.currentTimeMillis() <= captureUntil && !line.isEmpty()
                    && client.screen instanceof TeamScreen screen && screen.matchesScope(line, client)) {
                LOG.add(line);
            }
        }
        while (LOG.size() > 400) {
            LOG.remove(0);
        }
    }

    // ---------------------------------------------------------------- 布局

    private int contentX() {
        return width >= 700 ? 24 : PAD;
    }

    private int contentW() {
        return width - 2 * contentX();
    }

    private boolean matchesScope(String line, Minecraft client) {
        if ("applyhist".equals(lastAction)) {
            var history = HISTORY_OWNER.matcher(line);
            return history.matches() && client.player != null
                    && history.group(1).equals(client.player.getGameProfile().name());
        }
        if (!"applylist".equals(lastAction)) {
            return true;
        }
        var applicant = APPLICANT.matcher(line);
        if (applicant.find()) {
            return client.player != null && applicant.group(1).equals(client.player.getGameProfile().name());
        }
        return line.startsWith("（没有") || Op.looksLikeDenial(line);
    }

    private int inputY() {
        return actionY() + ROW_STEP;
    }

    private int actionY() {
        return ACTIONS_Y + (showOverviewCards() ? 45 : 0);
    }

    private boolean showOverviewCards() {
        return tab == 0 && height >= 290;
    }

    private boolean personal() {
        return page == WorkspaceUi.Page.MY;
    }

    private boolean hasFields() {
        return !personal() && (tab == 4 || (tab == 2 && Op.allowed()));
    }

    private void layout() {
        buttons.clear();
        if (personal()) {
            switch (tab) {
                case 0 -> addActions("刷新个人概览", "my", "查看脚下状态", "status");
                case 1 -> addActions("刷新我的机器组", "mygroups");
                case 2 -> addActions("刷新我的成本排行", "mytop");
                case 3 -> addActions("接受最近邀请", "accept", "拒绝最近邀请", "deny");
                case 4 -> addActions("待处理申请", "applylist", "申请配额", "form:quota",
                        "申请区块", "form:chunks", "申请建组", "form:group", "申请历史", "applyhist");
                default -> { }
            }
        } else {
            switch (tab) {
                case 0 -> addActions("刷新当前队伍", "my", "队伍列表", "teamlist");
                case 1 -> addActions("刷新队伍信息", "my");
                case 2 -> addActions("刷新队伍机器组", "teamgroups");
                case 3 -> addActions("我的待处理申请", "applylist", "申请队伍配额", "form:quota", "申请队伍区块", "form:chunks");
                case 4 -> addActions("查找队伍", "teamlist", "加入队伍", "join", "邀请玩家", "invite", "离开当前队伍", "leave");
                default -> { }
            }
        }
    }

    private void addActions(String... pairs) {
        int step = contentW() / (pairs.length / 2);
        for (int i = 0; i < pairs.length; i += 2) {
            buttons.add(new Btn(contentX() + step * (i / 2), actionY(), step - GAP, BTN_H,
                    pairs[i], pairs[i + 1], C_OK));
        }
    }

    private void refresh() {
        scroll = 0;
        LOG.clear();
        captureUntil = 0;
        if (!Op.hasCgCommands()) {
            return;
        }
        if (personal()) {
            switch (tab) {
                case 0 -> doAction("my");
                case 1 -> doAction("mygroups");
                case 2 -> doAction("mytop");
                case 4 -> doAction("applylist");
                default -> { }
            }
        } else {
            switch (tab) {
                case 0, 1 -> doAction("my");
                case 2 -> doAction("teamgroups");
                case 3 -> doAction("applylist");
                case 4 -> doAction("teamlist");
                default -> { }
            }
        }
    }

    @Override
    protected void init() {
        super.init();
        layout();
        clearWidgets();
        WorkspaceUi.navigation(this::addRenderableWidget, font, width, page, parent, this);
        addRenderableWidget(WorkspaceUi.playerSection(font, width, false, parent));
        addRenderableWidget(WorkspaceUi.button(font, width - 193, WorkspaceUi.HEADER + 2, 91, 18,
                rawReplies ? "标准化结果" : "命令行回执", rawReplies, C_OK, () -> {
                    rawReplies = !rawReplies;
                    scroll = 0;
                    init();
                }));
        String[] tabs = personal() ? PERSONAL : TEAM;
        int step = contentW() / tabs.length;
        for (int i = 0; i < tabs.length; i++) {
            int target = i;
            addRenderableWidget(WorkspaceUi.button(font, contentX() + i * step, TABS_Y, step - GAP, 19,
                    tabs[i], tab == i, C_OK, () -> {
                        if (tab != target) {
                            tab = target;
                            init();
                            refresh();
                        }
                    }));
        }
        teamBox = null;
        playerBox = null;
        if (hasFields()) {
            if (!personal() && tab == 4) {
                int field = (contentW() - GAP) / 2;
                teamBox = smallBox(PAD, inputY(), field, "队伍名（邀请时可用当前队伍）");
                teamBox.setValue(teamName);
                teamBox.setResponder(value -> teamName = value);
                playerBox = smallBox(PAD + field + GAP, inputY(), field, "受邀玩家名");
                playerBox.setValue(invitePlayer);
                playerBox.setResponder(value -> invitePlayer = value);
            } else if (!personal() && tab == 2) {
                teamBox = smallBox(PAD, inputY(), contentW(), "查阅队伍名（留空使用当前队伍）");
                teamBox.setValue(teamName);
                teamBox.setResponder(value -> teamName = value);
            }
        }
        for (Btn b : buttons) {
            Button button = WorkspaceUi.button(font, b.x(), b.y(), b.w(), b.h(), b.label(),
                    false, b.color(), () -> doAction(b.action()));
            button.setTooltip(Tooltip.create(Component.literal(tooltipFor(b.action()))));
            addRenderableWidget(button);
        }
    }

    private EditBox smallBox(int x, int y, int w, String hint) {
        EditBox box = new EditBox(font, x, y, w, BTN_H, Component.literal(hint));
        box.setMaxLength(64);
        box.setHint(Component.literal(hint).withStyle(ChatFormatting.DARK_GRAY));
        addRenderableWidget(box);
        return box;
    }

    // ---------------------------------------------------------------- 行为

    private void doAction(String action) {
        String team = teamBox == null ? "" : teamBox.getValue().trim();
        String player = playerBox == null ? "" : playerBox.getValue().trim();
        if (!Op.hasCgCommands()) {
            toast("当前连接没有公开 /cg 命令");
            return;
        }
        lastAction = action;
        scroll = 0;
        switch (action) {
            case "form:quota", "form:chunks", "form:group" -> showApplicationForm(action);
            case "my" -> request(Cg.my(), true);
            case "mygroups" -> request(Cg.myGroups(), true);
            case "mytop" -> request(Cg.myTop(), true);
            case "teamgroups" -> request(Op.allowed() && !team.isEmpty()
                    ? Cg.panelTeam(team) : Cg.myGroups(), true);
            case "join" -> {
                if (team.isEmpty()) {
                    toast("请输入要加入的队伍名");
                    return;
                }
                request(Cg.teamJoin(team), true);
            }
            case "applylist" -> request(Cg.applyList(), true);
            case "applyhist" -> request(Cg.applyHistory(), true);
            case "teamlist" -> request(Cg.teamList(), true);
            case "status" -> request(Cg.status(), true);
            case "accept" -> request(Cg.teamAccept(), true);
            case "deny" -> request(Cg.teamDeny(), true);
            case "leave" -> minecraft.setScreenAndShow(new net.minecraft.client.gui.screens.ConfirmScreen(
                    confirmed -> {
                        minecraft.setScreenAndShow(this);
                        if (confirmed) {
                            request(Cg.teamLeave(), true);
                        }
                    }, Component.literal("离开当前队伍？"), Component.empty()));
            case "invite" -> {
                String target = team.isEmpty() ? currentTeam : team;
                if (target == null || player.isEmpty()) {
                    toast("「队伍名」和「玩家名」都要填");
                    return;
                }
                request(Cg.teamInvite(target, player), true);
            }
            default -> {
            }
        }
    }

    /**
     * 申请只是"提交"：服务端不会因为你是 OP 就直接生效，必须再走一次 apply approve。
     * 这一步刻意不做本地捷径——审批人会被写进审计（by &lt;名&gt;），OP 自己也不例外。
     */
    private void showApplicationForm(String action) {
        SettingsScreen.Field field = switch (action) {
            case "form:quota" -> new SettingsScreen.Field("申请配额（ms/t）", "0.1–500", value -> {
                double amount = Double.parseDouble(value);
                if (!Double.isFinite(amount) || amount < 0.1 || amount > 500) {
                    throw new IllegalArgumentException();
                }
                return Cg.applyQuota(amount);
            });
            case "form:chunks" -> SettingsScreen.Field.integer("申请区块数", 1, 10000, Cg::applyChunks);
            default -> new SettingsScreen.Field("机器组名", "1–18 字符", Cg::applyGroup);
        };
        minecraft.setScreenAndShow(new SettingsScreen(this, field.label(), "提交申请",
                List.of(field), false, Op::hasCgCommands, command -> {
                    request(command, true);
                    hintApprove();
                }));
    }

    private void hintApprove() {
        toast(Op.allowed()
                ? "申请已排队 · 审批见 OP 控制台"
                : "申请已排队 · 以服务端回执为准");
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
        String name = minecraft == null || minecraft.player == null ? "" : minecraft.player.getGameProfile().name();
        WorkspaceUi.title(gg, font, width, page.label, personal() ? name : currentTeam == null ? "当前队伍待同步" : currentTeam);

        if (showOverviewCards()) {
            WorkspaceUi.metrics(gg, font, contentX(), actionY() - 42, contentW(), "当前玩家", name,
                    "当前队伍", currentTeam == null ? "待同步" : currentTeam,
                    "连接状态", Op.hasCgCommands() ? "ChunkGovernor 已连接" : "未检测到命令");
        }
        drawLog(gg);
        drawToast(gg);
        super.render(gg, mouseX, mouseY, partialTick);
    }

    private void drawLog(GuiGraphics gg) {
        int x = contentX();
        int w = contentW();
        int y0 = hasFields() ? inputY() + ROW_STEP + 10 : inputY() + 10;
        int y1 = height - 12;
        if (y1 <= y0) {
            return;
        }
        gg.fill(x - 4, y0 - 3, x + w + 2, y1, WorkspaceUi.PANEL);
        String[] tabs = personal() ? PERSONAL : TEAM;
        gg.drawString(font, tabs[tab] + " · " + (LOG.isEmpty() ? "服务端回执" : LOG.size() + " 行"),
                x, y0, WorkspaceUi.GREEN);
        y0 += 14;
        if (!rawReplies) {
            if (personal() && (tab == 1 || tab == 2 || tab == 4)) {
                drawStructured(gg, x, y0, w, y1 - y0);
            } else {
                List<List<String>> rows = ReplyFields.read(LOG);
                if (personal() && tab == 3 && latestInvite != null) {
                    rows.add(0, List.of("收到的邀请", latestInvite));
                }
                scroll = Math.clamp(scroll, 0, WorkspaceTable.maxOffset(rows.size(), y1 - y0));
                WorkspaceTable.render(gg, font, x, y0, w, y1 - y0, List.of("字段", "结果"), rows,
                        scroll, ReplyFields.emptyText(LOG));
            }
            return;
        }
        gg.enableScissor(x - 4, y0 - 3, x + w + 2, y1);
        if (LOG.isEmpty()) {
            String empty = switch (lastAction) {
                case "applylist" -> "等待回执，或没有当前玩家的待处理申请";
                case "applyhist" -> "等待回执，或没有当前玩家的历史申请";
                default -> "等待服务端回执";
            };
            if (!Op.hasCgCommands()) {
                empty = "当前连接没有公开 /cg 命令";
            } else if (personal() && tab == 3) {
                empty = latestInvite == null ? "本次连接尚未收到邀请" : latestInvite;
            }
            gg.drawString(font, fit(empty, w), x, y0, C_MUTED);
        } else {
            int perLine = Math.max(1, (y1 - y0) / LINE);
            int maxScroll = Math.max(0, LOG.size() - perLine);
            if (scroll > maxScroll) {
                scroll = maxScroll;
            }
            int from = Math.max(0, LOG.size() - perLine - scroll);
            int drawY = y0;
            for (int i = from; i < LOG.size() && drawY + LINE <= y1; i++) {
                if ((i & 1) == 0) {
                    gg.fill(x - 2, drawY - 1, x + w, drawY + LINE - 1, 0xFF19242B);
                }
                gg.drawString(font, fit(LOG.get(i), w), x, drawY, colorOf(LOG.get(i)));
                drawY += LINE;
            }
            if (maxScroll > 0) {
                String hint = "滚轮 " + (scroll > 0 ? "+" + scroll : "");
                gg.drawString(font, hint, x + w - font.width(hint), y1 - LINE, C_DIM);
            }
        }
        gg.disableScissor();
    }

    private void drawStructured(GuiGraphics gg, int x, int y, int w, int h) {
        boolean history = "applyhist".equals(lastAction);
        boolean groupTab = tab == 1 || tab == 2;
        List<String> header = groupTab ? List.of("机器组", "区块", "速度", "成本")
                : history ? List.of("申请编号", "类型", "结果", "处理人") : List.of("申请编号", "申请人", "申请内容", "状态");
        var pattern = groupTab ? GROUP_ROW : history ? HISTORY_ROW : APPLICATION_ROW;
        List<List<String>> rows = new ArrayList<>();
        for (String line : LOG) {
            var row = pattern.matcher(line);
            if (!row.matches()) {
                continue;
            }
            if (groupTab) {
                rows.add(List.of(row.group(1), row.group(2), row.group(3) + "%", row.group(4) + " ms/t"));
            } else {
                rows.add(List.of("#" + row.group(1), row.group(2), row.group(3),
                        history ? row.group(4) : "待审批"));
            }
        }
        scroll = Math.clamp(scroll, 0, WorkspaceTable.maxOffset(rows.size(), h));
        String error = LOG.stream().filter(Op::looksLikeDenial).findFirst().orElse(null);
        String empty = error == null ? "暂无可显示的服务端记录" : error;
        WorkspaceTable.render(gg, font, x, y, w, h, header, rows, scroll, empty);
    }

    private int colorOf(String line) {
        if (line.contains("失败") || line.contains("不能") || line.contains("没有") || line.contains("no such")) {
            return C_DANGER;
        }
        if (line.startsWith("✔") || line.contains("已") || line.contains("->") || line.contains("→")) {
            return C_OK;
        }
        if (line.startsWith("===")) {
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
            case "my" -> "/cg my —— 我的队伍面板（配额/我的组排行）";
            case "applylist" -> "/cg apply list —— 待处理申请";
            case "applyhist" -> "/cg apply history —— 最近处理过的申请";
            case "form:quota" -> "/cg apply quota <ms> —— 申请更多配额（0.1-500）";
            case "form:chunks" -> "/cg apply chunks <n> —— 申请更多区块（1-10000）";
            case "form:group" -> "/cg apply group <组> —— 申请接管某个组";
            case "accept" -> "/cg team accept —— 接受最近一条邀请";
            case "deny" -> "/cg team deny —— 拒绝最近一条邀请";
            case "leave" -> "/cg team leave —— 离开当前队伍（个人队会自动重建）";
            case "invite" -> "/cg team invite \"队\" <玩家> —— 邀请入队";
            case "teamlist" -> "/cg team list —— 队伍、组数、成员数";
            case "status" -> "/cg status —— 我脚下这个区块的服务端状态";
            default -> action;
        };
    }

    // ---------------------------------------------------------------- 输入

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        return super.mouseClicked(event, doubled);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (vertical == 0 || mouseY < inputY()) {
            return false;
        }
        scroll = Math.max(0, scroll + (int) Math.signum(rawReplies ? vertical : -vertical));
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
        captureUntil = 0;
        LOG.clear();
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
