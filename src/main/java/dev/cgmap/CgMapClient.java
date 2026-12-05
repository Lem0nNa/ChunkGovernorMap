package dev.cgmap;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 客户端入口：只做三件事——注册按键、驱动发包队列、监听服务端聊天。
 *
 * <p>没有 mixin，全部依赖 Fabric API 的稳定事件，这是"容易移植到其他版本"的前提：
 * 版本升级时通常只需要改 {@link Cg}（命令）和 {@link ChunkMapScreen}（GUI API）。
 */
public final class CgMapClient implements ClientModInitializer {
    public static final String MOD_ID = "cgmap";
    public static final Logger LOGGER = LoggerFactory.getLogger("cgmap");

    private static KeyMapping openMapKey;
    private static int selftestTicks = -1;
    private static ChunkMapScreen lastScreen;
    /** -Dcgmap.selftest.write=true 时额外跑一遍"写操作"链路：新建组 → fillat → 校验 → 清理。 */
    private static final boolean WRITE_TEST = Boolean.getBoolean("cgmap.selftest.write");
    /** -Dcgmap.selftest.fill=N 时额外跑一遍"大批量框选"：以 N×N 选区加入新组，验证拆批与回执。 */
    private static final int FILL_TEST = Integer.getInteger("cgmap.selftest.fill", 0);
    private static String writeGroup;
    private static boolean keyLogged;
    private static boolean selftestOpened;
    private static String lastBinding = "";
    private static boolean bindingLoaded;
    /** 收到过多少条 /cg list json（1 秒通道）—— 只用于日志取证。 */
    private static int jsonSeen;
    /** 被"静默显示"拦掉、但已经解析过的数据行条数（诊断用，200 条记一次）。 */
    private static int hidden;

    @Override
    public void onInitializeClient() {
        MapPreferences.load();
        KeyMapping.Category category = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath(MOD_ID, "main"));
        openMapKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.cgmap.open", InputConstants.Type.KEYSYM, Keys.M, category));

        ClientTickEvents.END_CLIENT_TICK.register(CgMapClient::onEndTick);

