package dev.cgmap;

/**
 * 组的展示口径：速度、随机刻、短名。
 *
 * <p>全部是纯函数（只吃整数/字符串），从 {@code ChunkMapScreen} 里拆出来，
 * 这样这些“到底该显示几倍”的换算不用再依附在 2800 行的界面类上，也能单独测。
 *
 * <p><b>1.1.0 修复</b>：旧 {@code randomTickResolved} 写的是
 * {@code 1 + max(1, speed/100 - 1)}，于是 101%–199% 显示 “auto → 2×”，
 * 而服务端 {@code RandomTickControl.autoFromSpeed} 在 150% 时按 1× 执行——
 * 客户端把服务端的行为显示成了两倍。正确口径与 {@code UnitCheck} 里的
 * {@code rt speed 200/250/500} 一致：{@code clamp(floor(speed/100), 1, max)}。
 */
public final class GroupMetrics {
    /** 与服务端 {@code RandomTickControl} 的上限档位一致。 */
    public static final int MAX_RT = 5;

    private GroupMetrics() {
    }

    /** 速度文案：默认 100%。 */
    public static String speedText(int speedPercent) {
        return speedPercent + "%";
    }

    /**
     * auto 档位实际折算出的随机刻倍率。
     *
     * @param speedPercent 组速度（0–500）
     * @param manual       {@code randomTicks}；{@code >=0} 表示手动指定，直接用它
     */
    public static int randomTickResolved(int speedPercent, int manual) {
        if (manual >= 0) {
            return manual;
        }
        if (speedPercent <= 100) {
            return 1;
        }
        return Math.max(1, Math.min(MAX_RT, speedPercent / 100));
    }

    public static String randomTickText(int speedPercent, int manual) {
        if (manual >= 0) {
            return manual + "×（手动）";
        }
        return "auto → " + randomTickResolved(speedPercent, manual) + "×";
    }

    /** 组名截断（行内宽度有限，6 个字符够区分）。 */
    public static String shortName(String name) {
        return shortName(name, 6);
    }

    public static String shortName(String name, int max) {
        if (name == null) {
            return "-";
        }
        return name.length() <= max ? name : name.substring(0, max);
    }

    /** 闭区间矩形的格子数。 */
    public static int rectArea(int x0, int z0, int x1, int z1) {
        return (Math.abs(x1 - x0) + 1) * (Math.abs(z1 - z0) + 1);
    }
}
