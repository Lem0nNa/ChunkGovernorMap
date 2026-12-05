package dev.cgmap;

import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

final class TeamWorkspaceScreen extends Screen {
    private enum Tab {
        OVERVIEW("队伍概览"), MEMBERS("成员"), GROUPS("队伍机器组"), APPLICATIONS("队伍申请"), SETTINGS("队伍设置");
        final String label;
        Tab(String label) {
            this.label = label;
        }
    }

    private record GroupRow(String name, String chunks, String speed, String cost) {}
    private record TeamRow(String name, String used, String quota, String groups, String members, String invites) {}
    private record Application(String id, String kind, String detail) {}
    private record Hit(int x, int y, int width, int height, Runnable action) {}

    private static final Pattern OWN = Pattern.compile("^=== 我的队伍 (.+) ===$");
    private static final Pattern SUMMARY = Pattern.compile("^配额 *(\\d+(?:\\.\\d+)?)/(\\d+(?:\\.\\d+)?)ms.*");
    private static final Pattern COUNTS = Pattern.compile("^组 +(\\d+) +区块 +(\\d+) +成员 +(\\d+).*");
    private static final Pattern DIRECTORY = Pattern.compile("^(.+?) +(\\d+(?:\\.\\d+)?)/(\\d+(?:\\.\\d+)?)ms"
            + " +组=(\\d+) +成员=(\\d+) +待邀请=(\\d+)$");
    private static final Pattern GROUP = Pattern.compile("^(?:\\d+\\. )?(\\S+) +(\\d+)区块 +(\\d+)% +(\\d+(?:\\.\\d+)?)ms.*");
    private static final Pattern INVITED = Pattern.compile("^已邀请 ([A-Za-z0-9_]{1,16}) 加入 (.+)$");
    private final ChunkMapScreen map;
    private final List<Hit> hits = new ArrayList<>();
    private final List<TeamRow> directory = new ArrayList<>();
    private final List<GroupRow> groups = new ArrayList<>();
    private final List<Application> applications = new ArrayList<>();
    private final List<String> rawReplies = new ArrayList<>();
    private boolean showRaw;
    private int rawOffset;
    private final java.util.Map<String, List<String>> confirmedInvites = new java.util.HashMap<>();
    private Tab tab = Tab.OVERVIEW;
    private String ownTeam;
    private String viewedTeam;
    private String used = "—";
    private String quota = "—";
    private String members = "—";
    private String groupCount = "—";
    private String filter = "";
    private String notice = "";
    private boolean groupReply;
    private boolean applicationReply;
    private int offset;
    private long actionUntil;
    private String expectedAction;

    TeamWorkspaceScreen(ChunkMapScreen map) {
        super(Component.literal("队伍"));
        this.map = map;
    }

    void refresh() {
        if (!Op.hasCgCommands()) {
            notice = "当前连接未提供 ChunkGovernor 命令";
            return;
        }
        rawReplies.clear();
        rawOffset = 0;
        switch (tab) {
            case OVERVIEW, GROUPS -> {
                Cmd.queue(Cg.my());
                if (Op.allowed() && viewedTeam != null && !viewedTeam.equals(ownTeam)) {
                    Cmd.queue(Cg.panelTeam(viewedTeam));
                } else {
                    Cmd.queue(Cg.myGroups());
                }
                Cmd.queue(Cg.teamList());
            }
            case MEMBERS, SETTINGS -> {
                Cmd.queue(Cg.my());
                Cmd.queue(Cg.teamList());
            }
            case APPLICATIONS -> {
                if (ownTeam == null) {
                    Cmd.queue(Cg.my());
                }
                if (viewedTeam == null) {
                    Cmd.queue(Cg.applyListJson());
                }
            }
        }
    }

    private String team() {
        return viewedTeam == null ? ownTeam : viewedTeam;
    }

    private boolean own() {
        return ownTeam != null && ownTeam.equals(team());
    }

    private TeamRow summary() {
        return directory.stream().filter(row -> row.name().equals(team())).findFirst().orElse(null);
    }

