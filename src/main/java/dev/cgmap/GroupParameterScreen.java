package dev.cgmap;

import java.util.function.IntConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class GroupParameterScreen extends Screen {
    private final Screen parent;
    private final String group;
    private final Integer current;
    private final int min;
    private final int max;
    private final int step;
    private final IntConsumer send;
    private EditBox input;
    private String draft = "";
    private String error = "";

    GroupParameterScreen(Screen parent, String title, String group, Integer current, int min, int max, int step, IntConsumer send) {
        super(Component.literal(title));
        this.parent = parent;
        this.group = group;
        this.current = current;
        this.min = min;
        this.max = max;
        this.step = step;
        this.send = send;
        if (current != null) {
            draft = Integer.toString(current);
        }
    }

    @Override
    protected void init() {
        int x = width / 2 - 110;
        int y = height / 2 - 8;
        input = new EditBox(font, x + 32, y, 156, 22, Component.literal("参数值"));
        input.setMaxLength(7);
        input.setHint(Component.literal("输入整数"));
        input.setValue(draft);
        input.setResponder(value -> {
            draft = value;
            error = "";
        });
        addRenderableWidget(input);
        addRenderableWidget(WorkspaceUi.button(font, x, y, 27, 22, "−", false, WorkspaceUi.GREEN, () -> adjust(-step)));
        addRenderableWidget(WorkspaceUi.button(font, x + 193, y, 27, 22, "+", false, WorkspaceUi.GREEN, () -> adjust(step)));
        addRenderableWidget(WorkspaceUi.button(font, x, y + 39, 98, 22, "取消", false, WorkspaceUi.GREEN, this::onClose));
        addRenderableWidget(WorkspaceUi.button(font, x + 122, y + 39, 98, 22, "应用", true, WorkspaceUi.GREEN, this::apply));
        if (min == -1) {
            addRenderableWidget(WorkspaceUi.button(font, x + 72, y - 25, 76, 18, "自动", false, WorkspaceUi.GREEN,
                    () -> input.setValue("-1")));
        }
    }

    private void adjust(int delta) {
        Integer value = number();
        if (value == null) {
            if (current == null) {
                value = Math.max(min, 0);
            } else {
                value = current;
            }
        }
        input.setValue(Long.toString(Math.clamp((long) value + delta, min, max)));
    }

    private Integer number() {
        try {
            return Integer.valueOf(draft.strip());
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private void apply() {
        Integer value = number();
        if (value == null || value < min || value > max) {
            error = "请输入 " + min + "–" + max + " 的整数";
            return;
        }
        onClose();
        send.accept(value);
    }

    @Override
    public void render(GuiGraphics gg, int mx, int my, float tick) {
        gg.fill(0, 0, width, height, WorkspaceUi.BACKGROUND);
        int x = width / 2 - 110;
        int y = height / 2;
        gg.fill(x - 10, y - 69, x + 230, y + 65, WorkspaceUi.PANEL);
        gg.drawString(font, getTitle(), x, y - 60, WorkspaceUi.TEXT);
        String value = current == null ? "未同步" : current == -1 ? "自动" : current.toString();
        gg.drawString(font, WorkspaceUi.trim(font, group + " · 服务端当前值 " + value, 220),
                x, y - 46, WorkspaceUi.MUTED);
        gg.drawString(font, error, x, y + 17, WorkspaceUi.AMBER);
        super.render(gg, mx, my, tick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        minecraft.setScreenAndShow(parent);
    }
}
