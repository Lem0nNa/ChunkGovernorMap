package dev.cgmap;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从服务端聊天里读取 ChunkGovernor 已经公开的信息。
 *
 * <p>为什么这条路是"正门"而不是 hack：
 * ChunkGovernor 的面板本来就把每一格做成了可点击按钮（{@code ClickEvent.RunCommand}），
 * 地图符号用 {@code §a/§e/§c/§f} 区分"本组 / 本组冻结 / 别的组 / 空闲"。
 * 这些都是它主动发给客户端的、用于人眼阅读的内容，我们只是把同一份内容解析成结构。
 *
 * <p>解析全部走 try/catch：任何文本变化都不应该让聊天崩掉，最多是地图显示"未同步"。
 */
public final class ChatParser {

    /** 面板首行： "===== g1 [冻结] overworld 100% 3 区块 =====" */
    private static final Pattern HEADER = Pattern.compile(
            "=====\\s*(\\S+)\\s*\\[([^\\]]*)]\\s*(\\S*)\\s*(\\d+)%\\s*(\\d+)\\s*区块(?:/(\\d+))?");

    /** /cg list 的行： "g1  [冻结]  3 区块"，非 100% 速度时中间还夹着 "速度 500%"，末尾可能带组色 #RRGGBB。 */
    private static final Pattern LIST_LINE = Pattern.compile(
            "^(\\S+)\\s+\\[([^\\]]+)]\\s+(?:速度\\s*(\\d+)%\\s+)?(\\d+)\\s*区块(?:\\s+(#[0-9A-Fa-f]{6}))?");

    /** 分页区块表："… 第 3/9 页 …"。 */
    private static final Pattern CHUNK_PAGE = Pattern.compile("第\\s*(\\d+)\\s*/\\s*(\\d+)\\s*页");

    /** 地图格子的点击命令： "/cg toggle g1 12 -3" */
    private static final Pattern TOGGLE_CMD = Pattern.compile(
            "^/?cg\\s+toggle\\s+(\\S+)\\s+(-?\\d+)\\s+(-?\\d+)$");

    /** 组列表按钮： "/cg menu g1" */
    private static final Pattern MENU_CMD = Pattern.compile("^/?cg\\s+menu\\s+(\\S+)$");

    // ---------------------------------------------------------------- 单行回执
    // 服务端的状态/速度命令只回一行（"paused g1"、"speed g1 = 175%"）。
    // 旧解析器只认"面板/列表"，于是点了状态之后镜像要等下一次 /cg list 才更新，
    // 观感就是"服务端变了、客户端还显示原版"。下面这几条把这一行也吃下来。

    /** 冻结 / 常载 / 卸载： "paused g1"、"resumed g1"、"unloaded g1"。 */
    private static final Pattern ACK_STATE = Pattern.compile("^(paused|resumed|unloaded)\\s+(\\S+)$");
    /** "group g1 is now always-loaded" / "group g1 is now NORMAL"。 */
    private static final Pattern ACK_GROUP_STATE = Pattern.compile(
            "^group\\s+(\\S+)\\s+is\\s+now\\s+(always-loaded|NORMAL)$");
    /** "speed g1 = 175%"（1.3.0 起带组名；老服务端是 "speed 175%"，认不出就靠面板刷新兜底）。 */
    private static final Pattern ACK_SPEED = Pattern.compile(
            "^speed\\s+(\\S+)\\s*=\\s*(\\d+)%(?:\\s*[（(][^\\r\\n]*[)）])?$");

    /** /cg admin chunks 的表头与坐标。 */
    private static final Pattern CHUNK_HEADER = Pattern.compile("===\\s*组\\s*(\\S+)\\s*的区块(?:[(（]\\s*(\\d+)\\s*[)）])?");
    private static final Pattern CELL_MARK = Pattern.compile("\\[(-?\\d+),(-?\\d+)\\]");
    /** 列表被服务端截断时的尾巴："… 还有 1497 个未显示"。 */
    private static final Pattern TRUNCATED = Pattern.compile("还有\\s*\\d+\\s*个未显示");

    /** /cg fillat 的成功回执："added 441 chunk(s)"。 */
    private static final Pattern FILL_OK = Pattern.compile("added\\s+(\\d+)\\s+chunk");
    /** 服务端拒绝批量填充的几种说法（都是 ChunkGovernor 自己发的）。 */
    private static final String[] FILL_ERR = {
            "区域太大", "超出队伍配额", "区块上限", "没有新增区块", "chunk already in group",
            "no such group", "不在你的队伍", "只有队长", "没有权限"
    };