    void receive(Component message) {
        String plain = ChatFormatting.stripFormatting(message.getString());
        if (plain == null) {
            return;
        }
        String text = plain.strip().replaceFirst("^[✔✓] +", "");
        if (text.isBlank()) {
            return;
        }
        String[] lines = text.split("\\R");
        String title = lines[0].strip();
        var yourTeam = OWN.matcher(title);
        if (yourTeam.matches()) {
            addRawReply(lines);
            if (viewedTeam == null && !java.util.Objects.equals(ownTeam, yourTeam.group(1))) {
                dropGroupRows();
            }
            ownTeam = yourTeam.group(1);
            for (String raw : lines) {
                var cost = SUMMARY.matcher(raw.strip());
                var counts = COUNTS.matcher(raw.strip());
                if (cost.matches()) {
                    used = cost.group(1);
                    quota = cost.group(2);
                }
                if (counts.matches()) {
                    groupCount = counts.group(1);
                    members = counts.group(3);
                }
            }
        } else if ("=== 队伍 ===".equals(title)) {
            addRawReply(lines);
            directory.clear();
            for (String raw : lines) {
                var row = DIRECTORY.matcher(raw.strip());
                if (row.matches()) {
                    directory.add(new TeamRow(row.group(1), row.group(2), row.group(3),
                            row.group(4), row.group(5), row.group(6)));
                }
            }
        } else if (team() != null && (title.startsWith("=== 全部组（" + team() + "，")
                || title.equals("=== 队伍 " + team() + " ==="))) {
            addRawReply(lines);
            groups.clear();
            for (String raw : lines) {
                var row = GROUP.matcher(raw.strip());
                if (row.matches()) {
                    groups.add(new GroupRow(row.group(1), row.group(2), row.group(3), row.group(4)));
                }
            }
            groupReply = true;
        } else if (text.startsWith("{") && tab == Tab.APPLICATIONS) {
            readApplications(text);
        } else if (expectedAction != null && System.currentTimeMillis() <= actionUntil) {
            var invite = INVITED.matcher(title);
            boolean success = title.equals(expectedAction);
            if (success && invite.matches()) {
                var names = confirmedInvites.computeIfAbsent(invite.group(2), ignored -> new ArrayList<>());
                if (!names.contains(invite.group(1))) {
                    names.add(invite.group(1));
                }
            }
            if (success || plain.strip().startsWith("✘") || Op.looksLikeDenial(title)) {
                notice = title;
                addRawReply(lines);
                expectedAction = null;
                if (success) {
                    dropGroupRows();
                    rebuild();
                    refresh();
                }
            }
        }
        if (yourTeam.matches() && tab == Tab.MEMBERS && own()) {
            rebuild();
        }
        if (yourTeam.matches() && tab == Tab.SETTINGS) {
            rebuild();
        }
    }

    private void addRawReply(String[] lines) {
        rawReplies.addAll(List.of(lines));
        if (rawReplies.size() > 600) {
            rawReplies.subList(0, rawReplies.size() - 600).clear();
        }
    }

    private void readApplications(String text) {
        try {
            var root = JsonParser.parseString(text).getAsJsonObject();
            if (!"apply".equals(root.get("cg").getAsString()) || minecraft.player == null) {
                return;
            }
            String player = minecraft.player.getGameProfile().name();
            List<Application> parsed = new ArrayList<>();
            List<String> ownRequestRows = new ArrayList<>();
            for (var item : root.getAsJsonArray("requests")) {
                var row = item.getAsJsonObject();
                if (!player.equals(row.get("player").getAsString())) {
                    continue;
                }
                String type = row.get("type").getAsString();
                String kind = switch (type) {
                    case "quota" -> "配额";
                    case "chunks" -> "区块上限";
                    case "group" -> "建组";
                    default -> type;
                };
                String detail = switch (type) {
                    case "quota" -> row.get("amount").getAsString() + " ms/t";
                    case "chunks" -> row.get("amount").getAsString() + " 区块";
                    default -> row.get("target").getAsString();
                };
                parsed.add(new Application(row.get("id").getAsString(), kind, detail));
                ownRequestRows.add(row.toString());
            }
            addRawReply(ownRequestRows.toArray(String[]::new));
            applications.clear();
            applications.addAll(parsed);
            applicationReply = true;
        } catch (RuntimeException malformedReply) {
            // Keep the last completed snapshot.
        }
    }

