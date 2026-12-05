package dev.cgmap;

import java.util.ArrayList;
import java.util.List;

/**
 * 服务端"一次性问答"的落点：{@code /cg cost chunk|area}、{@code /cg log ...} 这类
 * 一段多行文本的结果。
 *
 * <p>为什么单独一个类：这些答案不属于组的长期状态（不该塞进 {@link CgMirror}），
 * 但地图界面需要把它们显示成一块可读面板。聊天框里也能看到，只是 427×240 的分辨率下
 * 一屏塞不下十几行——面板可以就地滚动。
 */
final class ServerAnswer {
    private static String title = "";
    private static final List<String> LINES = new ArrayList<>();
    private static long at;
    private static boolean visible;
    private static int scroll;
    private static boolean error;

    private ServerAnswer() {
    }

    /**
     * 服务端回执里给聊天栏用的"操作提示"（可点击按钮 + 坐标点击说明），
     * 不是结果正文。聊天栏需要它们（{@code [返回组面板]} 是真的能点的），
     * 但地图上的面板是只读展示，混进来只会让玩家以为要按什么键、也把行数撑爆。
     *
     * <p>只按措辞精确匹配，不做"以 [ 开头就删"这种粗暴规则：日志页的时间戳
     * {@code [08:12:03]} 也以方括号开头，误删就没法排查了。
     */
    static boolean isChatChrome(String line) {
        return line.contains("点击坐标")
                || line.contains("移出/加入")
                || line.contains("返回组面板")
                || line.contains("全部组]");
    }

    /** 服务端发来一段以 {@code === ... ===} 开头的多行结果。 */
    static void show(String plain) {
        show(plain, false);
    }

    /**
     * @param isError 服务端拒绝了这次操作（配额不足 / 无权限 / 区域太大…）。
     *                这类回执如果只闪在聊天栏，玩家看到的就是"点了按钮什么都没发生"——
     *                面板标题标红，至少能就地看到"为什么没成"。
     */
    static void show(String plain, boolean isError) {
        if (plain == null || plain.isBlank()) {
            return;
        }
        List<String> all = new ArrayList<>();
        for (String line : plain.split("\n")) {
            String trimmed = line.strip();
            if (!trimmed.isEmpty() && !isChatChrome(trimmed)) {
                all.add(trimmed);
            }
        }
        if (all.isEmpty()) {
            return;
        }
        title = all.get(0);
        Cmd.noteAnswer(title);
        LINES.clear();
        LINES.addAll(all.subList(1, all.size()));
        at = System.currentTimeMillis();
        visible = true;
        scroll = 0;
        error = isError;
    }

    static boolean isError() {
        return error;
    }

    /**
     * 清掉面板内容。
     *
     * <p>切换焦点组时必须清：面板里存的还是**上一个组**的 {@code === 组 X ===} 与统计，
     * 地图上的高亮却已经换成新组——玩家看到的就是"选了一个组，屏幕上出现两个组"。
     */
    static void clear() {
        title = "";
        LINES.clear();
        visible = false;
        scroll = 0;
        error = false;
    }

    static boolean visible() {
        return visible;
    }

    static String title() {
        return title;
    }

    static List<String> lines() {
        return LINES;
    }

    static int scroll() {
        return scroll;
    }

    static void scroll(int delta, int visibleRows) {
        int max = Math.max(0, LINES.size() - Math.max(1, visibleRows));
        scroll = Math.clamp(Math.min(scroll, max) + delta, 0, max);
    }

    static void hide() {
        visible = false;
        LINES.clear();
        title = "";
    }

    static long at() {
        return at;
    }
}
