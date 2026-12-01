package net.morphismmc.lwjglx.patchtool.cli;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiPredicate;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.morphismmc.lwjglx.patchtool.ClassPatcher;
import net.morphismmc.lwjglx.patchtool.PatchApplier;
import net.morphismmc.lwjglx.patchtool.PatchManifest;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * Isolated build-time CLI entry point powered by Picocli and invoked by {@code build-logic} tasks
 * via {@code JavaExec}. Supports native {@code @argfile} expansion to avoid command-line length
 * limits on Windows.
 */
@Command(
        name = "patch-tool",
        mixinStandardHelpOptions = true,
        description = "LWJGLX build-time bytecode patch baker, merger, verifier, and offline jar patcher.")
public final class PatchToolCli {

    private static final String JAVA_LANG_OBJECT = "java/lang/Object";
    private static final FileTime FIXED_ZIP_TIME = FileTime.fromMillis(318211200000L); // 1980-02-01T00:00:00Z
    private static final Pattern MR_VERSION_ENTRY = Pattern.compile("^META-INF/versions/(\\d+)/(.+)$");

    public static void main(String[] args) {
        int exitCode = execute(args);
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    public static int execute(String... args) {
        return new CommandLine(new PatchToolCli()).execute(args);
    }

    @Command(name = "bake", mixinStandardHelpOptions = true, description = "1:1 pre-bake ordered patch classes.")
    public int bakeCommand(
            @Option(
                            names = {"-o", "--output-dir"},
                            required = true,
                            description = "Output directory receiving lwjglx/patches/** and lwjglx/patch.index.")
                    Path outputDir,
            @Option(
                            names = {"-s", "--spec"},
                            required = true,
                            description =
                                    "Bake specification file listing targets, ordered patches, and member origins.")
                    Path specFile,
            @Option(
                            names = {"--api-annotation-desc"},
                            description = "Optional JVM descriptor for API provenance annotation (e.g. @LWJGL2Api).")
                    @Nullable
                    String apiAnnotationDesc)
            throws IOException {
        runBake(outputDir, specFile, apiAnnotationDesc);
        return 0;
    }

    @Command(
            name = "merge",
            mixinStandardHelpOptions = true,
            description = "Merge baked patches onto target classes from jars or directories.")
    public int mergeCommand(
            @Option(
                            names = {"-b", "--baked-dir"},
                            required = true,
                            description = "Directory containing lwjglx/patch.index and lwjglx/patches/**.")
                    Path bakedDir,
            @Option(
                            names = {"-o", "--output-dir"},
                            required = true,
                            description = "Output directory for merged .class files.")
                    Path outputDir,
            @Option(
                            names = {"-i", "--input"},
                            required = true,
                            description = "Input jar or directory containing target classes.")
                    List<Path> inputs,
            @Option(
                            names = {"-S", "--super"},
                            description = "Additional jar or directory used for superclass constructor lookup.")
                    @Nullable
                    List<Path> supers)
            throws IOException {
        runMerge(bakedDir, outputDir, inputs, supers != null ? supers : List.of());
        return 0;
    }

    @Command(
            name = "patch-jars",
            mixinStandardHelpOptions = true,
            description = "Produce deterministic Multi-Release offline pre-patched LWJGL 3 jars.")
    public int patchJarsCommand(
            @Option(
                            names = {"-b", "--baked-dir"},
                            required = true,
                            description = "Directory containing lwjglx/patch.index and lwjglx/patches/**.")
                    Path bakedDir,
            @Option(
                            names = {"-o", "--output-dir"},
                            required = true,
                            description = "Output directory for lwjglx-patched-*.jar files.")
                    Path outputDir,
            @Option(
                            names = {"-j", "--input-jar"},
                            required = true,
                            description = "LWJGL 3 jar(s) to patch.")
                    List<Path> inputJars,
            @Option(
                            names = {"-S", "--super"},
                            description = "Additional jar or directory used for superclass constructor lookup.")
                    @Nullable
                    List<Path> superPaths,
            @Option(
                            names = {"-n", "--notice"},
                            description = "Optional NOTICE file bundled into META-INF/NOTICE.")
                    @Nullable
                    Path noticeFile)
            throws IOException {
        runPatchJars(bakedDir, outputDir, inputJars, superPaths != null ? superPaths : List.of(), noticeFile);
        return 0;
    }

    @Command(
            name = "verify-ctors",
            mixinStandardHelpOptions = true,
            description = "Verify @PatchConstructor delegation chains via ClassPatcher.findDelegationInit.")
    public int verifyCtorsCommand(
            @Option(
                            names = {"-p", "--patch"},
                            required = true,
                            description = "Patch .class file(s) to verify.")
                    List<Path> patchFiles)
            throws IOException {
        runVerifyCtors(patchFiles);
        return 0;
    }

    public static void runBake(Path outputDir, Path specFile, @Nullable String apiAnnotationDesc) throws IOException {
        List<String> lines = Files.readAllLines(specFile, StandardCharsets.UTF_8);
        String effectiveApiAnnotationDesc =
                (apiAnnotationDesc != null && !apiAnnotationDesc.isEmpty()) ? apiAnnotationDesc : null;

        List<BakeTarget> targets = new ArrayList<>();
        BakeTarget current = null;

        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("TARGET\t")) {
                String[] parts = line.split("\t", -1);
                if (parts.length < 2) {
                    throw new IllegalArgumentException("Malformed TARGET line: " + line);
                }
                String targetName = parts[1];
                String restoredSuper = (parts.length >= 3 && !parts[2].isEmpty()) ? parts[2] : null;
                current = new BakeTarget(targetName, restoredSuper);
                targets.add(current);
            } else if (line.startsWith("PATCH\t")) {
                if (current == null) {
                    throw new IllegalArgumentException("PATCH line outside TARGET block: " + line);
                }
                current.patchFiles.add(Path.of(line.substring("PATCH\t".length())));
            } else if (line.startsWith("VERSION\t")) {
                if (current == null) {
                    throw new IllegalArgumentException("VERSION line outside TARGET block: " + line);
                }
                String[] parts = line.split("\t", -1);
                if (parts.length < 3) {
                    throw new IllegalArgumentException("Malformed VERSION line: " + line);
                }
                List<String> versions = new ArrayList<>();
                for (String token : parts[2].split(",", -1)) {
                    String trimmed = token.trim();
                    if (!trimmed.isEmpty()) {
                        versions.add(trimmed);
                    }
                }
                current.memberVersions.put(parts[1], versions);
            } else if ("END".equals(line)) {
                current = null;
            } else {
                throw new IllegalArgumentException("Unexpected line in bake spec: " + line);
            }
        }

