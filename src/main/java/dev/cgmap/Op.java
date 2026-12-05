package dev.cgmap;

import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;

/**
 * OP 能力判定（只用于"界面上要不要显示管理入口"，真正的权限始终在服务端）。
 *
 * <p>26.3 的服务端在发 {@code ClientboundCommandsPacket} 时会按 {@code requires(...)}
 * 过滤命令树，所以"客户端命令树里有没有 {@code /cg admin} 这个节点"就是玩家有没有
 * 权限等级 ≥2 的可靠信号（{@code /cg admin} 在服务端挂了 {@code requires(isOp)}）。
 *
 * <p>另外留了一个运行期兜底：某些代理/权限插件不会过滤命令树，玩家能点但服务端回
 * "未知命令 / 没有权限"，这时把 {@link #denied} 置起来，直到重连前不再显示入口。
 */
public final class Op {
    private static boolean denied;

    private Op() {
    }

    static boolean hasCgCommands() {
        Minecraft client = Minecraft.getInstance();
        ClientPacketListener connection = client == null ? null : client.getConnection();
        return connection != null && connection.getCommands().getRoot().getChild(Cg.ROOT) != null;
    }

    /** 当前玩家能不能打开管理界面。 */
    public static boolean allowed() {
        if (denied) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            return false;
        }
        ClientPacketListener conn = mc.getConnection();
        if (conn == null) {
            return false;
        }
        try {
            CommandNode<?> root = conn.getCommands().getRoot();
            CommandNode<?> cg = root.getChild(Cg.ROOT);
            // 服务端把 admin 节点过滤掉了 = 没有权限
            return cg != null && cg.getChild("admin") != null;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void markDenied() {
        denied = true;
    }

    public static void reset() {
        denied = false;
    }

    /** 服务端拒绝的几种说法（未知命令 / 无权限）。 */
    public static boolean looksLikeDenial(String plain) {
        if (plain == null) {
            return false;
        }
        return plain.contains("未知或不完整")
                || plain.contains("Unknown or incomplete")
                || plain.contains("没有权限")
                || plain.contains("权限不足")
                || plain.contains("You do not have permission")
                || plain.contains("do not have permission");
    }
}