    @Override
    protected void init() {
        rebuild();
    }

    private int inset() {
        return width >= 700 ? 20 : 8;
    }

    private int body() {
        return 103;
    }

    private void rebuild() {
        clearWidgets();
        WorkspaceUi.navigation(this::addRenderableWidget, font, width, WorkspaceUi.Page.TEAM, map, this);
        addRenderableWidget(WorkspaceUi.playerSection(font, width, true, map));
        addRenderableWidget(WorkspaceUi.button(font, width - 193, WorkspaceUi.HEADER + 2, 91, 18,
                showRaw ? "标准化结果" : "命令行回执", showRaw, WorkspaceUi.GREEN, () -> {
                    showRaw = !showRaw;
                    rebuild();
                }));
        int x = inset();
        int w = width - 2 * x;
        int step = w / Tab.values().length;
        for (Tab item : Tab.values()) {
            button(x + item.ordinal() * step, 51, step - 4, item.label, item == tab, () -> go(item));
        }
        button(width - x - 73, 78, 73, "刷新", false, this::refresh);
        if (showRaw) {
            hits.clear();
            return;
        }
        if (Op.allowed() && tab != Tab.SETTINGS && w >= 440) {
            button(width - x - 164, 78, 86, "切换查阅队伍", false, () -> go(Tab.SETTINGS));
        }
        switch (tab) {
            case OVERVIEW -> {
                int half = (w - 8) / 2;
                button(x, 148, half, "查看队伍机器组 →", false, () -> go(Tab.GROUPS));
                button(x + half + 8, 148, half, "管理成员 →", false, () -> go(Tab.MEMBERS));
            }
            case MEMBERS -> {
                if (team() != null && (own() || Op.allowed())) {
                    button(x, 78, 100, "＋ 邀请成员", true, () -> memberForm(false));
                    if (Op.allowed()) {
                        button(x + 104, 78, 100, "移除成员", false, () -> memberForm(true));
                    }
                }
            }
            case GROUPS -> {
                EditBox search = new EditBox(font, x, 79, Math.min(235, w - 84), 19,
                        Component.literal("搜索队伍机器组"));
                search.setHint(Component.literal("搜索队伍机器组"));
                search.setValue(filter);
                search.setResponder(value -> {
                    filter = value;
                    offset = 0;
                });
                addRenderableWidget(search);
            }
            case SETTINGS -> {
                if (own()) {
                    button(width / 2 + 12, 146, width / 2 - x - 20, "离开当前队伍", false, this::leave);
                }
            }
            default -> { }
        }
    }

    private void button(int x, int y, int w, String label, boolean active, Runnable action) {
        addRenderableWidget(WorkspaceUi.button(font, x, y, w, 21, label, active, WorkspaceUi.GREEN, action));
    }

    private void go(Tab next) {
        if (tab != next) {
            tab = next;
            offset = 0;
            notice = "";
            rebuild();
            refresh();
        }
    }

    private void leave() {
        String target = ownTeam;
        var connection = minecraft.getConnection();
        minecraft.setScreenAndShow(new ConfirmScreen(confirmed -> {
            minecraft.setScreenAndShow(this);
            if (confirmed && connection == minecraft.getConnection() && target.equals(ownTeam) && Op.hasCgCommands()) {
                sendAction(Cg.teamLeave(), "已离开队伍 " + target);
            }
        }, Component.literal("离开「" + target + "」？"), Component.literal("/cg team leave")));
    }

