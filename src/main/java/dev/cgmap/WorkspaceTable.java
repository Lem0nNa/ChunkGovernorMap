package dev.cgmap;

import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

final class WorkspaceTable {
    private static final int ROW_HEIGHT = 19;

    private WorkspaceTable() {}

    static int maxOffset(int rowCount, int height) {
        return Math.max(0, rowCount - Math.max(1, (height - ROW_HEIGHT) / ROW_HEIGHT));
    }

    static void render(GuiGraphics gg, Font font, int x, int y, int width, int height,
                       List<String> columns, List<List<String>> rows, int offset, String empty) {
        if (height <= ROW_HEIGHT) {
            return;
        }
        int bottom = y + height;
        gg.enableScissor(x, y, x + width, bottom);
        gg.fill(x, y, x + width, y + ROW_HEIGHT - 1, 0xFF26332D);
        values(gg, font, x, y, width, columns, WorkspaceUi.GREEN);
        y += ROW_HEIGHT;
        if (rows.isEmpty()) {
            gg.drawString(font, WorkspaceUi.trim(font, empty, width - 12), x + 6, y + 6, WorkspaceUi.MUTED);
        } else {
            int start = Math.min(offset, maxOffset(rows.size(), height));
            for (int i = start; i < rows.size() && y + ROW_HEIGHT <= bottom; i++, y += ROW_HEIGHT) {
                gg.fill(x, y, x + width, y + ROW_HEIGHT - 1, i % 2 == 0 ? 0xFF1B2823 : WorkspaceUi.PANEL);
                values(gg, font, x, y, width, rows.get(i), WorkspaceUi.TEXT);
            }
            int max = maxOffset(rows.size(), height);
            if (max > 0) {
                int top = bottom - height + ROW_HEIGHT;
                int track = bottom - top;
                int thumb = Math.max(8, track * track / (rows.size() * ROW_HEIGHT));
                int thumbY = top + (track - thumb) * start / max;
                gg.fill(x + width - 2, thumbY, x + width, thumbY + thumb, WorkspaceUi.GREEN);
            }
        }
        gg.disableScissor();
    }

    private static void values(GuiGraphics gg, Font font, int x, int y, int width, List<String> cells, int color) {
        int step = width / cells.size();
        for (int i = 0; i < cells.size(); i++) {
            gg.drawString(font, WorkspaceUi.trim(font, cells.get(i), step - 12), x + 6 + step * i, y + 6, color);
        }
    }
}
