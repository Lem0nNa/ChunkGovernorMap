package dev.cgmap;

/**
 * 纯颜色工具（跟地形采样无关了——地形由 {@link MapStore} 按区域纹理绘制）。
 *
 * <p>留在这里的是"给组分配稳定识别色"和几个通道运算，界面和叠加层都用它。
 */
final class MapPainter {

    private MapPainter() {
    }

    static int dim(int argb, float factor) {
        int a = (argb >>> 24) & 0xFF;
        int r = (int) (((argb >> 16) & 0xFF) * factor);
        int g = (int) (((argb >> 8) & 0xFF) * factor);
        int b = (int) ((argb & 0xFF) * factor);
        return (a << 24) | (clamp255(r) << 16) | (clamp255(g) << 8) | clamp255(b);
    }

    static int withAlpha(int argb, int alpha) {
        return ((alpha & 0xFF) << 24) | (argb & 0x00FFFFFF);
    }

    /**
     * 组识别色板。刻意手选 12 个色相拉开、亮度接近的颜色，
     * 而不是"哈希到色相环"——后者会让 g2 和 g3 拿到相邻色相，缩小时根本分不清。
     */
    private static final int[] PALETTE = {
            0xFF5B8CFF, // 蓝
            0xFF3DDC97, // 青绿
            0xFFFFB454, // 橙
            0xFFE06C9F, // 粉
            0xFFB388FF, // 紫
            0xFF2FC7C7, // 青
            0xFFF2D45C, // 黄
            0xFF7FC541, // 草绿
            0xFFFF8A65, // 珊瑚
            0xFF8FA6E8, // 灰蓝
            0xFF35B8E0, // 天蓝
            0xFFC6D34A, // 黄绿
    };

    /** 给每个组一个稳定的识别色：按名字散列到色板，饱和度/亮度固定，保证深色底上可读。 */
    static int groupColor(String name, float brightness) {
        return dim(paletteColor(name), brightness);
    }

    /**
     * 服务端 13×13 地图里"别的组"用的颜色符号 → 客户端色。
     *
     * <p>普通玩家看不到别人的组名，服务端就按组名散列给每组一个固定色号（§c §b §6 …），
     * 客户端照着这个色号画，于是"这一片是 A 组、那一片是 B 组"能看出来，
     * 而不是所有被占用的格子都糊成同一个红。
     */
    static int symbolColor(char symbol) {
        return switch (Character.toLowerCase(symbol)) {
            case 'b' -> 0xFF4FD6E0;  // 青
            case '6' -> 0xFFE8A94A;  // 金
            case 'd' -> 0xFFCE7BE0;  // 品红
            case '9' -> 0xFF6F9BE8;  // 蓝
            case '2' -> 0xFF5FC98A;  // 绿
            case '5' -> 0xFF9A78D0;  // 紫
            case '4' -> 0xFFD9695F;  // 赭红
            case '3' -> 0xFF3FC1B5;  // 青绿
            default  -> 0xFFFF6B6B;  // c 及未知
        };
    }

    /** 不带亮度调整的组原色（画描边、图例色块用）。 */
    static int paletteColor(String name) {
        if (name == null || name.isEmpty()) {
            return 0xFF8B98A5;
        }
        // 服务端用 /cg color 指定过就用它（组色全端一致）；没指定才按名字散列
        int server = serverColor(name);
        if (server != 0) {
            return server;
        }
        long h = Integer.toUnsignedLong(name.hashCode()) * 2654435761L;
        int idx = (int) ((h >>> 17) % PALETTE.length);
        return PALETTE[idx];
    }

    /** 读 CgMirror 里的 #RRGGBB。解析失败返回 0（退回散列）。 */
    private static int serverColor(String name) {
        try {
            CgMirror.Group group = CgMirror.group(name);
            if (group == null || group.color == null || group.color.length() != 7) {
                return 0;
            }
            return 0xFF000000 | Integer.parseInt(group.color.substring(1), 16);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 自己算 HSB→RGB，避免把 java.awt 拖进客户端。 */
    static int hsb(float hue, float saturation, float brightness) {
        float h = (hue % 360f + 360f) % 360f / 60f;
        int sector = (int) Math.floor(h);
        float f = h - sector;
        float p = brightness * (1f - saturation);
        float q = brightness * (1f - saturation * f);
        float t = brightness * (1f - saturation * (1f - f));
        float r;
        float g;
        float b;
        switch (sector % 6) {
            case 0 -> {
                r = brightness;
                g = t;
                b = p;
            }
            case 1 -> {
                r = q;
                g = brightness;
                b = p;
            }
            case 2 -> {
                r = p;
                g = brightness;
                b = t;
            }
            case 3 -> {
                r = p;
                g = q;
                b = brightness;
            }
            case 4 -> {
                r = t;
                g = p;
                b = brightness;
            }
            default -> {
                r = brightness;
                g = p;
                b = q;
            }
        }
        return 0xFF000000 | (clamp255((int) (r * 255)) << 16)
                | (clamp255((int) (g * 255)) << 8) | clamp255((int) (b * 255));
    }

    private static int clamp255(int v) {
        return v < 0 ? 0 : Math.min(v, 255);
    }
}
