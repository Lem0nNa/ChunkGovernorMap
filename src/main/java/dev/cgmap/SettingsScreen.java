package dev.cgmap;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class SettingsScreen extends Screen {
    record Field(String label, String range, Function<String, String> command) {
        static Field integer(String label, int min, int max, java.util.function.IntFunction<String> command) {
            return new Field(label, min + "–" + max, input -> {
                int value = Integer.parseInt(input);
                if (value < min || value > max) {
                    throw new IllegalArgumentException();
                }
                return command.apply(value);
            });
        }
    }

    private static final List<String> MODES = List.of("保持现状", "OFF", "SOFT", "ENFORCE");
    private final Screen parent;
    private final String heading;
    private final String saveLabel;
    private final List<Field> fields;
    private final boolean chooseMode;
    private final Consumer<String> send;
    private final java.util.function.BooleanSupplier permitted;
    private final Map<Field, String> inputs = new LinkedHashMap<>();
    private String error = "";
    private int mode;

    SettingsScreen(Screen parent, String heading, String saveLabel, List<Field> fields,
                   boolean chooseMode, Consumer<String> send) {
        this(parent, heading, saveLabel, fields, chooseMode, Op::allowed, send);
    }

    SettingsScreen(Screen parent, String heading, String saveLabel, List<Field> fields,
                   boolean chooseMode, java.util.function.BooleanSupplier permitted, Consumer<String> send) {
        super(Component.literal(heading));
        this.parent = parent;
        this.heading = heading;
        this.saveLabel = saveLabel;
        this.fields = List.copyOf(fields);
        this.chooseMode = chooseMode;
        this.send = send;
        this.permitted = permitted;
    }

    private int left() {
        return (width - Math.min(440, width - 20)) / 2;
    }

    private int top() {
        return Math.max(8, (height - 166) / 2);
    }

    @Override
    protected void init() {
        int x = left() + 8;
        int y = top() + 42;
        int halfWidth = (width - 2 * x - 8) / 2;
        for (int i = 0; i < fields.size(); i++) {
            Field field = fields.get(i);
            EditBox box = new EditBox(font, x + i % 2 * (halfWidth + 8), y + i / 2 * 35 + 11,
                    halfWidth, 18, Component.literal(field.label()));
            box.setMaxLength(18);
            box.setValue(inputs.getOrDefault(field, ""));
            box.setHint(Component.literal(field.range()));
            box.setResponder(value -> {
                inputs.put(field, value.strip());
                error = "";
            });
            addRenderableWidget(box);
        }
        if (chooseMode) {
            Button selector = WorkspaceUi.button(font, x + halfWidth + 8, y + 46, halfWidth, 18,
                    MODES.get(mode), mode != 0, WorkspaceUi.AMBER, () -> {
                        mode = (mode + 1) % MODES.size();
                        clearWidgets();
                        init();
                    });
            addRenderableWidget(selector);
        }
        addRenderableWidget(WorkspaceUi.button(font, x, top() + 123, halfWidth, 19,
                "返回", false, WorkspaceUi.GREEN, this::onClose));
        addRenderableWidget(WorkspaceUi.button(font, x + halfWidth + 8, top() + 123, halfWidth, 19,
                saveLabel, true, WorkspaceUi.AMBER, this::confirm));
    }

    private void confirm() {
        List<String> commands = new ArrayList<>();
        for (Field field : fields) {
            String value = inputs.getOrDefault(field, "");
            if (!value.isEmpty()) {
                try {
                    commands.add(field.command().apply(value));
                } catch (IllegalArgumentException invalid) {
                    error = field.label() + "须在 " + field.range() + " 范围内";
                    return;
                }
            }
        }
        if (chooseMode && mode != 0) {
            commands.add(Cg.quotaMode(MODES.get(mode)));
        }
        if (commands.isEmpty()) {
            error = "请填写要修改的项目";
            return;
        }
        if (minecraft == null || !permitted.getAsBoolean()) {
            error = "当前连接无法提交此操作";
            return;
        }
        var connection = minecraft.getConnection();
        minecraft.setScreenAndShow(new CommandConfirmScreen(this, heading, "影响范围见下方命令和目标参数", commands, () -> {
            if (minecraft.getConnection() == connection && permitted.getAsBoolean()) {
                minecraft.setScreenAndShow(parent);
                commands.forEach(send);
            }
        }));
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreenAndShow(parent);
        }
    }

    @Override
    public void render(GuiGraphics gg, int mouseX, int mouseY, float partialTick) {
        gg.fill(0, 0, width, height, WorkspaceUi.BACKGROUND);
        int x = left() + 8;
        int y = top();
        int step = (width - 2 * x + 8) / 2;
        gg.fill(left(), y, width - left(), y + 165, WorkspaceUi.PANEL);
        gg.drawString(font, WorkspaceUi.trim(font, heading, width - 2 * x), x, y + 9, WorkspaceUi.TEXT);
        gg.drawString(font, "只提交已填写的项目", x, y + 24, WorkspaceUi.MUTED);
        for (int i = 0; i < fields.size(); i++) {
            gg.drawString(font, WorkspaceUi.trim(font, fields.get(i).label(), step - 8),
                    x + i % 2 * step, y + 42 + i / 2 * 35, WorkspaceUi.TEXT);
        }
        if (chooseMode) {
            gg.drawString(font, "执行模式", x + step, y + 77, WorkspaceUi.TEXT);
        }
        gg.drawString(font, WorkspaceUi.trim(font, error, width - 2 * x), x, y + 149, WorkspaceUi.AMBER);
        super.render(gg, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
