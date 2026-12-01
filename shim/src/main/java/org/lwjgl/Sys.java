package org.lwjgl;

import java.awt.Desktop;
import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.Transferable;
import java.net.URI;
import org.lwjgl.system.Platform;
import org.lwjgl.system.Pointer;

public final class Sys {

    private static final String VERSION = "2.9.4";
    private static final long START_NANOS = System.nanoTime();

    private Sys() {}

    public static String getVersion() {
        return VERSION;
    }

    public static void initialize() {}

    public static boolean is64Bit() {
        return Pointer.BITS64;
    }

    public static long getTimerResolution() {
        return 1000L;
    }

    public static long getTime() {
        return (System.nanoTime() - START_NANOS) / 1_000_000L;
    }

    public static void alert(String title, String message) {
        LWJGLUtil.log("ALERT [" + title + "]: " + message);
    }

    public static boolean openURL(String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        try {
            if (!GraphicsEnvironment.isHeadless()
                    && Desktop.isDesktopSupported()
                    && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
                return true;
            }
        } catch (Throwable ignored) {
            // Fall back to OS launcher command below.
        }
        try {
            String[] cmd;
            switch (Platform.get()) {
                case WINDOWS:
                    cmd = new String[] {"rundll32", "url.dll,FileProtocolHandler", url};
                    break;
                case MACOSX:
                    cmd = new String[] {"open", url};
                    break;
                default:
                    cmd = new String[] {"xdg-open", url};
                    break;
            }
            new ProcessBuilder(cmd).start();
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String getClipboard() {
        if (GraphicsEnvironment.isHeadless()) {
            return null;
        }
        try {
            Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
            Transferable contents = clipboard.getContents(null);
            if (contents != null && contents.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                return (String) contents.getTransferData(DataFlavor.stringFlavor);
            }
        } catch (Throwable ignored) {
            // Clipboard unavailable.
        }
        return null;
    }
}