    private void memberForm(boolean remove) {
        String target = team();
        String label = remove ? "移除成员" : "邀请成员";
        var player = new SettingsScreen.Field("玩家名", "1–16 个字母、数字或下划线", name -> {
            if (!name.matches("[A-Za-z0-9_]{1,16}")) {
                throw new IllegalArgumentException();
            }
            return remove ? Cg.teamRemove(target, name) : Cg.teamInvite(target, name);
        });
        minecraft.setScreenAndShow(new SettingsScreen(this, label + " · " + target, label, List.of(player), false,
                () -> Op.hasCgCommands() && (remove ? Op.allowed() : own() || Op.allowed()),
                command -> {
                    String name = command.substring(command.lastIndexOf(' ') + 1);
                    sendAction(command, remove ? "已把 " + name + " 移出 " + target : "已邀请 " + name + " 加入 " + target);
                }));
    }

    private void sendAction(String command, String success) {
        expectedAction = success;
        actionUntil = System.currentTimeMillis() + 30000;
        notice = "已提交，等待服务端回复";
        Cmd.queue(command);
    }

    private void dropGroupRows() {
        groups.clear();
        groupReply = false;
        offset = 0;
    }

    private void browse(TeamRow row) {
        if (Op.allowed()) {
            viewedTeam = row.name().equals(ownTeam) ? null : row.name();
            dropGroupRows();
            tab = Tab.OVERVIEW;
            rebuild();
            refresh();
        } else {
            var connection = minecraft.getConnection();
            minecraft.setScreenAndShow(new ConfirmScreen(confirmed -> {
                minecraft.setScreenAndShow(this);
                if (confirmed && minecraft.getConnection() == connection && Op.hasCgCommands()) {
                    sendAction(Cg.teamJoin(row.name()), minecraft.player.getGameProfile().name() + " -> " + row.name());
                }
            }, Component.literal("加入「" + row.name() + "」？"), Component.literal("加入条件由服务端检查。")));
        }
    }

    private void groupDetails(GroupRow group) {
        minecraft.setScreenAndShow(new GroupDetailsScreen(this, group));
    }

    static final class GroupDetailsScreen extends Screen {
        private final TeamWorkspaceScreen parent;
        private final GroupRow group;

        private GroupDetailsScreen(TeamWorkspaceScreen parent, GroupRow group) {
            super(Component.literal("机器组详情"));
            this.parent = parent;
            this.group = group;
        }
            @Override protected void init() {
                addRenderableWidget(WorkspaceUi.button(font, 16, 178, 100, 22, "返回队伍", false,
                        WorkspaceUi.GREEN, () -> minecraft.setScreenAndShow(parent)));
                addRenderableWidget(WorkspaceUi.button(font, 124, 178, 125, 22, "刷新组数据", false,
                        WorkspaceUi.GREEN, () -> Cmd.queue(Cg.listJson())));
                var locate = WorkspaceUi.button(font, 257, 178, 100, 22, "地图定位", false,
                        WorkspaceUi.GREEN, () -> parent.map.showTeamGroup(group.name()));
                var live = parent.currentDimensionGroup(group.name());
                locate.active = live != null && !live.chunks.isEmpty();
                addRenderableWidget(locate);
            }

            @Override public void onClose() {
                minecraft.setScreenAndShow(parent);
            }

            @Override public boolean isPauseScreen() {
                return false;
            }

            @Override public void render(GuiGraphics gg, int mouseX, int mouseY, float tick) {
                gg.fill(0, 0, width, height, WorkspaceUi.BACKGROUND);
                var live = parent.currentDimensionGroup(group.name());
                gg.drawString(font, group.name() + " · " + parent.team(), 16, 22, WorkspaceUi.TEXT);
                String[] labels = {"区块数", "速度", "成本", "配置模式", "实际运行"};
                String[] values = {group.chunks(), group.speed() + "%", group.cost() + " ms/t",
                        live == null ? "当前维度未同步" : live.modeText(), live == null ? "未同步" : live.runtimeText()};
                for (int i = 0; i < labels.length; i++) {
                    gg.drawString(font, labels[i], 16, 50 + i * 24, WorkspaceUi.MUTED);
                    gg.drawString(font, values[i], 127, 50 + i * 24, WorkspaceUi.TEXT);
                }
                super.render(gg, mouseX, mouseY, tick);
            }
    }

