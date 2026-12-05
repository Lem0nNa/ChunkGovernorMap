package dev.cgmap;

import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class WorkspaceUi {
    static final int BACKGROUND = 0xFF0B100F;
    static final int PANEL = 0xFF111917;
    static final int BORDER = 0xFF2A3931;
    static final int TEXT = 0xFFE5ECE6;
    static final int MUTED = 0xFF91A196;
    static final int GREEN = 0xFF91B69A;
    static final int AMBER = 0xFFD1A96B;
    static final int BLUE = 0xFF6E9EAE;
    static final int DIM = 0xFF64756A;
    static final int RED = 0xFFD77D72;
    static final int HEADER = 27;
    private static Integer originalScale;
    private static int workspaceScale;

    enum Page {
        MAP("地图工作台"), MY("我的"), TEAM("队伍"), OP("OP 控制台");

        final String label;

        Page(String label) {
            this.label = label;
        }
    }

    private WorkspaceUi() {
    }

    static void updateScale(Minecraft client) {
        Screen screen = client.screen;
        boolean workspace = screen instanceof ChunkMapScreen || screen instanceof TeamScreen
                || screen instanceof AdminScreen || screen instanceof CommandCatalogScreen
                || screen instanceof TeamWorkspaceScreen || screen instanceof TeamWorkspaceScreen.GroupDetailsScreen
                || screen instanceof SettingsScreen || screen instanceof SelectionActionsScreen
                || screen instanceof CommandConfirmScreen || screen instanceof GroupParameterScreen
                || (originalScale != null && screen instanceof net.minecraft.client.gui.screens.ConfirmScreen);
        var option = client.options.guiScale();
        if (workspace && originalScale == null) {
            var window = client.getWindow();
            int target = Math.max(1, Math.min(window.getWidth() / 850, window.getHeight() / 470));
            if (window.getGuiScale() > target) {
                originalScale = option.get();
                workspaceScale = target;
                option.set(target);
                client.resizeDisplay();
            }
        } else if (!workspace && originalScale != null) {
            int previous = originalScale;
            originalScale = null;
            if (option.get() == workspaceScale) {
                option.set(previous);
                client.resizeDisplay();
            }
        }
    }

    static void metrics(GuiGraphics gg, Font font, int x, int y, int width, String... pairs) {
        int columns = pairs.length / 2;
        int step = width / columns;
        for (int i = 0; i < columns; i++) {
            int left = x + step * i;
            gg.fill(left, y, left + step - 6, y + 35, PANEL);
            gg.fill(left, y, left + step - 6, y + 1, BORDER);
            gg.drawString(font, trim(font, pairs[i * 2], step - 18), left + 7, y + 6, MUTED);
            gg.drawString(font, trim(font, pairs[i * 2 + 1], step - 18), left + 7, y + 20, TEXT);
        }
    }

    static void navigate(ChunkMapScreen map, Page page) {
        switch (page) {
            case MAP -> Minecraft.getInstance().setScreenAndShow(map);
            case MY -> TeamScreen.open(map, page);
            case TEAM -> {
                var screen = new TeamWorkspaceScreen(map);
                Minecraft.getInstance().setScreenAndShow(screen);
                screen.refresh();
            }
            case OP -> AdminScreen.open(map);
        }
    }

    static Button button(Font font, int x, int y, int w, int h, String label,
                         boolean selected, int color, Runnable action) {
        return new Button(x, y, w, h, Component.literal(trim(font, label, w - 6)),
                ignored -> action.run(), supplier -> supplier.get()) {
            @Override
            protected void renderContents(GuiGraphics gg, int mouseX, int mouseY, float delta) {
                boolean hot = isHoveredOrFocused();
                int left = getX();
                int top = getY();
                gg.fill(left, top, left + getWidth(), top + getHeight(),
                        selected ? (color == AMBER ? 0xFF715B39 : 0xFF527764)
                                : (hot ? 0xFF526A78 : BORDER));
                gg.fill(left + 1, top + 1, left + getWidth() - 1, top + getHeight() - 1,
                        selected ? (color == AMBER ? 0xFF392D20 : 0xFF233329)
                                : (hot ? 0xFF25382B : 0xFF1B2822));
                gg.drawCenteredString(font, getMessage(), left + getWidth() / 2,
                        top + (getHeight() - 8) / 2, active ? (selected ? color : TEXT) : MUTED);
            }
        };
    }

    static String trim(Font font, String value, int width) {
        if (width <= 0) {
            return "";
        }
        return font.width(value) <= width ? value : font.plainSubstrByWidth(value,
                Math.max(0, width - font.width("…"))) + "…";
    }

    static void navigation(Consumer<Button> add, Font font, int width, Page current,
                           ChunkMapScreen map, Screen source) {
        int reserve = width >= 350 ? 61 : 38;
        boolean mapToolbar = current == Page.MAP;
        int start = mapToolbar ? 5 : width >= 350 ? 94 : 36;
        Page[] pages = Op.allowed() ? new Page[]{Page.MAP, Page.MY, Page.OP} : new Page[]{Page.MAP, Page.MY};
        int step = mapToolbar ? navigationStep(width) : Math.min(112, Math.max(16, (width - start - reserve) / pages.length));
        for (Page page : pages) {
            String label = switch (page) {
                case MAP -> "地图";
                case MY -> "我的与队伍";
                case OP -> "OP 管理";
                default -> page.label;
            };
            boolean selected = page == current || page == Page.MY && current == Page.TEAM;
            add.accept(button(font, start, mapToolbar ? HEADER + 3 : 4, step - 2, 19, label,
                    selected, page == Page.OP ? AMBER : GREEN, () -> {
                        if (!selected) {
                            navigate(map, page);
                        }
                    }));
            start += step;
        }
        add.accept(button(font, width - reserve, 4, reserve - 4, 19,
                width >= 350 ? "命令目录" : "目录", false, GREEN,
                () -> Minecraft.getInstance().setScreenAndShow(new CommandCatalogScreen(source))));
    }

    private static int navigationStep(int width) {
        return width <= 480 ? 57 : 86;
    }

    static int mapToolStart(int width) {
        return 11 + navigationStep(width) * (Op.allowed() ? 3 : 2);
    }

    static Button playerSection(Font font, int right, boolean team, ChunkMapScreen map) {
        return button(font, right - 98, HEADER + 2, 91, 18, team ? "我的资料" : "队伍工作区",
                false, GREEN, () -> navigate(map, team ? Page.MY : Page.TEAM));
    }

    static void header(GuiGraphics gg, Font font, int width) {
        gg.fill(0, 0, width, HEADER, PANEL);
        gg.fill(0, HEADER - 1, width, HEADER, BORDER);
        gg.fill(5, 4, 26, 23, 0xFF315B47);
        gg.drawCenteredString(font, "CG", 15, 10, TEXT);
        if (width >= 350) {
            gg.drawString(font, "CG Map 2.0", 30, 10, TEXT);
        }
    }

    static void title(GuiGraphics gg, Font font, int width, String title, String context) {
        gg.fill(0, HEADER, width, HEADER + 22, 0xFF11191E);
        gg.drawString(font, title, 8, HEADER + 7, TEXT);
        int start = 20 + font.width(title);
        gg.drawString(font, trim(font, context, width - start - 8), start, HEADER + 7, MUTED);
    }
}
