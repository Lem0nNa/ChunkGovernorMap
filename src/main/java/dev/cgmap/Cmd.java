package dev.cgmap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * 发包队列。
 *
 * <p>为什么排队而不是直接发：
 * <ul>
 *   <li>ChunkGovernor 的面板有 4 tick 的防刷屏冷却，一次连发多条命令会让后几条的
 *       回执被吞掉，玩家以为没生效。</li>
 *   <li>批量操作（例如框选 30 格逐格移除）如果一口气发，会瞬间刷屏并被服务端限速。</li>
 * </ul>
 *
 * <p>队列固定节流，界面上用一个 "待发 N" 指示器把这件事显式告诉玩家。
 *
 * <p><b>1.21.11 新增的第二道闸：原版刷屏踢人。</b>服务端
 * {@code ServerGamePacketListenerImpl} 里是 {@code TickThrottler chatSpamThrottler = new TickThrottler(20, 200)}：
 * 每收到一条聊天/命令 {@code count += 20}，每 tick {@code count--}，{@code count >= 200} 就
 * {@code disconnect("disconnect.spam")}（玩家看到的是 "Kicked for spamming"）。
 * 也就是说持续速率上限是 <b>1 条/秒</b>，瞬时最多 9 条。
 * 4 tick 一发的老节奏是 5 条/秒，光开一张地图就会在两秒内被踢。
 *
 * <p>所以这里按同一个公式自我记账（{@link #spam}），只在 "发出这一条之后仍 &lt; 200" 时才放行：
 * 空闲时允许 9 条爆发，之后自动降到 1 条/秒，永远不会撞上服务端的线。
 */
public final class Cmd {
    /** 两条命令之间的最小间隔（tick）。4 tick 与 ChunkGovernor 面板冷却对齐。 */
    private static final int SPACING = 4;
    /** 原版每条命令给计数加多少。 */
    private static final int SPAM_PER_COMMAND = 20;
    /** 原版踢人的阈值：{@code count >= 200} 即断连。 */
    private static final int SPAM_LIMIT = 200;

    private static final Deque<String> QUEUE = new ArrayDeque<>();
    private static final Deque<String> RECENT = new ArrayDeque<>();
    private static final CommandJournal JOURNAL = new CommandJournal();
    private static int cooldown;
    /** 与服务端同口径的刷屏计数（0..199）。 */
    private static int spam;
    private static long lastSentGameTime = -1;

    private Cmd() {
    }

    /** 入队一条命令（不带前导斜杠）。 */
    public static void queue(String command) {
        if (command == null || command.isBlank()) {
            return;
        }
        String normalized = command.startsWith("/") ? command.substring(1) : command;
        // 同样的命令已经在队尾等待就不再重复入队（连点保护）。
        if (!QUEUE.isEmpty() && QUEUE.peekLast().equals(normalized)) {
            return;
        }
        QUEUE.addLast(normalized);
    }

    /** 立即发送，绕过队列（只用于"用户明确点了一下"的单条动作）。 */
    public static void now(String command) {
        if (command == null || command.isBlank()) {
            return;
        }
        String normalized = command.startsWith("/") ? command.substring(1) : command;
        if (!hasBudget()) {
            // 刷屏预算用完了：退回队列，等服务端计数衰减，而不是硬发被踢
            QUEUE.addLast(normalized);
            return;
        }
        raw(normalized);
        cooldown = SPACING;
        spam += SPAM_PER_COMMAND;
    }

    public static void tick() {
        CgMirror.expireFills(System.currentTimeMillis());
        // 先按服务端同口径衰减（每 tick -1）
        if (spam > 0) {
            spam--;
        }
        if (cooldown > 0) {
            cooldown--;
            return;
        }
        String next = QUEUE.pollFirst();
        if (next == null) {
            return;
        }
        if (!hasBudget()) {
            // 预算不足：放回头部，下一 tick 再试（不丢命令）
            QUEUE.addFirst(next);
            return;
        }
        if (raw(next)) {
            cooldown = SPACING;
            spam += SPAM_PER_COMMAND;
        }
    }

    /** 发出这一条之后服务端计数是否仍低于踢人阈值。 */
    private static boolean hasBudget() {
        return spam + SPAM_PER_COMMAND < SPAM_LIMIT;
    }

    private static boolean raw(String command) {
        Minecraft mc = Minecraft.getInstance();
        ClientPacketListener connection = mc.getConnection();
        if (connection == null || mc.player == null) {
            QUEUE.clear();
            return false;
        }
        connection.sendCommand(command);
        CgMirror.pageSent(command);
        CgMirror.fillSent(command);
        if (command.equals(Cg.ROOT) || command.startsWith(Cg.ROOT + " ")) {
            JOURNAL.sent(command, scope(), System.currentTimeMillis());
        }
        RECENT.addFirst(command);
        if (RECENT.size() > 80) {
            RECENT.removeLast();
        }
        lastSentGameTime = mc.level == null ? -1 : mc.level.getGameTime();
        return true;
    }

    static List<String> recent() {
        return List.copyOf(RECENT);
    }

    static List<CommandJournal.Row> journal() {
        return JOURNAL.snapshot();
    }

    static void noteAnswer(String summary) {
        JOURNAL.answer(summary, scope(), System.currentTimeMillis());
    }

    private static String scope() {
        var mc = Minecraft.getInstance();
        return mc == null || mc.level == null ? "未知维度" : mc.level.dimension().identifier().toString();
    }

    public static int pending() {
        return QUEUE.size();
    }

    /**
     * 撤销某个组还没发出的 fillat（服务端已经拒绝时，后面必然同样被拒）。
     * 列表/面板这类只读命令不动，玩家还能看到真实状态。
     */
    public static void cancelFills(String group) {
        if (group == null) {
            return;
        }
        String prefix = Cg.ROOT + " fillat " + group + " ";
        QUEUE.removeIf(c -> c.startsWith(prefix));
    }

    public static long lastSentGameTime() {
        return lastSentGameTime;
    }

    static void discardWorldCommands() {
        QUEUE.clear();
        RECENT.clear();
        lastSentGameTime = -1;
    }

    public static void reset() {
        discardWorldCommands();
        JOURNAL.clear();
        cooldown = 0;
        spam = 0;
    }
}
