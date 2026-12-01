package net.morphismmc.lwjglx.patchtool;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.UnmodifiableView;
import org.jspecify.annotations.Nullable;

/**
 * Shared loader and cache for pre-baked {@code /lwjglx/patches/**} bytecode patches. Used at
 * runtime by {@code LWJGLXTransformer}, at build time by {@code verifyCoverage} and {@code
 * patchJars}, and by tests.
 */
public final class PatchApplier {

    @FunctionalInterface
    public interface PatchSource {
        byte @Nullable [] read(String resourcePath) throws IOException;
    }

    private final Map<String, String> digestByTarget;
    private final @UnmodifiableView Set<String> targets;
    private final PatchSource source;
    private final Map<String, byte[]> bakedPatches = new ConcurrentHashMap<>();

    private PatchApplier(Map<String, String> digestByTarget, PatchSource source) {
        this.digestByTarget = digestByTarget;
        this.targets = Collections.unmodifiableSet(digestByTarget.keySet());
        this.source = source;
    }

    @Contract("_ -> new")
    public static PatchApplier fromClassLoader(@Nullable ClassLoader loader) {
        ClassLoader effective = loader != null ? loader : PatchApplier.class.getClassLoader();
        ClassLoader resolved = effective != null ? effective : ClassLoader.getSystemClassLoader();
        PatchSource source = path -> {
            try (InputStream in = resolved.getResourceAsStream(path)) {
                return in == null ? null : readAllBytes(in);
            }
        };
        return fromSource(source, "classpath:" + PatchManifest.INDEX_RESOURCE);
    }

    @Contract("_ -> new")
    public static PatchApplier fromDirectory(Path rootDir) {
        PatchSource source = path -> {
            Path resolved = rootDir.resolve(path);
            return Files.isRegularFile(resolved) ? Files.readAllBytes(resolved) : null;
        };
        return fromSource(source, rootDir.resolve(PatchManifest.INDEX_RESOURCE).toString());
    }

    @Contract("_, _ -> new")
    public static PatchApplier fromSource(PatchSource source, String locationDesc) {
        try {
            byte[] bytes = source.read(PatchManifest.INDEX_RESOURCE);
            if (bytes == null) {
                throw new IllegalStateException("Missing lwjglx patch manifest: " + locationDesc);
            }
            Map<String, String> manifest = PatchManifest.read(new String(bytes, StandardCharsets.UTF_8));
            return new PatchApplier(manifest, source);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read lwjglx patch manifest: " + locationDesc, e);
        }
    }

    @Contract("null -> false")
    public boolean handles(@Nullable String internalName) {
        return internalName != null && digestByTarget.containsKey(internalName);
    }

    public @UnmodifiableView Set<String> targets() {
        return targets;
    }

    public @Nullable String expectedDigest(String internalName) {
        return digestByTarget.get(internalName);
    }

    public byte[] apply(String internalName, byte[] classBytes) {
        return apply(internalName, classBytes, (ClassLoader) null);
    }

    public byte[] apply(String internalName, byte[] classBytes, @Nullable ClassLoader targetLoader) {
        String expectedDigest = digestByTarget.get(internalName);
        if (expectedDigest == null) {
            return classBytes;
        }
        return ClassPatcher.merge(internalName, classBytes, bakedPatchFor(internalName), expectedDigest, targetLoader);
    }

    public byte[] apply(String internalName, byte[] classBytes, BiPredicate<String, String> superConstructorExists) {
        String expectedDigest = digestByTarget.get(internalName);
        if (expectedDigest == null) {
            return classBytes;
        }
        return ClassPatcher.merge(
                internalName, classBytes, bakedPatchFor(internalName), expectedDigest, superConstructorExists);
    }

    private byte[] bakedPatchFor(String targetInternalName) {
        byte[] cached = bakedPatches.get(targetInternalName);
        if (cached != null) {
            return cached;
        }
        String path = PatchManifest.patchResourcePath(targetInternalName);
        byte[] loaded;
        try {
            loaded = source.read(path);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read lwjglx baked patch: " + path, e);
        }
        if (loaded == null) {
            throw new IllegalStateException("Missing lwjglx baked patch: " + path);
        }
        byte[] prev = bakedPatches.putIfAbsent(targetInternalName, loaded);
        return prev != null ? prev : loaded;
    }

    private static byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }
}
