package dev.cgmap;

import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class SelectionActionsScreen extends Screen {
    private final ChunkMapScreen parent;
    private final String selection;
    private final String group;
    private final Consumer<String> action;

    SelectionActionsScreen(ChunkMapScreen parent, String selection, String group, Consumer<String> action) {
        super(Component.literal("选区批量操作"));
        this.parent = parent;
        this.selection = selection;
        this.group = group;
        this.action = action;
    }

    @Override
    protected void init() {
        String[] labels = {"加入当前组", "从当前组移除", "翻转当前组归属", "用选区创建组"};
        String[] actions = {"sel:add", "sel:rm", "sel:xor", "grp:newfill"};
        int w = Math.min(440, width - 24);
        int top = Math.max(4, (height - 146) / 2);
        for (int i = 0; i < labels.length; i++) {
            String selected = actions[i];
            var button = WorkspaceUi.button(font, (width - w) / 2 + i % 2 * (w / 2 + 3),
                    top + 52 + i / 2 * 28, w / 2 - 3, 23, labels[i], false,
                    i == 1 || i == 2 ? WorkspaceUi.AMBER : WorkspaceUi.GREEN, () -> {
                        onClose();
                        action.accept(selected);
                    });
            button.active = group != null || i == 3;
            addRenderableWidget(button);
        }
        addRenderableWidget(WorkspaceUi.button(font, (width - w) / 2, top + 110, w,
                20, "返回地图", false, WorkspaceUi.GREEN, this::onClose));
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreenAndShow(parent);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void render(GuiGraphics gg, int mouseX, int mouseY, float tick) {
        gg.fill(0, 0, width, height, WorkspaceUi.BACKGROUND);
        int w = Math.min(440, width - 24);
        int x = (width - w) / 2;
        int y = Math.max(4, (height - 146) / 2);
        gg.drawString(font, "选区批量操作", x, y + 5, WorkspaceUi.TEXT);
        gg.drawString(font, WorkspaceUi.trim(font, selection, w), x, y + 20, WorkspaceUi.MUTED);
        gg.drawString(font, WorkspaceUi.trim(font, group == null ? "尚未选择目标组" : "目标组 · " + group, w),
                x, y + 34, WorkspaceUi.GREEN);
        super.render(gg, mouseX, mouseY, tick);
    }
}
