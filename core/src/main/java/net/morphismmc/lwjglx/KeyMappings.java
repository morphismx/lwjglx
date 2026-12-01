package net.morphismmc.lwjglx;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import net.morphismmc.lwjglx.api.PhysicalKey;
import net.morphismmc.lwjglx.generated.KeyboardConstants;
import org.jspecify.annotations.Nullable;

/**
 * Bidirectional {@code O(1)} lookup tables translating between backend-neutral {@link PhysicalKey}
 * values and legacy LWJGL 2 {@code Keyboard.KEY_*} integer scan codes and names.
 */
public final class KeyMappings {

    public static final int KEYBOARD_SIZE = KeyboardConstants.KEYBOARD_SIZE;

    private static final PhysicalKey[] TO_PHYSICAL = new PhysicalKey[KEYBOARD_SIZE];
    private static final int[] TO_LWJGL2 = new int[PhysicalKey.values().length];
    private static final @Nullable String[] KEY_NAMES = new @Nullable String[KEYBOARD_SIZE];
    private static final Map<String, Integer> NAME_TO_KEY = new HashMap<>();

    static {
        Arrays.fill(TO_PHYSICAL, PhysicalKey.UNKNOWN);
        Arrays.fill(TO_LWJGL2, KeyboardConstants.KEY_NONE);

        register(KeyboardConstants.KEY_NONE, PhysicalKey.UNKNOWN, "NONE");

        register(KeyboardConstants.KEY_ESCAPE, PhysicalKey.ESCAPE, "ESCAPE");
        register(KeyboardConstants.KEY_1, PhysicalKey.DIGIT_1, "1");
        register(KeyboardConstants.KEY_2, PhysicalKey.DIGIT_2, "2");
        register(KeyboardConstants.KEY_3, PhysicalKey.DIGIT_3, "3");
        register(KeyboardConstants.KEY_4, PhysicalKey.DIGIT_4, "4");
        register(KeyboardConstants.KEY_5, PhysicalKey.DIGIT_5, "5");
        register(KeyboardConstants.KEY_6, PhysicalKey.DIGIT_6, "6");
        register(KeyboardConstants.KEY_7, PhysicalKey.DIGIT_7, "7");
        register(KeyboardConstants.KEY_8, PhysicalKey.DIGIT_8, "8");
        register(KeyboardConstants.KEY_9, PhysicalKey.DIGIT_9, "9");
        register(KeyboardConstants.KEY_0, PhysicalKey.DIGIT_0, "0");
        register(KeyboardConstants.KEY_MINUS, PhysicalKey.MINUS, "MINUS");
        register(KeyboardConstants.KEY_EQUALS, PhysicalKey.EQUALS, "EQUALS");
        register(KeyboardConstants.KEY_BACK, PhysicalKey.BACKSPACE, "BACK");
        register(KeyboardConstants.KEY_TAB, PhysicalKey.TAB, "TAB");

        register(KeyboardConstants.KEY_Q, PhysicalKey.Q, "Q");
        register(KeyboardConstants.KEY_W, PhysicalKey.W, "W");
        register(KeyboardConstants.KEY_E, PhysicalKey.E, "E");
        register(KeyboardConstants.KEY_R, PhysicalKey.R, "R");
        register(KeyboardConstants.KEY_T, PhysicalKey.T, "T");
        register(KeyboardConstants.KEY_Y, PhysicalKey.Y, "Y");
        register(KeyboardConstants.KEY_U, PhysicalKey.U, "U");
        register(KeyboardConstants.KEY_I, PhysicalKey.I, "I");
        register(KeyboardConstants.KEY_O, PhysicalKey.O, "O");
        register(KeyboardConstants.KEY_P, PhysicalKey.P, "P");
        register(KeyboardConstants.KEY_LBRACKET, PhysicalKey.LEFT_BRACKET, "LBRACKET");
        register(KeyboardConstants.KEY_RBRACKET, PhysicalKey.RIGHT_BRACKET, "RBRACKET");
        register(KeyboardConstants.KEY_RETURN, PhysicalKey.ENTER, "RETURN");
        register(KeyboardConstants.KEY_LCONTROL, PhysicalKey.LEFT_CONTROL, "LCONTROL");

        register(KeyboardConstants.KEY_A, PhysicalKey.A, "A");
        register(KeyboardConstants.KEY_S, PhysicalKey.S, "S");
        register(KeyboardConstants.KEY_D, PhysicalKey.D, "D");
        register(KeyboardConstants.KEY_F, PhysicalKey.F, "F");
        register(KeyboardConstants.KEY_G, PhysicalKey.G, "G");
        register(KeyboardConstants.KEY_H, PhysicalKey.H, "H");
        register(KeyboardConstants.KEY_J, PhysicalKey.J, "J");
        register(KeyboardConstants.KEY_K, PhysicalKey.K, "K");
        register(KeyboardConstants.KEY_L, PhysicalKey.L, "L");
        register(KeyboardConstants.KEY_SEMICOLON, PhysicalKey.SEMICOLON, "SEMICOLON");
        register(KeyboardConstants.KEY_APOSTROPHE, PhysicalKey.APOSTROPHE, "APOSTROPHE");
        register(KeyboardConstants.KEY_GRAVE, PhysicalKey.GRAVE, "GRAVE");
        register(KeyboardConstants.KEY_LSHIFT, PhysicalKey.LEFT_SHIFT, "LSHIFT");
        register(KeyboardConstants.KEY_BACKSLASH, PhysicalKey.BACKSLASH, "BACKSLASH");

        register(KeyboardConstants.KEY_Z, PhysicalKey.Z, "Z");
        register(KeyboardConstants.KEY_X, PhysicalKey.X, "X");
        register(KeyboardConstants.KEY_C, PhysicalKey.C, "C");
        register(KeyboardConstants.KEY_V, PhysicalKey.V, "V");
        register(KeyboardConstants.KEY_B, PhysicalKey.B, "B");
        register(KeyboardConstants.KEY_N, PhysicalKey.N, "N");
        register(KeyboardConstants.KEY_M, PhysicalKey.M, "M");
        register(KeyboardConstants.KEY_COMMA, PhysicalKey.COMMA, "COMMA");
        register(KeyboardConstants.KEY_PERIOD, PhysicalKey.PERIOD, "PERIOD");
        register(KeyboardConstants.KEY_SLASH, PhysicalKey.SLASH, "SLASH");
        register(KeyboardConstants.KEY_RSHIFT, PhysicalKey.RIGHT_SHIFT, "RSHIFT");
        register(KeyboardConstants.KEY_MULTIPLY, PhysicalKey.NUMPAD_MULTIPLY, "MULTIPLY");
        register(KeyboardConstants.KEY_LMENU, PhysicalKey.LEFT_ALT, "LMENU");
        register(KeyboardConstants.KEY_SPACE, PhysicalKey.SPACE, "SPACE");
        register(KeyboardConstants.KEY_CAPITAL, PhysicalKey.CAPS_LOCK, "CAPITAL");

        register(KeyboardConstants.KEY_F1, PhysicalKey.F1, "F1");
        register(KeyboardConstants.KEY_F2, PhysicalKey.F2, "F2");
        register(KeyboardConstants.KEY_F3, PhysicalKey.F3, "F3");
        register(KeyboardConstants.KEY_F4, PhysicalKey.F4, "F4");
        register(KeyboardConstants.KEY_F5, PhysicalKey.F5, "F5");
        register(KeyboardConstants.KEY_F6, PhysicalKey.F6, "F6");
        register(KeyboardConstants.KEY_F7, PhysicalKey.F7, "F7");
        register(KeyboardConstants.KEY_F8, PhysicalKey.F8, "F8");
        register(KeyboardConstants.KEY_F9, PhysicalKey.F9, "F9");
        register(KeyboardConstants.KEY_F10, PhysicalKey.F10, "F10");
        register(KeyboardConstants.KEY_NUMLOCK, PhysicalKey.NUM_LOCK, "NUMLOCK");
        register(KeyboardConstants.KEY_SCROLL, PhysicalKey.SCROLL_LOCK, "SCROLL");

        register(KeyboardConstants.KEY_NUMPAD7, PhysicalKey.NUMPAD_7, "NUMPAD7");
        register(KeyboardConstants.KEY_NUMPAD8, PhysicalKey.NUMPAD_8, "NUMPAD8");
        register(KeyboardConstants.KEY_NUMPAD9, PhysicalKey.NUMPAD_9, "NUMPAD9");
        register(KeyboardConstants.KEY_SUBTRACT, PhysicalKey.NUMPAD_SUBTRACT, "SUBTRACT");
        register(KeyboardConstants.KEY_NUMPAD4, PhysicalKey.NUMPAD_4, "NUMPAD4");
        register(KeyboardConstants.KEY_NUMPAD5, PhysicalKey.NUMPAD_5, "NUMPAD5");
        register(KeyboardConstants.KEY_NUMPAD6, PhysicalKey.NUMPAD_6, "NUMPAD6");
        register(KeyboardConstants.KEY_ADD, PhysicalKey.NUMPAD_ADD, "ADD");
        register(KeyboardConstants.KEY_NUMPAD1, PhysicalKey.NUMPAD_1, "NUMPAD1");
        register(KeyboardConstants.KEY_NUMPAD2, PhysicalKey.NUMPAD_2, "NUMPAD2");
        register(KeyboardConstants.KEY_NUMPAD3, PhysicalKey.NUMPAD_3, "NUMPAD3");
        register(KeyboardConstants.KEY_NUMPAD0, PhysicalKey.NUMPAD_0, "NUMPAD0");
        register(KeyboardConstants.KEY_DECIMAL, PhysicalKey.NUMPAD_DECIMAL, "DECIMAL");

        register(KeyboardConstants.KEY_F11, PhysicalKey.F11, "F11");
        register(KeyboardConstants.KEY_F12, PhysicalKey.F12, "F12");
        register(KeyboardConstants.KEY_F13, PhysicalKey.F13, "F13");
        register(KeyboardConstants.KEY_F14, PhysicalKey.F14, "F14");
        register(KeyboardConstants.KEY_F15, PhysicalKey.F15, "F15");
        register(KeyboardConstants.KEY_F16, PhysicalKey.F16, "F16");
        register(KeyboardConstants.KEY_F17, PhysicalKey.F17, "F17");
        register(KeyboardConstants.KEY_F18, PhysicalKey.F18, "F18");
        register(KeyboardConstants.KEY_F19, PhysicalKey.F19, "F19");

        register(KeyboardConstants.KEY_KANA, PhysicalKey.KANA, "KANA");
        register(KeyboardConstants.KEY_CONVERT, PhysicalKey.CONVERT, "CONVERT");
        register(KeyboardConstants.KEY_NOCONVERT, PhysicalKey.NONCONVERT, "NOCONVERT");
        register(KeyboardConstants.KEY_YEN, PhysicalKey.YEN, "YEN");
        register(KeyboardConstants.KEY_NUMPADEQUALS, PhysicalKey.NUMPAD_EQUALS, "NUMPADEQUALS");
        register(KeyboardConstants.KEY_CIRCUMFLEX, PhysicalKey.CIRCUMFLEX, "CIRCUMFLEX");
        register(KeyboardConstants.KEY_AT, PhysicalKey.AT, "AT");
        register(KeyboardConstants.KEY_COLON, PhysicalKey.COLON, "COLON");
        register(KeyboardConstants.KEY_UNDERLINE, PhysicalKey.UNDERLINE, "UNDERLINE");
        register(KeyboardConstants.KEY_KANJI, PhysicalKey.KANJI, "KANJI");
        register(KeyboardConstants.KEY_STOP, PhysicalKey.STOP, "STOP");
        register(KeyboardConstants.KEY_AX, PhysicalKey.AX, "AX");
        register(KeyboardConstants.KEY_UNLABELED, PhysicalKey.UNLABELED, "UNLABELED");

        register(KeyboardConstants.KEY_NUMPADENTER, PhysicalKey.NUMPAD_ENTER, "NUMPADENTER");
        register(KeyboardConstants.KEY_RCONTROL, PhysicalKey.RIGHT_CONTROL, "RCONTROL");
        register(KeyboardConstants.KEY_SECTION, PhysicalKey.SECTION, "SECTION");
        register(KeyboardConstants.KEY_NUMPADCOMMA, PhysicalKey.NUMPAD_COMMA, "NUMPADCOMMA");
        register(KeyboardConstants.KEY_DIVIDE, PhysicalKey.NUMPAD_DIVIDE, "DIVIDE");
        register(KeyboardConstants.KEY_SYSRQ, PhysicalKey.PRINT_SCREEN, "SYSRQ");
        register(KeyboardConstants.KEY_RMENU, PhysicalKey.RIGHT_ALT, "RMENU");
        registerNameOnly(KeyboardConstants.KEY_FUNCTION, "FUNCTION");
        register(KeyboardConstants.KEY_PAUSE, PhysicalKey.PAUSE, "PAUSE");

        register(KeyboardConstants.KEY_HOME, PhysicalKey.HOME, "HOME");
        register(KeyboardConstants.KEY_UP, PhysicalKey.UP, "UP");
        register(KeyboardConstants.KEY_PRIOR, PhysicalKey.PAGE_UP, "PRIOR");
        register(KeyboardConstants.KEY_LEFT, PhysicalKey.LEFT, "LEFT");
        register(KeyboardConstants.KEY_RIGHT, PhysicalKey.RIGHT, "RIGHT");
        register(KeyboardConstants.KEY_END, PhysicalKey.END, "END");
        register(KeyboardConstants.KEY_DOWN, PhysicalKey.DOWN, "DOWN");
        register(KeyboardConstants.KEY_NEXT, PhysicalKey.PAGE_DOWN, "NEXT");
        register(KeyboardConstants.KEY_INSERT, PhysicalKey.INSERT, "INSERT");
        register(KeyboardConstants.KEY_DELETE, PhysicalKey.DELETE, "DELETE");
        registerNameOnly(KeyboardConstants.KEY_CLEAR, "CLEAR");

        register(KeyboardConstants.KEY_LMETA, PhysicalKey.LEFT_META, "LMETA");
        NAME_TO_KEY.put("LWIN", KeyboardConstants.KEY_LWIN);
        register(KeyboardConstants.KEY_RMETA, PhysicalKey.RIGHT_META, "RMETA");
        NAME_TO_KEY.put("RWIN", KeyboardConstants.KEY_RWIN);
        register(KeyboardConstants.KEY_APPS, PhysicalKey.CONTEXT_MENU, "APPS");
        register(KeyboardConstants.KEY_POWER, PhysicalKey.POWER, "POWER");
        register(KeyboardConstants.KEY_SLEEP, PhysicalKey.SLEEP, "SLEEP");
    }

