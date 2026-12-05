package dev.cgmap;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkspaceCommandTest {
    @Test
    void compactLayoutNeverReservesHorizontalSpaceForDrawers() {
        var inspect = WorkspaceGeometry.resolve(427, 240, 52, 16, true, false);
        var journal = WorkspaceGeometry.resolve(427, 240, 52, 16, false, true);
        assertTrue(inspect.compact());
        assertEquals(427, inspect.mapWidth());
        assertEquals(427, journal.mapWidth());
        assertTrue(inspect.inspectorY() > 52);
        assertTrue(journal.mapHeight() >= 90);
        var desktop = WorkspaceGeometry.resolve(854, 480, 52, 16, true, true);
        assertFalse(desktop.compact());
        assertEquals(854, desktop.mapWidth() + desktop.inspectorWidth());
    }

    @Test
    void viewportUsesFloorDivisionAcrossTheOrigin() {
        var viewport = new MapViewport(0, 0, 40, 40, 0, 0, 1);
        assertEquals(-1, viewport.chunkX(19.99));
        assertEquals(-1, viewport.chunkX(4));
        assertEquals(-2, viewport.chunkX(3.99));
        assertEquals(0, viewport.chunkZ(20));
    }

    @Test
    void maximumRectangleIsOneCommand() {
        var plan = RectCommandPlan.create(RectCommandPlan.Operation.ADD, "g1", 63, 62, 0, -1);

        assertEquals(4096, plan.area());
        assertEquals(1, plan.parts().size());
        assertEquals(Cg.fillAt("g1", 0, -1, 63, 62), plan.parts().getFirst().command());
    }

    @Test
    void rectangleSplitsEvenWhenBothDimensionsExceedTheChosenBatchSide() {
        var plan = RectCommandPlan.create(RectCommandPlan.Operation.XOR, "g1", -1, -2, -4100, 1);
        Set<Long> positions = new HashSet<>();
        for (var part : plan.parts()) {
            assertTrue((part.x2() - part.x1() + 1) * (part.z2() - part.z1() + 1) <= 4096);
            for (int z = part.z1(); z <= part.z2(); z++) {
                for (int x = part.x1(); x <= part.x2(); x++) {
                    assertTrue(positions.add((long) x << 32 | z & 0xffffffffL));
                }
            }
        }
        assertEquals(plan.area(), positions.size());
        assertEquals(16400, positions.size());
    }

    @Test
    void journalDoesNotAssignReplyToAnotherDimensionOrAmbiguousRequest() {
        var journal = new CommandJournal();
        String command = Cg.costChunk(-4, 0);
        String title = "=== 占用 · 区块 [-4,0] · overworld · 成本 ===";
        journal.sent(command, "minecraft:overworld", 100);
        journal.answer(title, "minecraft:the_nether", 110);
        assertEquals("", journal.snapshot().getFirst().command());

        journal.sent(command, "minecraft:overworld", 120);
        journal.answer(title, "minecraft:overworld", 140);
        assertEquals("", journal.snapshot().getFirst().command());

        journal.clear();
        journal.sent(command, "minecraft:overworld", 200);
        journal.answer(title, "minecraft:overworld", 240);
        assertEquals(1, journal.snapshot().size());
        assertFalse(journal.snapshot().getFirst().reply().isBlank());
    }

    @Test
    void aRunningPausedGroupKeepsItsConfiguredMode() throws ReflectiveOperationException {
        var dimension = CgMirror.class.getDeclaredField("dimension");
        dimension.setAccessible(true);
        CgMirror.clearAll();
        try {
            dimension.set(null, "minecraft:overworld");
            var group = com.google.gson.JsonParser.parseString("""
                    {"dim":"minecraft:overworld","state":"PAUSED","label":"运行","speed":0,"budget":0}
                    """).getAsJsonObject();
            CgMirror.applyGroupSnapshot(group, "factory");
            var current = CgMirror.group("factory");
            assertEquals("暂停", current.modeText());
            assertEquals("运行", current.runtimeText());
            assertTrue(current.speedKnown);
            assertEquals(0, current.speedPercent);

            group.addProperty("label", "暂停·冻结");
            CgMirror.applyGroupSnapshot(group, "factory");
            assertEquals("暂停", current.modeText());
            assertEquals("冻结", current.runtimeText());

            CgMirror.ackState("factory", "NORMAL");
            assertEquals("原版", current.modeText());
            assertEquals("冻结", current.runtimeText());
        } finally {
            CgMirror.clearAll();
        }
    }

    @Test
    void rendersQuotaAndScopeFieldsFromExistingServerReplies() {
        var rows = ReplyFields.read(java.util.List.of(
                "=== 配额：总 50 = 池 40 + 预留 10；已分配 12.5/40ms；默认 5.0ms/人 ===",
                "1. factory 4区块 100% 1.25ms ▇"));
        assertEquals(java.util.List.of("服务器总预算", "50 ms"), rows.getFirst());
        assertEquals(java.util.List.of("factory", "1.25 ms/t · 4 区块 · 100%"), rows.getLast());
        assertTrue(ReplyFields.isGroupStatus("factory [运行] overworld 自动 区块=4/不限 速度=100%"));
    }
}