    @Override
    public void render(GuiGraphics gg, int mouseX, int mouseY, float tick) {
        hits.clear();
        if (expectedAction != null && System.currentTimeMillis() > actionUntil) {
            expectedAction = null;
            notice = "未收到可识别的确认，请刷新后核对结果";
        }
        gg.fill(0, 0, width, height, WorkspaceUi.BACKGROUND);
        WorkspaceUi.header(gg, font, width);
        WorkspaceUi.title(gg, font, width, "队伍", team() == null ? "正在同步当前队伍"
                : team() + (own() ? " · 当前队伍" : " · OP 查阅"));
        int x = inset();
        int w = width - 2 * x;
        if (showRaw) {
            drawRawReplies(gg, x, w);
        } else {
            switch (tab) {
                case OVERVIEW -> overview(gg, x, w);
                case MEMBERS -> members(gg, x, w);
                case GROUPS -> groupTable(gg, x, w);
                case APPLICATIONS -> applicationTable(gg, x, w);
                case SETTINGS -> settings(gg, x, w);
            }
        }
        gg.fill(0, height - 18, width, height, WorkspaceUi.BACKGROUND);
        gg.drawString(font, WorkspaceUi.trim(font, notice, w), x, height - 13, WorkspaceUi.AMBER);
        super.render(gg, mouseX, mouseY, tick);
    }

    private void drawRawReplies(GuiGraphics gg, int x, int w) {
        int top = body();
        gg.fill(x, top, x + w, height - 18, WorkspaceUi.PANEL);
        if (rawReplies.isEmpty()) {
            gg.drawString(font, "暂无服务端回执", x + 6, top + 6, WorkspaceUi.MUTED);
            return;
        }
        gg.enableScissor(x, top, x + w, height - 18);
        for (int row = 0; row < rawLineCount() && rawOffset + row < rawReplies.size(); row++) {
            gg.drawString(font, WorkspaceUi.trim(font, rawReplies.get(rawOffset + row), w - 12),
                    x + 6, top + 6 + 12 * row, WorkspaceUi.TEXT);
        }
        gg.disableScissor();
    }

    private int rawLineCount() {
        return Math.max(1, (height - 24 - body()) / 12);
    }

    private void overview(GuiGraphics gg, int x, int w) {
        TeamRow row = summary();
        String count = own() ? groupCount : row == null ? "—" : row.groups();
        String memberCount = own() ? members : row == null ? "—" : row.members();
        String usage = own() ? used + " / " + quota : row == null ? "—" : row.used() + " / " + row.quota();
        WorkspaceUi.metrics(gg, font, x, body(), w, "当前查阅队伍", team() == null ? "待同步" : team(),
                "成员", memberCount, "机器组", count, "成本 / 配额 (ms/t)", usage);
        int half = (w - 8) / 2;
        panel(gg, x, 175, half, "队伍机器组概况");
        panel(gg, x + half + 8, 175, half, "队伍成员");
        int y = 200;
        for (GroupRow group : groups.stream().limit(4).toList()) {
            if (y + 18 >= height - 18) {
                break;
            }
            gg.drawString(font, WorkspaceUi.trim(font, group.name() + " · " + group.chunks() + " 区块", half - 16),
                    x + 8, y, WorkspaceUi.TEXT);
            y += 19;
        }
        if (groups.isEmpty()) {
            gg.drawString(font, groupReply ? "暂无机器组" : "等待机器组数据", x + 8, 200, WorkspaceUi.MUTED);
        }
        gg.drawString(font, "成员总数 · " + memberCount, x + half + 16, 200, WorkspaceUi.TEXT);
        gg.drawString(font, "待接受邀请 · " + (row == null ? "—" : row.invites()),
                x + half + 16, 219, WorkspaceUi.MUTED);
    }

