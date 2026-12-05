package dev.cgmap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 静默显示的白名单/黑名单。
 *
 * <p>这个开关直接决定"玩家还能不能正常聊天"，所以判错的代价很高：
 * 把别人的聊天当成数据行藏掉，玩家会以为聊天坏了。因此这里把两类样本都钉住。
 */
class ChatFilterTest {

    @Test
    @DisplayName("面板/列表/回执这类数据行要藏")
    void hidesCgDataLines() {
        assertTrue(ChatFilter.isNoise("===== 23123 [原版] overworld 175% 4 区块 ====="));
        assertTrue(ChatFilter.isNoise("=== 本维度组 (overworld) ==="));
        assertTrue(ChatFilter.isNoise("=== 组 23123 的区块（4）==="));
        assertTrue(ChatFilter.isNoise("[cg] 队伍 t 超出配额：1.00 / 0.10ms，已把 g1 已暂停"));
        assertTrue(ChatFilter.isNoise("paused 23123"));
        assertTrue(ChatFilter.isNoise("group 23123 is now NORMAL"));
        assertTrue(ChatFilter.isNoise("speed 23123 = 175%"));
        assertTrue(ChatFilter.isNoise("added 441 chunk(s)"));
    }

    @Test
    @DisplayName("玩家聊天/普通系统提示一律放行")
    void keepsHumanChat() {
        assertFalse(ChatFilter.isNoise("<Steve> 有人吗"));
        assertFalse(ChatFilter.isNoise("Steve joined the game"));
        assertFalse(ChatFilter.isNoise(""));
        assertFalse(ChatFilter.isNoise(null));
        // 只是恰好带 "group" 三个字母，但不是回执句式
        assertFalse(ChatFilter.isNoise("my group is big"));
    }

    @Test
    @DisplayName("前后空白不影响判定")
    void trimsBeforeMatch() {
        assertTrue(ChatFilter.isNoise("   paused 23123   "));
        assertFalse(ChatFilter.isNoise("   hello   "));
    }
}