    /**
     * 被服务端拒绝时的措辞。这类消息以前只闪一下聊天栏——玩家点"新建组"看不到组出现，
     * 就以为"这个功能没做出来"。命中后同样进面板，只是标题标红。
     */
    private static final String[] REFUSAL = {
            "超出队伍配额", "区域太大", "没有权限", "不在你的队伍", "只有队长",
            "no such group", "chunk already in group", "区块上限", "已存在",
            "失败", "拒绝", "不能", "无法"
    };

    /** 这条文本看起来是"被拒绝"的回执吗（用于把结果弹成红标题面板）。 */
    static boolean looksLikeRefusal(String plain) {
        if (plain == null) {
            return false;
        }
        String head = plain.strip();
        int nl = head.indexOf('\n');
        if (nl >= 0 && nl < 160) {
            head = head.substring(0, nl);
        }
        for (String key : REFUSAL) {
            if (head.contains(key)) {
                return true;
            }
        }
        return false;
    }

    private ChatParser() {
    }

    public static void onGameMessage(Component message) {
        CgMirror.checkWorld();
        if (message == null) {
            return;
        }
        // 整条消息只取一次文本再去格式化：原来四个 try 块各调一次 message.getString()
        // （每次都会把整棵组件树拼成字符串），一条长面板就白拼四遍。
        String raw;
        String plain;
        try {
            raw = message.getString();
            plain = ChatFormatting.stripFormatting(raw);
        } catch (Throwable ignored) {
            return;
        }
        if (raw.isEmpty()) {
            return;
        }

        // 一次性问答（/cg cost chunk|area、/cg log …）进面板，不进组状态。
        // 判据只看“首行标题”，而且匹配“的区块 / 占用 / 日志”这些**结果类**标题：
        // 服务端原生组面板里也有一行 [本组占用] 按钮，用整段 contains 会把菜单整块当成查询结果。
        String head = firstLine(plain);
        if (head.startsWith("=== 占用 · 区块")) {
            var level = Minecraft.getInstance().level;
            if (level != null) {
                ChunkReport.feed(plain, level.dimension().identifier().toString(), System.currentTimeMillis());
            }
        }
        if (head.startsWith("===")
                && (head.contains("的区块") || head.contains("占用") || head.contains("日志"))) {
            if (!head.contains("的区块") || !CgMirror.quiet()) {
                ServerAnswer.show(plain);
            }
            // 注意：这里**不能 return**。1.8.3 就是因为在这里 return，
            // “组 X 的区块”的后半段（真正解析坐标、填归属表）被整段跳过了：
            // 面板显示正常，但 OWNER 表永远是空的 → “点一格自动切到那个组”从没生效。
        }

        if (head.startsWith("=== 我的组·按消耗排序") || ReplyFields.isGroupStatus(head)) {
            ServerAnswer.show(plain);
        }

        // /cg list json 是 1 秒一次的高频通道（一行 JSON）；/cg cost 的报表是普通聊天文本
        try {
            if (CostData.feedJson(plain) || CostData.feed(raw) || CostData.feedMyTop(raw)) {
                return;
            }
        } catch (Throwable ignored) {
            // 成本解析失败不影响其它解析
        }

        try {
            // 批量填充的回执：必须先于其它解析，否则“超出队伍配额”这类文本没人认领，
            // 界面就永远只能显示“已加入”（乐观值），看上去就是“地图上有但不生效”。
            if (parseFillReply(plain)) {
                if (looksLikeRefusal(plain)) {
                    ServerAnswer.show(plain.strip(), true);
                } else {
                    Cmd.noteAnswer(plain.strip());
                }
                return;
            }
            // 建组/改名这类单条命令被拒（“组名已存在”“没有权限”）：也进面板，标题标红。
            // 只认 CG 自己的固定句式：以前用 looksLikeRefusal() 扫全部聊天，
            // 别的玩家随口一句“不能/失败”就会弹出一块红面板。
            if (looksLikeCommandRefusal(plain)) {
                ServerAnswer.show(plain.strip(), true);
                return;
            }
            // 状态/速度的单行回执：认领了就直接对齐镜像并收工
            if (parseAck(plain.strip())) {
                Cmd.noteAnswer(plain.strip());
                return;
            }
            if (raw.contains("的区块")) {
                parseChunkList(raw);
                return;
            }
        } catch (Throwable ignored) {
            // 解析失败只影响地图刷新，不影响游戏。
        }

        try {
            if (plain.contains("=== 本维度组")) {
                parseList(plain, message);
            }
            if (plain.contains("=====")) {
                parseHeader(plain);
            }
            parseCells(message);
        } catch (Throwable ignored) {
            // 解析失败只影响地图刷新，不影响游戏。
        }
    }

    /** 首行（去掉前后空白）；没有换行就是整段。 */
    private static String firstLine(String plain) {
        String head = plain.strip();
        int nl = head.indexOf('\n');
        return (nl >= 0 ? head.substring(0, nl) : head).strip();
    }

