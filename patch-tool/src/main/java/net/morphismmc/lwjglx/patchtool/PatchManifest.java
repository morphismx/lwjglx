package net.morphismmc.lwjglx.patchtool;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.Unmodifiable;
import org.jspecify.annotations.Nullable;

/**
 * Codec for {@code lwjglx/patch.index}: maps each target class internal name to the SHA-256 digest
 * of its pre-baked {@link ClassPatcher.BakedPatch} ({@code target=sha256}).
 */
public final class PatchManifest {

    public static final String INDEX_RESOURCE = "lwjglx/patch.index";
    public static final String PATCH_PREFIX = "lwjglx/patches/";

    private static final Pattern LINE_BREAK = Pattern.compile("\\R");

    private PatchManifest() {}

    @Contract(pure = true)
    public static String patchResourcePath(String targetInternalName) {
        return PATCH_PREFIX + targetInternalName + ".class";
    }

    public static @Unmodifiable Map<String, String> read(@Nullable String text) {
        if (text == null || text.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> manifest = new LinkedHashMap<>();
        for (String rawLine : LINE_BREAK.split(text, -1)) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0 || eq == line.length() - 1) {
                throw new IllegalStateException("Malformed patch.index line: " + line);
            }
            String target = line.substring(0, eq).trim();
            String digest = line.substring(eq + 1).trim();
            if (target.isEmpty() || digest.isEmpty()) {
                throw new IllegalStateException("Malformed patch.index line: " + line);
            }
            manifest.put(target, digest);
        }
        return Collections.unmodifiableMap(manifest);
    }

    public static String write(Map<String, String> manifest) {
        StringBuilder out = new StringBuilder();
        out.append("# target internal name = pre-baked patch SHA-256 digest\n");
        for (Map.Entry<String, String> entry : manifest.entrySet()) {
            String key = validateToken("target", entry.getKey());
            String value = validateToken("digest", entry.getValue());
            out.append(key).append('=').append(value).append('\n');
        }
        return out.toString();
    }

    @Contract("_, null -> fail")
    private static String validateToken(String kind, @Nullable String value) {
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException("patch.index " + kind + " must not be empty");
        }
        if (value.indexOf('=') >= 0 || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("Illegal character in patch.index " + kind + ": " + value);
        }
        return value;
    }
}