        // 客户端一收到区块就插队采样：这是"实时加载身边一圈"的关键，
        // 光靠每 tick 的环扫描，走到新地形时要等一圈才轮得到。
        ClientChunkEvents.CHUNK_LOAD.register((world, chunk) ->
                MapStore.onChunkLoad(world, chunk.getPos().x, chunk.getPos().z));
        ClientChunkEvents.CHUNK_UNLOAD.register((world, chunk) ->
                MapStore.onChunkUnload(world, chunk.getPos().x, chunk.getPos().z));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (client.screen instanceof ChunkMapScreen map) {
                map.saveView();
            }
            MapStore.stop();
            MapPreferences.close();
        });
        ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            @Override
            public Identifier getFabricId() {
                return Identifier.fromNamespaceAndPath(MOD_ID, "terrain_colors");
            }

            @Override
            public void onResourceManagerReload(ResourceManager manager) {
                Minecraft.getInstance().execute(MapStore::resourcesReloaded);
            }
        });

        // 高频机器的行（/cg list json）不该占用聊天栏：每秒一行 JSON 会把玩家自己的
        // 聊天顶到看不见。这里在"是否允许显示"这一层拦掉，解析照旧在 GAME 回调里做。
        ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> {
            if (overlay || message == null) {
                return true;
            }
            try {
                String stripped = net.minecraft.ChatFormatting.stripFormatting(message.getString());
                // stripFormatting 没有 @Nonnull 保证：返回 null 时 strip() 会 NPE，
                // 而这个回调在聊天线程里，一炸就是整条消息链断掉。
                String plain = stripped == null ? "" : stripped.strip();
                if (plain.startsWith("{") && plain.contains("\"groups\"")) {
                    // 顺序不确定（ALLOW 可能早于 GAME），这里先解析一遍，幂等
                    ChatParser.onGameMessage(message);
                    jsonSeen++;
                    // 每 20 条（约 20 秒）留一行证据：既能确认 1 秒通道活着，
                    // 又不会把日志刷满。"MS/TP 卡住不动"这类问题第一个要查的就是它。
                    if (jsonSeen == 1 || jsonSeen % 20 == 0) {
                        LOGGER.info("[cgmap] json 通道 #{} mspt={} total={} groups={}",
                                jsonSeen, CostData.serverMspt(), CostData.totalMs(), CgMirror.names().size());
                    }
                    return false;
                }
                // 静默显示：面板/列表/回执这些"数据行"不进聊天栏，但照旧喂给解析器，
                // 所以地图数据一个不少，聊天栏也不再被顶满。开关在地图侧栏的「静」按钮。
                if (ChatFilter.hiding() && ChatFilter.isNoise(plain)) {
                    receiveTeamWorkspace(message);
                    ChatParser.onGameMessage(message);
                    hidden++;
                    if (hidden == 1 || hidden % 200 == 0) {
                        LOGGER.info("[cgmap] 静默显示已拦掉 {} 条 CG 数据行（解析照旧）", hidden);
                    }
                    return false;
                }
            } catch (Throwable ignored) {
            }
            return true;
        });

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) {
                // 管理界面 / 我的界面的服务端输出（只在自己刚发过命令的 6 秒窗口里收）
                AdminScreen.onGameMessage(message);
                TeamScreen.onGameMessage(message);
                receiveTeamWorkspace(message);
                ChatParser.onGameMessage(message);
            }
        });

        LOGGER.info("[cgmap] client init done (server-authoritative)");
    }

    /**
     * 按键绑定自己存一份。
     *
     * <p>为什么不只靠 options.txt：Fabric 的按键注册晚于 {@code Options.load()}，
     * 26.3 里的实际表现是"玩家改了键，下次启动又变回默认"——load 时这个 mapping 还不在表里，
     * save 时又按当前值写回，把玩家改的那行覆盖掉。所以把绑定记在 {@code config/cgmap/key.txt}：
     * 每帧比对一次、变了就写，启动第一帧读回来。改键能记住，也仍然可以用"选项→控制"改。
     */
    private static java.nio.file.Path keyFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("cgmap").resolve("key.txt");
    }

    private static void applyStoredBinding() {
        if (openMapKey == null) {
            return;
        }
        java.nio.file.Path file = keyFile();
        if (!java.nio.file.Files.isRegularFile(file)) {
            return;
        }
        try {
            String name = java.nio.file.Files.readString(file, java.nio.charset.StandardCharsets.UTF_8).trim();
            InputConstants.Key key = InputConstants.getKey(name);
            if (key != null) {
                openMapKey.setKey(key);
            }
        } catch (Throwable t) {
            LOGGER.warn("[cgmap] 读按键绑定失败（用默认 M）: {}", t.toString());
        }
    }

    private static void persistBinding() {
        if (openMapKey == null) {
            return;
        }
        String now = openMapKey.saveString();
        if (now.equals(lastBinding)) {
            return;
        }
        lastBinding = now;
        try {
            java.nio.file.Path file = keyFile();
            java.nio.file.Path parent = file.getParent();
            if (parent != null) {
                java.nio.file.Files.createDirectories(parent);
            }
            java.nio.file.Files.writeString(file, now, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Throwable t) {
            LOGGER.warn("[cgmap] 写按键绑定失败: {}", t.toString());
        }
    }

    /**
     * 开屏之后（资源重载可能重建按键映射）把真实绑定打进日志。
     * 玩家反馈"按键没反应"时，第一件事就是确认这里是不是 key.keyboard.m。
     */
    private static void logKeyMapping(Minecraft client) {
        if (openMapKey == null) {
            return;
        }
        String bound = openMapKey.saveString();
        if ("key.keyboard.unknown".equals(bound)) {
            LOGGER.warn("[cgmap] 开图键未绑定：请到 选项→控制→ChunkGovernor Map 里设一个键");
        } else {
            LOGGER.info("[cgmap] open-map key = {}", bound);
        }
    }

    public static void onTerrainBlockChanged(ClientLevel level, BlockPos position) {
        MapStore.onBlockChange(level, position);
    }

    public static void onTerrainBiomesChanged(ClientLevel level, int x, int z) {
        MapStore.onBiomesChanged(level, x, z);
    }

    public static void onTerrainLightChanged(ClientLevel level, net.minecraft.core.SectionPos section) {
        MapStore.onLightChanged(level, section);
    }

    private static void onEndTick(Minecraft client) {
        WorkspaceUi.updateScale(client);
        CgMirror.checkWorld();
        Cmd.tick();
        MapStore.tick(client.level);
        MapPreferences.tick();
        if (!bindingLoaded) {
            // 先读回玩家上次的绑定，再开始"变了就写"，否则第一帧就把存的值覆盖成默认值
            bindingLoaded = true;
            applyStoredBinding();
        }
        persistBinding();
        if (!keyLogged && client.player != null) {
            // 第一次进世界（Options 已加载、按键映射已定型）时打一次真实绑定
            keyLogged = true;
            logKeyMapping(client);
        }
        while (openMapKey != null && openMapKey.consumeClick()) {
            openMap(client);
        }
        runSelftest(client);
    }

    private static void receiveTeamWorkspace(net.minecraft.network.chat.Component message) {
        if (Minecraft.getInstance().screen instanceof TeamWorkspaceScreen team) {
            team.receive(message);
        }
    }

    /**
     * 打开地图。只有在"真的在玩"（当前没有别的 Screen）时才开，
     * 避免顶掉容器、聊天或其它模组的界面。
     *
     * <p>26.3 把 Screen 从 {@code Minecraft} 挪到了 {@code Minecraft.gui}：
     * 判空要用 {@code client.screen}，**不能**用 {@code mouseHandler.isMouseGrabbed()}
     * ——后者在 26.3 里表示"光标被锁定在窗口内"，无边框/失焦/脚本启动时恒为 false，
     * 会让按键永远打不开界面（1.0.0 的第一个 bug）。
     *
     * <p>返回真正打开的 Screen，没开则返回 {@code null}。
     */
    public static ChunkMapScreen openMap(Minecraft client) {
        if (client == null || client.player == null || client.level == null) {
            return null;
        }
        if (client.gui != null && client.screen != null) {
            return null;
        }
        lastScreen = new ChunkMapScreen();
        client.setScreenAndShow(lastScreen);
        return lastScreen;
    }

    /**
     * 冒烟自测：{@code -Dcgmap.selftest=true} 时自动开地图 → 发一次同步 → 截图 → 写日志 → 退出。
     * 只用于构建流水线验证"能开、能画、能解析、不崩"，对正常玩家没有任何影响。
     */
    private static void runSelftest(Minecraft client) {
        if (!Boolean.getBoolean("cgmap.selftest")) {
            return;
        }
        if (client.level == null || client.player == null) {
            return;
        }
        if (selftestTicks < 0) {
            selftestTicks = 0;
            return;
        }
        selftestTicks++;
        if (!selftestOpened) {
            // 等真正的"进入世界、没有别的界面"那一刻，再走玩家真实路径 openMap()
            if (client.gui != null && client.screen != null) {
                if (selftestTicks > 400) {
                    LOGGER.error("[cgmap][selftest] 界面一直没关（gui.screen != null），放弃");
                    client.stop();
                }
                return;
            }
            logKeyMapping(client);
            LOGGER.info("[cgmap][selftest] world ready at {}, mouseGrabbed={}",
                    client.player.blockPosition(), client.mouseHandler.isMouseGrabbed());
            if (openMap(client) == null) {
                LOGGER.warn("[cgmap][selftest] openMap() bailed, falling back to direct show");
                lastScreen = new ChunkMapScreen();
                client.setScreenAndShow(lastScreen);
            }
            String pan = System.getProperty("cgmap.selftest.pan");
            if (pan != null && lastScreen != null) {
                String[] parts = pan.split(",");
                try {
                    lastScreen.debugCenter(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()));
                    LOGGER.info("[cgmap][selftest] view centered at chunk {},{}", parts[0], parts[1]);
                } catch (Throwable t) {
                    LOGGER.warn("[cgmap][selftest] bad pan '{}'", pan);
                }
            }
            selftestOpened = true;
            selftestTicks = 0;
            return;
        }
        switch (selftestTicks) {
            case 10 -> Cmd.queue(Cg.list());
            case 18 -> Cmd.queue(Cg.cost());
            case 22 -> {
                if (lastScreen != null) {
                    String z = System.getProperty("cgmap.selftest.zoom");
                    if (z != null) {
                        lastScreen.debugZoom(Double.parseDouble(z));
                        LOGGER.info("[cgmap][selftest] zoom set to {}", z);
                    }
                }
            }
            case 28 -> {
                if (lastScreen != null && Boolean.getBoolean("cgmap.selftest.naming")) {
                    lastScreen.debugNaming();
                    LOGGER.info("[cgmap][selftest] naming overlay opened");
                }
            }
            case 20 -> {
                if (lastScreen != null && Boolean.getBoolean("cgmap.selftest.adv")) {
                    lastScreen.debugAdv();
                    LOGGER.info("[cgmap][selftest] adv panel opened");
                }
            }
            case 21 -> {
                if (lastScreen != null && Boolean.getBoolean("cgmap.selftest.ctx")) {
                    lastScreen.debugCtx();
                    LOGGER.info("[cgmap][selftest] ctx menu opened: {}", lastScreen.debugModalState());
                }
            }
            case 26 -> {
                if (lastScreen != null && Boolean.getBoolean("cgmap.selftest.hover")) {
                    lastScreen.debugHoverGroup();
                    LOGGER.info("[cgmap][selftest] cursor forced onto group row");
                }
            }
            case 32 -> {
                if (lastScreen != null && Boolean.getBoolean("cgmap.selftest.sel")) {
                    lastScreen.debugSelect(24);
                    LOGGER.info("[cgmap][selftest] sel {}", lastScreen.debugSelection());
                }
            }
            case 33 -> {
                if (lastScreen != null && Boolean.getBoolean("cgmap.selftest.me")) {
                    TeamScreen.open(lastScreen);
                    LOGGER.info("[cgmap][selftest] me open=true");
                } else if (lastScreen != null && Boolean.getBoolean("cgmap.selftest.admin")) {
                    boolean ok = AdminScreen.open(lastScreen);
                    LOGGER.info("[cgmap][selftest] admin open={} allowed={}", ok, Op.allowed());
                    int wantTab = Integer.getInteger("cgmap.selftest.adminTab", -1);
                    if (ok && wantTab >= 0
                            && client.gui != null && client.screen instanceof AdminScreen as) {
                        as.debugTab(wantTab);
                        LOGGER.info("[cgmap][selftest] admin tab={}", wantTab);
                    }
                }
            }
            case 34 -> {
                // 可选层默认关；只有显式 -Dcgmap.selftest.cost=true 才在截图里叠上去
                if (lastScreen != null && Boolean.getBoolean("cgmap.selftest.cost")) {                    lastScreen.debugShowCost();
                }
            }
            case 46 -> LOGGER.info("[cgmap][selftest] cost hasData={} mspt={} total={} max={} groups={}",
                    CostData.hasData(), CostData.serverMspt(), CostData.totalMs(), CostData.maxMs(),
                    CostData.ranked().size());
            case 38 -> {
                // 验证"点一格 = 切到这一格所属的组"：直接走 mouseReleased 的那条分支，
                // 日志里能看到点选前后的当前组，以及这一格到底有没有归属数据。
                String pick = System.getProperty("cgmap.selftest.pick");
                LOGGER.info("[cgmap][selftest] pick prop = {}", pick);
                if (lastScreen != null && pick != null) {
                    String[] p = pick.split("[:,]");
                    try {
                        int pcx = Integer.parseInt(p[0].trim());
                        int pcz = Integer.parseInt(p[1].trim());
                        String before = CgMirror.focused();
                        lastScreen.debugPick(pcx, pcz);
                        LOGGER.info("[cgmap][selftest] pick {},{} owner={} focus {} -> {}",
                                pcx, pcz, CgMirror.ownerOf(pcx, pcz), before, CgMirror.focused());
                    } catch (Throwable t) {
                        LOGGER.warn("[cgmap][selftest] bad pick '{}'", pick);
                    }
                }
            }
            case 14 -> {
                // 点选切组要先有"哪一格归哪个组"的数据；这条自测开关用来补上那个前置条件
                String chunksOf = System.getProperty("cgmap.selftest.chunks");
                if (chunksOf != null && !chunksOf.isBlank()) {
                    LOGGER.info("[cgmap][selftest] ask chunk list of {}", chunksOf);
                    Cmd.queue(Cg.chunksOf(chunksOf.strip()));
                }
            }
            case 51 -> {
                // 幽灵格复现用：先让外部把服务端数据改掉（线程在这里停住），再强制重跑一次同步，
                // 看镜像是"只增不减"还是"以 dump 为准收敛"。
                long pause = Long.getLong("cgmap.selftest.pause", 0L);
                if (pause > 0) {
                    LOGGER.info("[cgmap][selftest] pause {}ms（等外部改动服务端）", pause);
                    try {
                        Thread.sleep(pause);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }
                if (lastScreen != null && Boolean.getBoolean("cgmap.selftest.resync")) {
                    lastScreen.debugSync();
                    LOGGER.info("[cgmap][selftest] resync requested, ghost probe 24,24 owner={}",
                            CgMirror.ownerOf(24, 24));
                }
            }
            case 59 -> LOGGER.info("[cgmap][selftest] ghost probe 24,24 owner={} pending={} groups={}",
                    CgMirror.ownerOf(24, 24), CgMirror.pendingPages(), CgMirror.names().size());
            case 16 -> {
                if (WRITE_TEST || FILL_TEST > 0) {
                    writeGroup = CgMirror.predictNewName();
                    LOGGER.info("[cgmap][selftest] write: create group (expect {})", writeGroup);
                    Cmd.queue(Cg.newGroup());
                }
            }
            case 24 -> {
                if (WRITE_TEST && writeGroup != null) {
                    int cx = client.player.chunkPosition().x;
                    int cz = client.player.chunkPosition().z;
                    // 选一段"没被别的组占"的 2x2，避开测试服 2.8ms 的队伍配额
                    LOGGER.info("[cgmap][selftest] write: fillat {} 2x2 at {}+4,{}+4", writeGroup, cx, cz);
                    Cmd.queue(Cg.fillAt(writeGroup, cx + 4, cz + 4, cx + 5, cz + 5));
                    Cmd.queue(Cg.panel(writeGroup));
                }
            }
            case 25 -> {
                if (FILL_TEST > 0 && writeGroup != null && lastScreen != null) {
                    // 大批量框选：真实路径（submitFill 拆批 + 乐观记账）
                    lastScreen.debugFill(FILL_TEST, writeGroup);
                    LOGGER.info("[cgmap][selftest] fill: {} {} → {}",
                            FILL_TEST + "x" + FILL_TEST, lastScreen.debugSelection(), writeGroup);
                }
            }
            case 60 -> {
                if (FILL_TEST > 0) {
                    CgMirror.Group g = CgMirror.group(writeGroup);
                    LOGGER.info("[cgmap][selftest] fill ASSERT group={} count={} expect={} known={} pending={} msg={}",
                            writeGroup, g == null ? -1 : g.chunkCount, FILL_TEST * FILL_TEST,
                            g == null ? -1 : g.chunks.size(), CgMirror.pendingFills(),
                            CgMirror.lastServerMsg());
                }
                LOGGER.info("[cgmap][selftest] map@60 {}", MapStore.debugStats());
            }
            case 96 -> {
                if (FILL_TEST > 0 && writeGroup != null) {
                    Cmd.queue(Cg.delete(writeGroup));
                    LOGGER.info("[cgmap][selftest] fill cleanup {}", writeGroup);
                }
            }
            case 30 -> {
                String group = CgMirror.focusedOrFirst();
                if (group != null) {
                    Cmd.queue(Cg.panel(group));
                }
            }
            case 12 -> {
                if (lastScreen != null) {
                    LOGGER.info("[cgmap][selftest] geometry {}", lastScreen.debugGeometry());
                }
            }
            case 40 -> {
                if (WRITE_TEST) {
                    Cmd.queue(Cg.list());
                }
            }
            case 41 -> {
                String tp = System.getProperty("cgmap.selftest.tp");
                // runSelftest 开头已经挡过 player == null，这里不必再判
                if (tp != null && !tp.isBlank()) {
                    // 传坐标就 tp 到坐标（复现用户基地那片地形）；传 true 仍用原来那片空地
                    // 坐标写 100,45,-120（逗号分隔）：JVM 参数按空格切，这里不能再出现空格
                    Cmd.queue("tp @s " + ("true".equals(tp) ? "3000 100 3000" : tp.replace(',', ' ')));
                }
                String dim = System.getProperty("cgmap.selftest.dim");
                if (dim != null && !dim.isBlank()) {
                    // 切维度：验证"地狱不再只显示顶层基岩"——地狱默认该是"顶岩下"视图
                    String id = dim.contains(":") ? dim : "minecraft:" + dim;
                    Cmd.now("execute in " + id + " run tp @s 0 70 0");
                    LOGGER.info("[cgmap][selftest] dim: execute in {} run tp @s 0 70 0", id);
                }
                String layer = System.getProperty("cgmap.selftest.layer");
                if (layer != null && lastScreen != null) {
                    // 走真实的按钮路径切图层（地狱里 "mode" 会在 顶岩下 ↔ 切片 之间翻）
                    lastScreen.debugLayer(layer);
                    LOGGER.info("[cgmap][selftest] layer {} → {}", layer, lastScreen.debugView());
                }
            }
            case 43, 47 -> {
                if (lastScreen != null) {
                    LOGGER.info("[cgmap][selftest] view@{} {}", selftestTicks, lastScreen.debugView());
                } else if (System.getProperty("cgmap.selftest.reopen") != null) {
                    // 跨维度传送会把原版界面顶掉（客户端会关屏），这里重新走一遍玩家真实路径，
                    // 好在截图里看清"到了地狱之后地图长什么样"。
                    ChunkMapScreen again = openMap(client);
                    if (again != null) {
                        lastScreen = again;
                        LOGGER.info("[cgmap][selftest] view@{} (reopen) {}", selftestTicks,
                                lastScreen.debugView());
                    }
                }
            }
            case 45 -> {
                // 右键"查此区块占用"＝同一路径：发 /cg cost chunk，回执应进 ServerAnswer 面板
                // player 在这一段之前已被解引用（进世界才有 selftest），这里不必再判空
                if (Boolean.getBoolean("cgmap.selftest.occ") && lastScreen != null) {
                    lastScreen.debugQueryOccupied();
                    LOGGER.info("[cgmap][selftest] occ: 发送 /cg cost chunk {}", client.player.chunkPosition());
                }
            }
            case 55 -> {
                if (Boolean.getBoolean("cgmap.selftest.occ") && lastScreen != null) {
                    LOGGER.info("[cgmap][selftest] occ ANSWER {}", lastScreen.debugAnswer());
                }
            }
            case 42, 44, 48, 52, 56 -> {
                if (Boolean.getBoolean("cgmap.selftest.map")) {
                    LOGGER.info("[cgmap][selftest] map@{} {} color@player={}", selftestTicks,
                            MapStore.debugStats(),
                            Integer.toHexString(MapStore.colorAt(client.player.blockPosition().getX(),
                                    client.player.blockPosition().getZ())));
                    LOGGER.info("[cgmap][selftest] map@{} {}", selftestTicks, MapStore.debugArea(2));
                }
            }
            case 50 -> {
                if (WRITE_TEST) {
                    CgMirror.Group g = CgMirror.group(writeGroup);
                    int cx = client.player.chunkPosition().x + 4;
                    int cz = client.player.chunkPosition().z + 4;
                    LOGGER.info("[cgmap][selftest] write ASSERT group={} exists={} chunks={} expect=4 ownerAt={} expectOwner={}",
                            writeGroup, g != null, g == null ? -1 : g.chunkCount, CgMirror.ownerOf(cx, cz), writeGroup);
                }
            }
            case 330 -> {
                // 环境里随时可能飞进来一个 Esc（真实键盘/窗口焦点），管理界面会被关掉。
                // 截图前重新拉起来一次，保证截到的是要验的那一页。
                if (lastScreen != null && Boolean.getBoolean("cgmap.selftest.admin")) {
                    int wantTab = Integer.getInteger("cgmap.selftest.adminTab", -1);
                    if (AdminScreen.open(lastScreen) && wantTab >= 0
                            && client.gui != null && client.screen instanceof AdminScreen as) {
                        as.debugTab(wantTab);
                        LOGGER.info("[cgmap][selftest] admin reopened for screenshot tab={}", wantTab);
                    }
                }
                if (lastScreen != null) {
                    LOGGER.info("[cgmap][selftest] before screenshot: {}", lastScreen.debugAdvState());
                }
            }
            case 340 -> {
                // 先取一次聚焦组：原来三次调用 CgMirror.group(...)，日志行也因此超长
                var focusedGroup = CgMirror.group(CgMirror.focused());
                LOGGER.info("[cgmap][selftest] screenOpen={} groups={} focused={} label={}"
                                + " chunks={} owned={} synced={} pending={} cache={}",
                        !client.mouseHandler.isMouseGrabbed(),
                        CgMirror.groups().size(),
                        CgMirror.focused(),
                        focusedGroup == null ? "-" : focusedGroup.label,
                        focusedGroup == null ? -1 : focusedGroup.chunkCount,
                        CgMirror.ownerOf(client.player.chunkPosition().x,
                                client.player.chunkPosition().z),
                        CgMirror.lastSyncMillis() > 0,
                        Cmd.pending(), MapStore.regionCount());
                LOGGER.info("[cgmap][selftest] map {} color@player={} live={} vd={}", MapStore.debugStats(),
                        Integer.toHexString(MapStore.colorAt(client.player.blockPosition().getX(), client.player.blockPosition().getZ())),
                        MapStore.isLive(client.player.blockPosition().getX(), client.player.blockPosition().getZ()),
                        client.options.renderDistance().get());
                try {
                    net.minecraft.client.Screenshot.grab(client.gameDirectory, "cgmap-selftest.png",
                            client.getMainRenderTarget(), 1,
                            component -> LOGGER.info("[cgmap][selftest] screenshot saved: {}", component.getString()));
                } catch (Throwable t) {
                    LOGGER.warn("[cgmap][selftest] screenshot failed", t);
                }
            }
            case 140 -> {
                if (WRITE_TEST && writeGroup != null) {
                    LOGGER.info("[cgmap][selftest] write: cleanup {}", writeGroup);
                    Cmd.queue(Cg.delete(writeGroup));
                }
            }
            case 146 -> {
                if (WRITE_TEST) {
                    Cmd.queue(Cg.list());
                }
            }
            case 152 -> {
                if (WRITE_TEST) {
                    LOGGER.info("[cgmap][selftest] write CLEANUP group={} stillThere={}",
                            writeGroup, CgMirror.group(writeGroup) != null);
                }
            }
            case 350 -> {
                // 方向键平移：连按三下右、一下上，日志里看 center 有没有真的动、follow 有没有退出
                if (lastScreen != null && Boolean.getBoolean("cgmap.selftest.nudge")) {
                    lastScreen.debugNudge(16.0, 0);
                    lastScreen.debugNudge(16.0, 0);
                    lastScreen.debugNudge(16.0, 0);
                    lastScreen.debugNudge(0, -16.0);
                }
            }
            case 358 -> {
                // ESC 落盘：走真实的 keyPressed(ESC) → onClose()，看脏区域有没有被刷下去
                if (lastScreen != null && Boolean.getBoolean("cgmap.selftest.esc")) {
                    lastScreen.debugEscClose();
                }
            }
            case 380 -> {
                LOGGER.info("[cgmap][selftest] PASS");
                client.stop();
            }
            default -> {
            }
        }
    }
}