    /**
     * 解析服务端的单行回执，并立刻更新镜像（不再等下一次列表刷新）。
     *
     * <p>覆盖：{@code paused/resumed/unloaded <组>}、{@code group <组> is now <态>}、
     * {@code speed <组> = <n>%}。三条都不匹配时返回 false，交给后面的面板/列表解析。
     */
    private static boolean parseAck(String plain) {
        Matcher m = ACK_STATE.matcher(plain);
        if (m.matches()) {
            String mode = switch (m.group(1)) {
                case "paused" -> "PAUSED";
                case "resumed" -> "ALWAYS";
                default -> "UNLOADED";
            };
            return CgMirror.ackState(m.group(2), mode);
        }
        m = ACK_GROUP_STATE.matcher(plain);
        if (m.matches()) {
            return CgMirror.ackState(m.group(1),
                    m.group(2).equals("NORMAL") ? "NORMAL" : "ALWAYS");
        }
        m = ACK_SPEED.matcher(plain);
        if (m.matches()) {
            try {
                return CgMirror.ackSpeed(m.group(1), Integer.parseInt(m.group(2)));
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return false;
    }

    /**
     * 服务端对单条命令的拒绝句式，见 {@link Refusals}（已拆成可单测的纯类）。
     */
    private static boolean looksLikeCommandRefusal(String plain) {
        return Refusals.isCommandRefusal(plain);
    }

    // ---------------------------------------------------------------- 填充回执

    /** @return true = 这条消息是填充回执，别再当别的消息解析 */
    private static boolean parseFillReply(String plain) {
        Matcher ok = FILL_OK.matcher(plain);
        if (ok.find()) {
            CgMirror.fillReply(parseInt(ok.group(1), 0), false, plain);
            return true;
        }
        if (CgMirror.pendingFills() <= 0) {
            return false;
        }
        for (String key : FILL_ERR) {
            if (plain.contains(key)) {
                String group = CgMirror.fillReply(0, true, plain);
                // 排队里还没发的同组批次一并没有意义了（配额是按队算的）
                Cmd.cancelFills(group);
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- 首行

    private static void parseHeader(String plain) {
        String firstLine = plain;
        int nl = plain.indexOf('\n');
        if (nl >= 0) {
            firstLine = plain.substring(0, nl);
        }
        Matcher m = HEADER.matcher(firstLine);
        if (!m.find()) {
            return;
        }
        String name = m.group(1);
        CgMirror.Group group = CgMirror.ensure(name);
        group.label = m.group(2).trim();
        group.speedPercent = parseInt(m.group(4), group.speedPercent);
        group.speedKnown = true;
        group.chunkCount = parseInt(m.group(5), group.chunkCount);
        group.countKnown = true;
        group.budgetChunks = m.group(6) == null ? 0 : parseInt(m.group(6), 0);
        group.budgetKnown = true;
        CgMirror.touchSync();
    }

    // ---------------------------------------------------------------- 组列表

    /** {@code /cg admin chunks <组>} 的区块列表（服务端一次最多报 200 个）。 */
    private static void parseChunkList(String plain) {
        Matcher head = CHUNK_HEADER.matcher(plain);
        if (!head.find()) {
            return;
        }
        List<long[]> cells = new ArrayList<>();
        Matcher cell = CELL_MARK.matcher(plain);
        while (cell.find()) {
            try {
                cells.add(new long[]{Long.parseLong(cell.group(1)), Long.parseLong(cell.group(2))});
            } catch (NumberFormatException ignored) {
            }
        }
        boolean empty = parseInt(head.group(2), -1) == 0
                || (head.group(2) == null && plain.substring(head.end()).matches("(?s).*?(?:暂无区块|没有区块|无区块).*"));
        if (!cells.isEmpty() || empty) {
            String group = head.group(1);
            Matcher pageInfo = CHUNK_PAGE.matcher(plain);
            if (pageInfo.find()) {
                // 分页表：逐页合并；最后一页才把"已知区块"标成全量
                int page = parseInt(pageInfo.group(1), 1);
                int pages = parseInt(pageInfo.group(2), 1);
                CgMirror.mergeChunks(group, cells, page, pages, parseInt(head.group(2), 0));
                // 全量下发的下一步：还有后续页就继续拉，客户端不主动要，永远只有前 200 格。
                CgMirror.notePages(group, page, pages);
            } else {
                CgMirror.setChunks(group, cells, TRUNCATED.matcher(plain).find());
                // 单页（标题里没有"第 p/n 页"）也要标记拉全，否则 enqueueMissing 会每帧重新排第 1 页，
                // 把 /cg admin chunks 打成死循环。
                CgMirror.notePages(group, 1, 1);
            }
        }
    }

    private static void parseList(String plain, Component message) {
        // /cg list 是本维度的"全量"列表，所以它可以用来删——没出现的就是被删掉/换成别的维度了。
        List<String> seen = new ArrayList<>();
        for (String line : plain.split("\n")) {
            Matcher m = LIST_LINE.matcher(line.trim());
            if (!m.find()) {
                continue;
            }
            CgMirror.Group group = CgMirror.ensure(m.group(1));
            group.label = m.group(2).trim();
            group.speedPercent = m.group(3) == null ? 100 : parseInt(m.group(3), group.speedPercent);
            group.speedKnown = true;
            group.chunkCount = parseInt(m.group(4), group.chunkCount);
            group.countKnown = true;
            if (m.group(5) != null) {
                group.color = m.group(5).toUpperCase(java.util.Locale.ROOT);
            }
            seen.add(m.group(1));
        }
        // 组名同时存在于按钮命令里：列表页没匹配到文本时用命令兜底。
        for (String command : collectClickCommands(message)) {
            Matcher m = MENU_CMD.matcher(command);
            if (m.matches() && !seen.contains(m.group(1))) {
                CgMirror.ensure(m.group(1));
                seen.add(m.group(1));
            }
        }
        for (String known : CgMirror.names()) {
            if (!seen.contains(known)) {
                CgMirror.removeGroup(known);
            }
        }
        CgMirror.markDimensionListed();
        CgMirror.touchSync();
    }

    // ---------------------------------------------------------------- 13×13 地图

    private static void parseCells(Component message) {
        List<Cell> cells = new ArrayList<>();
        collectCells(message, cells);
        if (cells.size() < 20) {
            // 少于 20 格基本不是地图消息（正常是 169 格），别乱改镜像。
            return;
        }
        for (Cell cell : cells) {
            Matcher m = TOGGLE_CMD.matcher(cell.command);
            if (!m.matches()) {
                continue;
            }
            String group = m.group(1);
            int cx = parseInt(m.group(2), 0);
            int cz = parseInt(m.group(3), 0);
            CgMirror.ensure(group);
            switch (cell.kind) {
                case MINE_ACTIVE, MINE_PAUSED -> CgMirror.markOwned(group, cx, cz);
                case FOREIGN -> CgMirror.markForeign(cx, cz, cell.symbol, group);
                // 服务端说这格空闲（#）：无条件清归属。
                // 以前只清"本组"，FOREIGN 幽灵就留下来了 —— 表现是"点选切组时那格闪一下再消失"。
                default -> CgMirror.markVacant(cx, cz);
            }
        }
        CgMirror.touchSync();
    }

    private enum Kind { NONE, MINE_ACTIVE, MINE_PAUSED, FOREIGN }

    private record Cell(String command, Kind kind, char symbol) {
    }

    private static void collectCells(Component component, List<Cell> out) {
        ClickEvent click = component.getStyle() == null ? null : component.getStyle().getClickEvent();
        if (click instanceof ClickEvent.RunCommand run && run.command().contains("cg toggle ")) {
            char sym = symbolOf(component);
            if (sym != 0) {
                out.add(new Cell(run.command(), kindOf(sym), sym));
            }
        }
        for (Component sibling : component.getSiblings()) {
            collectCells(sibling, out);
        }
    }

    private static char symbolOf(Component component) {
        String text = component.getString();
        int idx = text.indexOf('\u00a7');
        if (idx >= 0 && idx + 1 < text.length()) {
            char legacy = Character.toLowerCase(text.charAt(idx + 1));
            if (Character.digit(legacy, 16) >= 0) {
                return legacy;
            }
        }
        var color = component.getStyle().getColor();
        if (color == null) {
            return 0;
        }
        for (var format : net.minecraft.ChatFormatting.values()) {
            Integer legacyColor = format.getColor();
            if (legacyColor != null && legacyColor == color.getValue()) {
                return format.getChar();
            }
        }
        return 0;
    }

    /**
     * 服务端用 §a=本组运行 / §e=本组冻结 / §f=空闲；**其余任何颜色**都是"别的组"，
     * 每种颜色对应一个确定的组（见服务端 Menu 的色板）。
     */
    private static Kind kindOf(char symbol) {
        return switch (symbol) {
            case 'a' -> Kind.MINE_ACTIVE;
            case 'e' -> Kind.MINE_PAUSED;
            case 'f', '7' -> Kind.NONE;
            default -> Kind.FOREIGN;
        };
    }

    private static List<String> collectClickCommands(Component component) {
        List<String> out = new ArrayList<>();
        collectClickCommands(component, out);
        return out;
    }

    private static void collectClickCommands(Component component, List<String> out) {
        ClickEvent click = component.getStyle() == null ? null : component.getStyle().getClickEvent();
        if (click instanceof ClickEvent.RunCommand run) {
            out.add(run.command());
        }
        for (Component sibling : component.getSiblings()) {
            collectClickCommands(sibling, out);
        }
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
