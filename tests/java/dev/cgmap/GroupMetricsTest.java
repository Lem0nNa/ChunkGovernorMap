package dev.cgmap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 展示口径单测：速度/随机刻/名字/面积。
 *
 * <p>为什么这些“显示文本”值得单测：{@code randomTickResolved} 和服务端
 * {@code RandomTickControl.autoFromSpeed} 必须**逐档一致**，不一致时玩家会看到
 * “面板写 2×、实际跑 1×”——没有任何报错，只有投诉。
 */
class GroupMetricsTest {

    @Test
    @DisplayName("随机刻口径与服务端 autoFromSpeed 逐档一致")
    void randomTickResolved() {
        assertEquals(1, GroupMetrics.randomTickResolved(100, -1));
        assertEquals(1, GroupMetrics.randomTickResolved(150, -1));
        // 199% 不能进位到 2×：1.99 向下取整，服务端也是 getasInt 截断
        assertEquals(1, GroupMetrics.randomTickResolved(199, -1));
        assertEquals(2, GroupMetrics.randomTickResolved(200, -1));
        assertEquals(2, GroupMetrics.randomTickResolved(250, -1));
        assertEquals(5, GroupMetrics.randomTickResolved(500, -1));

        // 手动值优先：speed 再高也按手动的 0 / 4
        assertEquals(0, GroupMetrics.randomTickResolved(100, 0));
        assertEquals(4, GroupMetrics.randomTickResolved(500, 4));
    }

    @Test
    @DisplayName("随机刻文本")
    void randomTickText() {
        assertEquals("auto → 1×", GroupMetrics.randomTickText(150, -1));
        assertEquals("3×（手动）", GroupMetrics.randomTickText(100, 3));
    }

    @Test
    @DisplayName("速度文本")
    void speedText() {
        assertEquals("100%", GroupMetrics.speedText(100));
    }

    @Test
    @DisplayName("组名截断：超 6 字符截断，null 显示 -")
    void shortName() {
        assertEquals("abcdef", GroupMetrics.shortName("abcdef"));
        assertEquals("abcdef", GroupMetrics.shortName("abcdefg"));
        assertEquals("-", GroupMetrics.shortName(null));
    }

    @Test
    @DisplayName("矩形面积：与端点顺序无关")
    void rectArea() {
        assertEquals(16, GroupMetrics.rectArea(0, 0, 3, 3));
        assertEquals(16, GroupMetrics.rectArea(3, 3, 0, 0));
    }
}
