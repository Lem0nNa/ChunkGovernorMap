package dev.cgmap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 拒绝句式判定单测。
 *
 * <p>用途：客户端把服务端回包当成“我这条命令失败了吗”。如果判定过宽，
 * 普通聊天（“今天失败了，不能上线”）会被当成命令失败，于是本地先回滚一次改动，
 * 玩家看到的是“地图上的选择自己弹回去了”。
 */
class RefusalsTest {

    @Test
    @DisplayName("CG 自己的拒绝句式")
    void recognizesOwnRefusals() {
        assertTrue(Refusals.isCommandRefusal("没有权限"));
        assertTrue(Refusals.isCommandRefusal("组已存在: g1"));
    }

    @Test
    @DisplayName("普通聊天不能被误伤")
    void ignoresChat() {
        assertFalse(Refusals.isCommandRefusal("今天失败了，不能上线"));
    }

    @Test
    @DisplayName("空白输入不算拒绝")
    void blank() {
        assertFalse(Refusals.isCommandRefusal("  "));
    }

    @Test
    @DisplayName("超长文本不算拒绝（防止把整段聊天日志当命令回包）")
    void tooLong() {
        assertFalse(Refusals.isCommandRefusal("没有权限" + "x".repeat(300)));
    }
}
