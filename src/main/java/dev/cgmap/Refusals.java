package dev.cgmap;

/**
 * “这条消息是不是 CG 对单条命令的拒绝回执”。
 *
 * <p>判断方式是白名单前缀 + 长度上限，不是关键词包含：普通聊天里出现
 * “失败 / 不能 / 无法”太常见，按包含判断会把别人的闲聊弹成红色错误面板。
 *
 * <p>独立成类是为了能脱离客户端单独测试（见 {@code tests/java/dev/cgmap/UnitCheck}）。
 */
public final class Refusals {
    /** 服务端写死的拒绝句式开头（改服务端文案时同步这里）。 */
    private static final String[] PREFIXES = {
            "组已存在",
            "目标组名已存在",
            "组名只能包含",
            "没有权限",
            "你没有权限",
            "不在你的队伍",
            "只有队长",
            "超出队伍配额",
            "区域太大",
            "区块上限",
            "没有新增区块",
            "chunk already in group",
            "no such group"
    };

    /** 超过这个长度的多半是报表/列表，不可能是单条命令的回执。 */
    private static final int MAX_LEN = 200;

    private Refusals() {
    }

    public static boolean isCommandRefusal(String plain) {
        if (plain == null) {
            return false;
        }
        String trimmed = plain.strip();
        if (trimmed.isEmpty() || trimmed.length() > MAX_LEN) {
            return false;
        }
        for (String prefix : PREFIXES) {
            if (trimmed.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }
}