    private void members(GuiGraphics gg, int x, int w) {
        TeamRow row = summary();
        panel(gg, x, body(), w, "队伍成员 · " + (own() ? members : row == null ? "—" : row.members()) + " 人");
        columns(gg, x + 8, body() + 25, w - 16, "玩家", "身份", "在线状态");
        if (own() && minecraft.player != null) {
            columns(gg, x + 8, body() + 43, w - 16, minecraft.player.getGameProfile().name(), "当前玩家", "在线");
        }
        gg.drawString(font, "服务端未提供其他成员的名单或加入时间", x + 8, body() + 62, WorkspaceUi.MUTED);
        panel(gg, x, body() + 82, w, "待接受邀请 · " + (row == null ? "—" : row.invites()));
        List<String> invites = team() == null ? List.of() : confirmedInvites.getOrDefault(team(), List.of());
        if (invites.isEmpty() || "0".equals(row == null ? null : row.invites())) {
            gg.drawString(font, "仅显示本次打开页面后服务端确认的邀请", x + 8, body() + 106, WorkspaceUi.MUTED);
        } else {
            for (int i = 0; i < invites.size() && body() + 125 + i * 19 < height - 18; i++) {
                columns(gg, x + 8, body() + 106 + i * 19, w - 16, invites.get(i), "已发送", "当前状态未公开");
            }
        }
    }

    private void groupTable(GuiGraphics gg, int x, int w) {
        int y = body();
        panel(gg, x, y, w, "队伍机器组");
        columns(gg, x + 8, y + 25, w - 16, "机器组", "区块数", "配置模式 / 运行", "速度", "组成本", "操作");
        String query = filter.strip().toLowerCase(Locale.ROOT);
        var shown = groups.stream().filter(group -> group.name().toLowerCase(Locale.ROOT).contains(query)).toList();
        y += 42;
        if (shown.isEmpty()) {
            gg.drawString(font, groupReply ? "没有匹配的机器组" : "等待服务端返回队伍机器组",
                    x + 8, y, WorkspaceUi.MUTED);
        }
        int first = firstRow(shown.size(), y);
        for (int i = first; i < shown.size() && y + 20 < height - 18; i++, y += 22) {
            GroupRow group = shown.get(i);
            var live = currentDimensionGroup(group.name());
            gg.fill(x + 3, y, x + w - 3, y + 21, 0xFF202C33);
            columns(gg, x + 8, y + 6, w - 16, group.name(), group.chunks(),
                    live == null ? "未同步" : live.modeText() + " / " + live.runtimeText(), group.speed() + "%", group.cost() + " ms/t", "");
            rowButton(gg, x + w * 5 / 6, y, w / 6, "查看详情", () -> groupDetails(group));
        }
    }

    private void applicationTable(GuiGraphics gg, int x, int w) {
        panel(gg, x, body(), w, "队伍申请");
        if (viewedTeam != null && !own()) {
            gg.drawString(font, "服务端未提供该队伍的申请范围。", x + 8, body() + 24, WorkspaceUi.MUTED);
            return;
        }
        gg.drawString(font, "服务端未提供队伍归属字段。以下是本人可见的待审批申请。", x + 8, body() + 24, WorkspaceUi.MUTED);
        columns(gg, x + 8, body() + 42, w - 16, "编号", "类型", "内容", "状态");
        int y = body() + 58;
        if (applications.isEmpty()) {
            gg.drawString(font, applicationReply ? "暂无本人待审批申请" : "等待申请列表", x + 8, y, WorkspaceUi.MUTED);
        }
        int first = firstRow(applications.size(), y);
        for (int i = first; i < applications.size() && y + 20 < height - 18; i++, y += 22) {
            Application item = applications.get(i);
            gg.fill(x + 3, y, x + w - 3, y + 21, 0xFF202C33);
            columns(gg, x + 8, y + 6, w - 16, "#" + item.id(), item.kind(), item.detail(), "待审批");
        }
    }