    private KeyMappings() {}

    @SuppressWarnings("EnumOrdinal")
    private static void register(int lwjgl2Key, PhysicalKey physicalKey, String name) {
        TO_PHYSICAL[lwjgl2Key] = physicalKey;
        TO_LWJGL2[physicalKey.ordinal()] = lwjgl2Key;
        registerNameOnly(lwjgl2Key, name);
    }

    private static void registerNameOnly(int lwjgl2Key, String name) {
        KEY_NAMES[lwjgl2Key] = name;
        NAME_TO_KEY.put(name, lwjgl2Key);
    }

    /** Translates a legacy LWJGL 2 key code into a backend-neutral {@link PhysicalKey}. */
    public static PhysicalKey toPhysicalKey(int lwjgl2Key) {
        if (lwjgl2Key < 0 || lwjgl2Key >= KEYBOARD_SIZE) {
            return PhysicalKey.UNKNOWN;
        }
        return TO_PHYSICAL[lwjgl2Key];
    }

    /** Translates a {@link PhysicalKey} into a legacy LWJGL 2 {@code Keyboard.KEY_*} code. */
    @SuppressWarnings("EnumOrdinal")
    public static int toLwjgl2Key(@Nullable PhysicalKey key) {
        if (key == null) {
            return KeyboardConstants.KEY_NONE;
        }
        return TO_LWJGL2[key.ordinal()];
    }

    /** Returns the legacy LWJGL 2 key name, or {@code null} if unknown/out of range. */
    public static @Nullable String keyName(int lwjgl2Key) {
        if (lwjgl2Key < 0 || lwjgl2Key >= KEYBOARD_SIZE) {
            return null;
        }
        return KEY_NAMES[lwjgl2Key];
    }

    /** Resolves a legacy LWJGL 2 key name to its scan code, or {@code KEY_NONE} if unknown. */
    public static int keyIndex(@Nullable String keyName) {
        if (keyName == null) {
            return KeyboardConstants.KEY_NONE;
        }
        Integer found = NAME_TO_KEY.get(keyName);
        if (found == null) {
            found = NAME_TO_KEY.get(keyName.toUpperCase(Locale.ROOT));
        }
        return found != null ? found : KeyboardConstants.KEY_NONE;
    }
}
