package dev.cgmap;

import com.mojang.blaze3d.platform.InputConstants;

/**
 * 键盘/鼠标常量。
 *
 * <p><b>26.3 的键码空间变了。</b>1.20 及以前，这些整数就是 GLFW 的 keysym（A=65、M=77、ESC=256）；
 * 26.3 改成了一套内部索引（M=16、ESC=41、END=77、鼠标左键=1 而不是 0）。
 * 直接把 GLFW 的数字抄进来会得到"按键绑定成了 End""左键点不动"这种玄学 bug。
 *
 * <p>所以这里一律从 {@link InputConstants} 的官方常量派生——它们是编译期常量，没有运行时开销，
 * 也永远和当前版本一致。移植到别的版本时只需要改这一个文件：
 * <ul>
 *   <li>老版本（≤1.20.1）：换回 {@code org.lwjgl.glfw.GLFW.GLFW_KEY_*} 或硬编码 keysym；</li>
 *   <li>26.3+：保持现状，什么都不用做。</li>
 * </ul>
 */
public final class Keys {
    public static final int ESC = InputConstants.KEY_ESCAPE;
    public static final int ENTER = InputConstants.KEY_RETURN;
    /** 26.3 不再区分小键盘回车，这里留个别名让调用点读起来自然。 */
    public static final int KP_ENTER = ENTER;
    public static final int TAB = InputConstants.KEY_TAB;
    public static final int BACKSPACE = InputConstants.KEY_BACKSPACE;
    public static final int RIGHT = InputConstants.KEY_RIGHT;
    public static final int LEFT = InputConstants.KEY_LEFT;
    public static final int DOWN = InputConstants.KEY_DOWN;
    public static final int UP = InputConstants.KEY_UP;

    public static final int C = InputConstants.KEY_C;
    public static final int G = InputConstants.KEY_G;
    public static final int M = InputConstants.KEY_M;
    public static final int N = InputConstants.KEY_N;
    public static final int R = InputConstants.KEY_R;
    public static final int T = InputConstants.KEY_T;

    public static final int MOUSE_LEFT = InputConstants.MOUSE_BUTTON_LEFT;
    public static final int MOUSE_RIGHT = InputConstants.MOUSE_BUTTON_RIGHT;
    public static final int MOUSE_MIDDLE = InputConstants.MOUSE_BUTTON_MIDDLE;

    private Keys() {
    }
}