        Files.createDirectories(outputDir);
        Map<String, String> manifest = new TreeMap<>();
        for (BakeTarget target : targets) {
            List<byte[]> orderedBytes = new ArrayList<>(target.patchFiles.size());
            for (Path patchFile : target.patchFiles) {
                orderedBytes.add(Files.readAllBytes(patchFile));
            }
            ClassPatcher.MemberVersionLookup lookup =
                    target.memberVersions.isEmpty() ? null : target.memberVersions::get;
            ClassPatcher.BakedPatch baked = ClassPatcher.bake(
                    target.targetInternalName,
                    orderedBytes,
                    target.restoredSuperName,
                    effectiveApiAnnotationDesc,
                    lookup);

            Path outClass = outputDir.resolve(PatchManifest.patchResourcePath(target.targetInternalName));
            Path parent = outClass.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.write(outClass, baked.bytes());
            manifest.put(target.targetInternalName, baked.digest());
        }

        Path indexPath = outputDir.resolve(PatchManifest.INDEX_RESOURCE);
        Path indexParent = indexPath.getParent();
        if (indexParent != null) {
            Files.createDirectories(indexParent);
        }
        Files.writeString(indexPath, PatchManifest.write(manifest), StandardCharsets.UTF_8);
    }

    public static void runMerge(Path bakedDir, Path outputDir, List<Path> inputs, List<Path> supers)
            throws IOException {
        PatchApplier applier = PatchApplier.fromDirectory(bakedDir);
        List<Path> allClasspath = new ArrayList<>(inputs.size() + supers.size());
        allClasspath.addAll(inputs);
        allClasspath.addAll(supers);

        MultiReleaseCtorIndex ctorIndex = MultiReleaseCtorIndex.build(allClasspath);
        BiPredicate<String, String> superCheck = ctorIndex.predicateForRelease(21);
        Map<String, byte[]> inputClasses = readClasses(inputs, 21);

        Files.createDirectories(outputDir);
        for (String target : applier.targets()) {
            byte[] raw = inputClasses.get(target);
            if (raw == null) {
                throw new IllegalStateException("Target class not found on input classpath: " + target);
            }
            byte[] merged = applier.apply(target, raw, superCheck);
            Path outClass = outputDir.resolve(target + ".class");
            Path parent = outClass.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.write(outClass, merged);
        }
    }

    public static void runPatchJars(
            Path bakedDir, Path outputDir, List<Path> inputJars, List<Path> superPaths, @Nullable Path noticeFile)
            throws IOException {
        PatchApplier applier = PatchApplier.fromDirectory(bakedDir);
        List<Path> allForSupers = new ArrayList<>(inputJars.size() + superPaths.size());
        allForSupers.addAll(inputJars);
        allForSupers.addAll(superPaths);
        MultiReleaseCtorIndex ctorIndex = MultiReleaseCtorIndex.build(allForSupers);

        byte @Nullable [] noticeBytes =
                (noticeFile != null && Files.isRegularFile(noticeFile)) ? Files.readAllBytes(noticeFile) : null;

        Files.createDirectories(outputDir);
        for (Path inputJar : inputJars) {
            if (!Files.isRegularFile(inputJar)) {
                continue;
            }
            patchSingleJar(inputJar, outputDir, applier, ctorIndex, noticeBytes);
        }
    }

    private static void patchSingleJar(
            Path inputJar,
            Path outputDir,
            PatchApplier applier,
            MultiReleaseCtorIndex ctorIndex,
            byte @Nullable [] noticeBytes)
            throws IOException {
        Map<String, byte[]> entries = new TreeMap<>();
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        int patchedCount = 0;

        try (JarFile jf = new JarFile(inputJar.toFile(), false)) {
            Manifest original = jf.getManifest();
            if (original != null) {
                for (Map.Entry<Object, Object> e : original.getMainAttributes().entrySet()) {
                    manifest.getMainAttributes().put(e.getKey(), e.getValue());
                }
                for (Map.Entry<String, Attributes> e : original.getEntries().entrySet()) {
                    Attributes cleaned = new Attributes();
                    for (Map.Entry<Object, Object> attr : e.getValue().entrySet()) {
                        String key = attr.getKey().toString();
                        if (!key.endsWith("-Digest")) {
                            cleaned.put(attr.getKey(), attr.getValue());
                        }
                    }
                    if (!cleaned.isEmpty()) {
                        manifest.getEntries().put(e.getKey(), cleaned);
                    }
                }
            }

            Enumeration<JarEntry> en = jf.entries();
            while (en.hasMoreElements()) {
                JarEntry je = en.nextElement();
                String name = je.getName();
                if (je.isDirectory() || JarFile.MANIFEST_NAME.equals(name) || isSignatureEntry(name)) {
                    continue;
                }
                byte[] data;
                try (InputStream in = jf.getInputStream(je)) {
                    data = in.readAllBytes();
                }

                if (name.endsWith(".class")) {
                    int release = 8;
                    String logicalPath = name;
                    Matcher m = MR_VERSION_ENTRY.matcher(name);
                    if (m.matches()) {
                        release = Integer.parseInt(m.group(1));
                        logicalPath = m.group(2);
                    }
                    String internalName = logicalPath.substring(0, logicalPath.length() - ".class".length());
                    if (applier.handles(internalName)) {
                        data = applier.apply(internalName, data, ctorIndex.predicateForRelease(release));
                        patchedCount++;
                    }
                }
                entries.put(name, data);
            }
        }

        if (patchedCount == 0) {
            return;
        }

        manifest.getMainAttributes().putValue("LWJGLX-Patched", "true");
        manifest.getMainAttributes().putValue("LWJGLX-Patched-Classes", Integer.toString(patchedCount));
        if (noticeBytes != null) {
            entries.putIfAbsent("META-INF/NOTICE", noticeBytes);
        }

        Path fileName = inputJar.getFileName();
        String baseName = fileName != null ? fileName.toString() : "input.jar";
        Path outJar = outputDir.resolve("lwjglx-patched-" + baseName);

        ByteArrayOutputStream manifestOut = new ByteArrayOutputStream();
        manifest.write(manifestOut);

        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(outJar))) {
            writeDeterministicEntry(jos, JarFile.MANIFEST_NAME, manifestOut.toByteArray());
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                writeDeterministicEntry(jos, e.getKey(), e.getValue());
            }
        }
    }

    private static void writeDeterministicEntry(JarOutputStream jos, String name, byte[] bytes) throws IOException {
        JarEntry entry = new JarEntry(name);
        entry.setLastModifiedTime(FIXED_ZIP_TIME);
        jos.putNextEntry(entry);
        jos.write(bytes);
        jos.closeEntry();
    }

    private static boolean isSignatureEntry(String name) {
        String upper = name.toUpperCase(Locale.ROOT);
        if (!upper.startsWith("META-INF/") || upper.indexOf('/', "META-INF/".length()) >= 0) {
            return false;
        }
        return upper.endsWith(".SF") || upper.endsWith(".DSA") || upper.endsWith(".RSA") || upper.endsWith(".EC");
    }

    public static void runVerifyCtors(List<Path> patchFiles) throws IOException {
        List<String> errors = new ArrayList<>();

        for (Path classFile : patchFiles) {
            ClassNode node = new ClassNode();
            new ClassReader(Files.readAllBytes(classFile)).accept(node, 0);

            for (MethodNode method : node.methods) {
                if (!"<init>".equals(method.name)) {
                    continue;
                }
                boolean hasPatchCtor = hasAnnotation(method.invisibleAnnotations, ClassPatcher.PATCH_CTOR_DESC)
                        || hasAnnotation(method.visibleAnnotations, ClassPatcher.PATCH_CTOR_DESC);
                boolean isPublicOrProtected = (method.access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED)) != 0
                        && (method.access & Opcodes.ACC_SYNTHETIC) == 0;

                if (isPublicOrProtected && !hasPatchCtor) {
                    errors.add(node.name
                            + ".<init>"
                            + method.desc
                            + ": public/protected constructor must be annotated with @PatchConstructor");
                }
                if (hasPatchCtor) {
                    try {
                        MethodInsnNode delegation = ClassPatcher.findDelegationInit(method);
                        if (delegation == null) {
                            errors.add(node.name
                                    + ".<init>"
                                    + method.desc
                                    + ": @PatchConstructor has no delegation <init> on uninitializedThis");
                        }
                    } catch (RuntimeException ex) {
                        errors.add(node.name + ".<init>" + method.desc + ": " + ex.getMessage());
                    }
                }
            }
        }

        if (!errors.isEmpty()) {
            for (String error : errors) {
                System.err.println("[verify-ctors] " + error);
            }
            throw new IllegalStateException(
                    "Patch constructor verification failed with " + errors.size() + " error(s)");
        }
    }

    private static boolean hasAnnotation(@Nullable List<AnnotationNode> annotations, String desc) {
        if (annotations == null) {
            return false;
        }
        for (AnnotationNode a : annotations) {
            if (desc.equals(a.desc)) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, byte[]> readClasses(List<Path> entries, int maxRelease) throws IOException {
        Map<String, byte[]> result = new LinkedHashMap<>();
        for (Path entry : entries) {
            if (!Files.exists(entry)) {
                continue;
            }
            Map<String, VersionedBytes> best = new TreeMap<>();
            if (Files.isDirectory(entry)) {
                try (var walk = Files.walk(entry)) {
                    for (Path file : walk.filter(Files::isRegularFile).toList()) {
                        String rel = entry.relativize(file).toString().replace('\\', '/');
                        collectVersionedClass(rel, () -> Files.readAllBytes(file), maxRelease, best);
                    }
                }
            } else if (entry.toString().endsWith(".jar")) {
                try (JarFile jf = new JarFile(entry.toFile(), false)) {
                    Enumeration<JarEntry> en = jf.entries();
                    while (en.hasMoreElements()) {
                        JarEntry je = en.nextElement();
                        if (je.isDirectory()) {
                            continue;
                        }
                        collectVersionedClass(
                                je.getName(),
                                () -> {
                                    try (InputStream in = jf.getInputStream(je)) {
                                        return in.readAllBytes();
                                    }
                                },
                                maxRelease,
                                best);
                    }
                }
            }
            for (Map.Entry<String, VersionedBytes> e : best.entrySet()) {
                result.putIfAbsent(e.getKey(), e.getValue().bytes);
            }
        }
        return result;
    }

    @FunctionalInterface
    private interface ByteSupplier {
        byte[] get() throws IOException;
    }

    private static void collectVersionedClass(
            String entryName, ByteSupplier reader, int maxRelease, Map<String, VersionedBytes> best)
            throws IOException {
        if (!entryName.endsWith(".class")) {
            return;
        }
        int release = 8;
        String logical = entryName;
        Matcher m = MR_VERSION_ENTRY.matcher(entryName);
        if (m.matches()) {
            release = Integer.parseInt(m.group(1));
            if (release > maxRelease) {
                return;
            }
            logical = m.group(2);
        }
        if (logical.equals("module-info.class") || logical.endsWith("/module-info.class")) {
            return;
        }
        String internalName = logical.substring(0, logical.length() - ".class".length());
        VersionedBytes prev = best.get(internalName);
        if (prev == null || prev.release < release) {
            best.put(internalName, new VersionedBytes(release, reader.get()));
        }
    }

    private static final class VersionedBytes {
        final int release;
        final byte[] bytes;

        VersionedBytes(int release, byte[] bytes) {
            this.release = release;
            this.bytes = bytes;
        }
    }

    private static final class BakeTarget {
        final String targetInternalName;
        final @Nullable String restoredSuperName;
        final List<Path> patchFiles = new ArrayList<>();
        final Map<String, List<String>> memberVersions = new LinkedHashMap<>();

        BakeTarget(String targetInternalName, @Nullable String restoredSuperName) {
            this.targetInternalName = targetInternalName;
            this.restoredSuperName = restoredSuperName;
        }
    }

    /**
     * Multi-Release ASM-only constructor lookup index (zero {@code Class.forName}) supporting
     * release-scoped resolution for base (Java 8) and {@code META-INF/versions/<N>/} entries.
     */
    private static final class MultiReleaseCtorIndex {
        // internalName -> sorted release -> constructor descriptors
        private final Map<String, NavigableMap<Integer, Set<String>>> ctorsByClassAndRelease;
        private final Map<String, Set<String>> platformCache = new HashMap<>();

        private MultiReleaseCtorIndex(Map<String, NavigableMap<Integer, Set<String>>> ctorsByClassAndRelease) {
            this.ctorsByClassAndRelease = ctorsByClassAndRelease;
        }

        static MultiReleaseCtorIndex build(List<Path> classpathEntries) throws IOException {
            Map<String, NavigableMap<Integer, Set<String>>> map = new HashMap<>();
            for (Path entry : classpathEntries) {
                if (!Files.exists(entry)) {
                    continue;
                }
                if (Files.isDirectory(entry)) {
                    try (var walk = Files.walk(entry)) {
                        for (Path file : walk.filter(Files::isRegularFile).toList()) {
                            String rel = entry.relativize(file).toString().replace('\\', '/');
                            indexEntry(rel, () -> Files.readAllBytes(file), map);
                        }
                    }
                } else if (entry.toString().endsWith(".jar")) {
                    try (JarFile jf = new JarFile(entry.toFile(), false)) {
                        Enumeration<JarEntry> en = jf.entries();
                        while (en.hasMoreElements()) {
                            JarEntry je = en.nextElement();
                            if (je.isDirectory()) {
                                continue;
                            }
                            indexEntry(
                                    je.getName(),
                                    () -> {
                                        try (InputStream in = jf.getInputStream(je)) {
                                            return in.readAllBytes();
                                        }
                                    },
                                    map);
                        }
                    }
                }
            }
            return new MultiReleaseCtorIndex(map);
        }

        private static void indexEntry(
                String entryName, ByteSupplier bytesSupplier, Map<String, NavigableMap<Integer, Set<String>>> out)
                throws IOException {
            if (!entryName.endsWith(".class")) {
                return;
            }
            int release = 8;
            String logical = entryName;
            Matcher m = MR_VERSION_ENTRY.matcher(entryName);
            if (m.matches()) {
                release = Integer.parseInt(m.group(1));
                logical = m.group(2);
            }
            if (logical.equals("module-info.class") || logical.endsWith("/module-info.class")) {
                return;
            }
            String internalName = logical.substring(0, logical.length() - ".class".length());
            NavigableMap<Integer, Set<String>> perRelease = out.computeIfAbsent(internalName, k -> new TreeMap<>());
            if (!perRelease.containsKey(release)) {
                perRelease.put(release, extractCtors(bytesSupplier.get()));
            }
        }

        private static Set<String> extractCtors(byte[] bytes) {
            ClassNode node = new ClassNode();
            new ClassReader(bytes)
                    .accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            Set<String> ctors = new HashSet<>();
            for (MethodNode m : node.methods) {
                if ("<init>".equals(m.name)) {
                    ctors.add(m.desc);
                }
            }
            return ctors;
        }

        BiPredicate<String, String> predicateForRelease(int release) {
            return (superInternalName, desc) -> hasConstructor(superInternalName, desc, release);
        }

        private boolean hasConstructor(String superInternalName, String desc, int release) {
            if (JAVA_LANG_OBJECT.equals(superInternalName)) {
                return "()V".equals(desc);
            }
            NavigableMap<Integer, Set<String>> perRelease = ctorsByClassAndRelease.get(superInternalName);
            if (perRelease != null) {
                Map.Entry<Integer, Set<String>> floor = perRelease.floorEntry(release);
                if (floor != null) {
                    return floor.getValue().contains(desc);
                }
            }
            Set<String> platformCtors = platformCache.computeIfAbsent(superInternalName, this::readPlatformCtors);
            return platformCtors.contains(desc);
        }

        private Set<String> readPlatformCtors(String internalName) {
            try (InputStream in = ClassLoader.getPlatformClassLoader().getResourceAsStream(internalName + ".class")) {
                if (in == null) {
                    return Set.of();
                }
                return extractCtors(in.readAllBytes());
            } catch (IOException e) {
                return Set.of();
            }
        }
    }
}
