package dev.cgmap;

import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class CommandConfirmScreen extends Screen {
    private final Screen parent;
    private final String impact;
    private final List<String> commands;
    private final Runnable submit;
    private int offset;

    CommandConfirmScreen(Screen parent, String title, String impact, List<String> commands, Runnable submit) {
        super(Component.literal(title));
        this.parent = parent;
        this.impact = impact;
        this.commands = List.copyOf(commands);
        this.submit = submit;
    }

    private int left() {
        return Math.max(10, (width - 580) / 2);
    }

    @Override
    protected void init() {
        int x = left() + 8;
        int y = height - 38;
        addRenderableWidget(WorkspaceUi.button(font, x, y, 86, 22, "取消", false, WorkspaceUi.GREEN, this::onClose));
        addRenderableWidget(WorkspaceUi.button(font, width - x - 86, y, 86, 22, "确认发送",
                true, WorkspaceUi.AMBER, () -> {
                    onClose();
                    submit.run();
                }));
    }

    @Override
    public void render(GuiGraphics graphics, int mx, int my, float tick) {
        int x = left();
        int right = width - x;
        graphics.fill(0, 0, width, height, WorkspaceUi.BACKGROUND);
        graphics.fill(x, 10, right, height - 10, WorkspaceUi.PANEL);
        graphics.fill(x, 10, right, 11, WorkspaceUi.AMBER);
        graphics.drawString(font, WorkspaceUi.trim(font, getTitle().getString(), right - x - 16),
                x + 8, 21, WorkspaceUi.TEXT);
        graphics.drawString(font, WorkspaceUi.trim(font, impact, right - x - 16),
                x + 8, 39, WorkspaceUi.AMBER);
        graphics.drawString(font, "命令预览 · " + commands.size() + " 条", x + 8, 54, WorkspaceUi.MUTED);
        graphics.enableScissor(x + 5, 68, right - 5, height - 44);
        int rows = rows();
        for (int i = offset; i < Math.min(commands.size(), offset + rows); i++) {
            graphics.drawString(font, WorkspaceUi.trim(font, "/" + commands.get(i), right - x - 16),
                    x + 8, 72 + (i - offset) * 13, WorkspaceUi.TEXT);
        }
        graphics.disableScissor();
        super.render(graphics, mx, my, tick);
    }

    private int rows() {
        return Math.max(1, (height - 114) / 13);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        offset = Math.clamp(offset - (int) Math.signum(vertical), 0, Math.max(0, commands.size() - rows()));
        return true;
    }

    @Override
    public void onClose() {
        minecraft.setScreenAndShow(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
