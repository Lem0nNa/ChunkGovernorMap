package dev.cgmap;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 聊天栏"静默显示"开关。
 *
 * <p>要解决的问题：用客户端时，服务端那些 {@code ===== 组面板 =====}、{@code === 本维度组 ===}、
 * 守护提示 {@code [cg] ...} 本来只是给 cgmap 解析用的数据，却全都会在聊天栏里滚一遍，
 * 玩家的聊天被顶到看不见。
 *
 * <p>做法：在 {@code ClientReceiveMessageEvents.ALLOW_GAME} 这一层拦掉"显示"，但**照旧把消息喂给解析器**。
 * 所以地图/面板数据一个不少，聊天栏干净。
 *
 * <p>默认开（"用客户端就不刷屏"）。想看到服务端原文时，点地图左侧栏的「静」按钮即关，
 * 状态记在 {@code config/cgmap/quiet.txt}，重启后仍生效。
 *
 * <p>注意分工：服务端的 {@code /cg quiet} 关的是"主动推送"（守护/紧急/配额），
 * 这里的开关关的是"客户端自己的聊天显示"。两个开关互不替代，一起用才是彻底安静。
 */
public final class ChatFilter {
    private ChatFilter() {
    }

    /** 默认开：装了客户端就别让数据行刷聊天栏。 */
    private static boolean hideNoise = true;
    private static boolean loaded;

    public static boolean hiding() {
        ensureLoaded();
        return hideNoise;
    }

    public static void toggle() {
        ensureLoaded();
        hideNoise = !hideNoise;
        save();
    }

    /** 这条消息是不是"只有解析价值、没有人看价值"的 CG 数据行。 */
    public static boolean isNoise(String plain) {
        if (plain == null) {
            return false;
        }
        String s = plain.strip();
        if (s.isEmpty()) {
            return false;
        }
        // 面板（多行一块发）：首行一定带 ===== 分隔
        if (s.contains("=====")) {
            return true;
        }
        // 组列表 / 组区块表
        if (s.startsWith("=== 本维度组") || s.startsWith("=== 组 ")) {
            return true;
        }
        // 守护 / 紧急 / 配额 / MSPT 这类主动推送
        if (s.startsWith("[cg]")) {
            return true;
        }
        // 单行回执（客户端自己会解析成状态，不需要再滚一遍）
        return s.startsWith("paused ") || s.startsWith("resumed ")
                || s.startsWith("unloaded ") || s.startsWith("group ")
                || s.startsWith("speed ") || s.startsWith("added ")
                || s.startsWith("no such group") || s.startsWith("这个组属于队伍")
                || s.startsWith("超出队伍配额") || s.startsWith("区块上限");
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("cgmap").resolve("quiet.txt");
    }

    private static void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        try {
            Path f = file();
            if (Files.isRegularFile(f)) {
                String v = Files.readString(f, StandardCharsets.UTF_8).strip();
                hideNoise = !v.equalsIgnoreCase("off");
            }
        } catch (IOException | RuntimeException ignored) {
            // 读不到就用默认（开）
        }
    }

    private static void save() {
        try {
            Path f = file();
            Path dir = f.getParent();
            if (dir != null) {
                Files.createDirectories(dir);
            }
            Files.writeString(f, hideNoise ? "on" : "off", StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException ignored) {
            // 存不下只影响下次启动，不影响本次
        }
    }
}