    private void settings(GuiGraphics gg, int x, int w) {
        int half = (w - 8) / 2;
        panel(gg, x, body(), half, "队伍资料");
        panel(gg, x + half + 8, body(), half, "队伍操作");
        TeamRow row = summary();
        columns(gg, x + 8, body() + 24, half - 16, "名称", team() == null ? "待同步" : team());
        columns(gg, x + 8, body() + 42, half - 16, "配额", own() ? quota : row == null ? "—" : row.quota());
        columns(gg, x + 8, body() + 60, half - 16, "使用", own() ? used : row == null ? "—" : row.used());
        gg.drawString(font, Op.allowed() ? "从目录切换查阅范围" : "加入条件由服务端决定",
                x + half + 16, body() + 24, WorkspaceUi.MUTED);
        int y = body() + 90;
        gg.drawString(font, "队伍目录", x + 8, y, WorkspaceUi.TEXT);
        y += 17;
        int first = firstRow(directory.size(), y);
        for (int i = first; i < directory.size() && y + 20 < height - 18; i++, y += 22) {
            TeamRow entry = directory.get(i);
            boolean current = entry.name().equals(ownTeam);
            gg.fill(x, y, x + w, y + 21, WorkspaceUi.PANEL);
            columns(gg, x + 8, y + 6, w - 16, entry.name(), entry.members() + " 人", entry.quota() + " ms/t",
                    current && !Op.allowed() ? "当前队伍" : "");
            if (!current || Op.allowed()) {
                rowButton(gg, x + w * 3 / 4, y, w / 4, Op.allowed() ? "查阅队伍" : "加入队伍", () -> browse(entry));
            }
        }
    }

    private int firstRow(int count, int y) {
        int rows = Math.max(1, (height - 19 - y) / 22);
        return Math.min(offset, Math.max(0, count - rows));
    }

    private void rowButton(GuiGraphics gg, int x, int y, int width, String label, Runnable action) {
        int buttonWidth = Math.min(94, width - 8);
        gg.fill(x + 2, y + 2, x + 2 + buttonWidth, y + 19, 0xFF314D40);
        gg.drawCenteredString(font, WorkspaceUi.trim(font, label, buttonWidth - 4),
                x + 2 + buttonWidth / 2, y + 6, WorkspaceUi.TEXT);
        hits.add(new Hit(x + 2, y + 2, buttonWidth, 17, action));
    }

    private CgMirror.Group currentDimensionGroup(String name) {
        var live = CgMirror.group(name);
        return live != null && live.owner.equals(team()) ? live : null;
    }

    private void panel(GuiGraphics gg, int x, int y, int w, String title) {
        gg.fill(x, y, x + w, Math.min(height - 18, y + 124), WorkspaceUi.PANEL);
        gg.drawString(font, WorkspaceUi.trim(font, title, w - 16), x + 8, y + 7, WorkspaceUi.GREEN);
    }

    private void columns(GuiGraphics gg, int x, int y, int width, String... values) {
        int step = width / values.length;
        for (int i = 0; i < values.length; i++) {
            gg.drawString(font, WorkspaceUi.trim(font, values[i], step - 5),
                    x + i * step, y, WorkspaceUi.TEXT);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        if (super.mouseClicked(event, doubled)) {
            return true;
        }
        if (event.button() != Keys.MOUSE_LEFT) {
            return false;
        }
        for (Hit hit : hits) {
            if (event.x() >= hit.x() && event.x() < hit.x() + hit.width()
                    && event.y() >= hit.y() && event.y() < hit.y() + hit.height()) {
                hit.action().run();
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (showRaw) {
            rawOffset = Math.clamp(rawOffset - (int) Math.signum(vertical), 0,
                    Math.max(0, rawReplies.size() - rawLineCount()));
            return true;
        }
        String query = filter.strip().toLowerCase(Locale.ROOT);
        int count = switch (tab) {
            case GROUPS -> (int) groups.stream().filter(group -> group.name().toLowerCase(Locale.ROOT).contains(query)).count();
            case APPLICATIONS -> applications.size();
            case SETTINGS -> directory.size();
            default -> 0;
        };
        int start = body() + switch (tab) {
            case GROUPS -> 42;
            case APPLICATIONS -> 58;
            case SETTINGS -> 107;
            default -> 0;
        };
        offset = Math.clamp(firstRow(count, start) - (int) Math.signum(vertical), 0, Math.max(0, count - 1));
        return vertical != 0;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreenAndShow(map);
        }
    }
}
