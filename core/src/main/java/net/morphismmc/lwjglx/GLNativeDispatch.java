package net.morphismmc.lwjglx;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.FunctionProvider;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Pointer;
import org.lwjgl.system.libffi.FFICIF;
import org.lwjgl.system.libffi.FFIType;
import org.lwjgl.system.libffi.LibFFI;

/**
 * Runtime native dispatch backing Tier 4 {@code REBIND} shims and Tier 5 {@code
 * ContextCapabilities} initialization: mapped buffer wrapping, {@code glGet*Pointerv} trampoline,
 * static-indexed {@code libffi} fallback, and driver extension / symbol resolution.
 */
public final class GLNativeDispatch {

    private static final String FFI_DESCRIPTORS_RESOURCE = "/lwjglx/ffi-descriptors.txt";

    private static final class FfiEntry {
        final FFICIF cif;

        @SuppressWarnings("unused")
        final @Nullable PointerBuffer argTypes;

        final char[] argSorts;
        final char returnSort;

        FfiEntry(FFICIF cif, @Nullable PointerBuffer argTypes, char[] argSorts, char returnSort) {
            this.cif = cif;
            this.argTypes = argTypes;
            this.argSorts = argSorts;
            this.returnSort = returnSort;
        }
    }

    private static final class FfiTableHolder {
        static final @Nullable FfiEntry[] TABLE = loadFfiTable();
    }

    private GLNativeDispatch() {}

    /**
     * Wraps a mapped OpenGL buffer pointer into a direct {@link ByteBuffer}, optionally reusing
     * {@code oldBuffer} when it points to the same region and capacity.
     */
    public static @Nullable ByteBuffer mapped(long address, long length, @Nullable ByteBuffer oldBuffer) {
        if (address == 0L) {
            return null;
        }
        if (length < 0L || length > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid mapped buffer length: " + length);
        }
        int intLength = (int) length;
        if (oldBuffer != null
                && oldBuffer.isDirect()
                && MemoryUtil.memAddress0(oldBuffer) == address
                && oldBuffer.capacity() == intLength) {
            oldBuffer.clear();
            oldBuffer.order(ByteOrder.nativeOrder());
            return oldBuffer;
        }
        return MemoryUtil.memByteBuffer(address, intLength);
    }

    /**
     * Trampoline for {@code void glGet*Pointerv(GLenum target, GLenum pname, GLvoid **params)}
     * returning the queried pointer as a sized direct {@link ByteBuffer}.
     */
    public static @Nullable ByteBuffer getPointerv(int target, int pname, long resultSize, long functionPointer) {
        if (functionPointer == 0L) {
            throw new IllegalStateException("OpenGL function pointer is NULL");
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer out = stack.callocPointer(1);
            JNI.callPV(target, pname, MemoryUtil.memAddress(out), functionPointer);
            return NativeViews.byteBufferSafe(out.get(0), resultSize);
        }
    }

    /**
     * Invokes a native OpenGL function via pre-built static {@code libffi} call interface indexed
     * by {@code cifId} from {@code /lwjglx/ffi-descriptors.txt}.
     */
    public static long ffi(long functionPointer, int cifId, long[] args) {
        if (functionPointer == 0L) {
            throw new IllegalStateException("OpenGL function pointer is NULL");
        }
        @Nullable FfiEntry[] table = FfiTableHolder.TABLE;
        if (cifId < 0 || cifId >= table.length) {
            throw new IllegalArgumentException("Invalid libffi cifId: " + cifId);
        }
        FfiEntry entry = table[cifId];
        if (entry == null) {
            throw new IllegalStateException("No libffi descriptor registered for cifId: " + cifId);
        }
        int count = entry.argSorts.length;
        if (args.length != count) {
            throw new IllegalArgumentException(
                    "Expected " + count + " libffi argument(s) for cifId " + cifId + ", got " + args.length);
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer argPtrs = count > 0 ? stack.mallocPointer(count) : null;
            if (argPtrs != null) {
                ByteBuffer argStorage = stack.malloc(count * 8);
                long baseAddr = MemoryUtil.memAddress(argStorage);
                for (int i = 0; i < count; i++) {
                    int offset = i * 8;
                    long raw = args[i];
                    switch (entry.argSorts[i]) {
                        case 'Z':
                        case 'B':
                            argStorage.put(offset, (byte) raw);
                            break;
                        case 'C':
                        case 'S':
                            argStorage.putShort(offset, (short) raw);
                            break;
                        case 'I':
                            argStorage.putInt(offset, (int) raw);
                            break;
                        case 'J':
                            argStorage.putLong(offset, raw);
                            break;
                        case 'F':
                            argStorage.putFloat(offset, Float.intBitsToFloat((int) raw));
                            break;
                        case 'D':
                            argStorage.putDouble(offset, Double.longBitsToDouble(raw));
                            break;
                        default:
                            throw new IllegalStateException("Unsupported libffi arg sort: " + entry.argSorts[i]);
                    }
                    argPtrs.put(i, baseAddr + offset);
                }
            }

            ByteBuffer rvalue = entry.returnSort == 'V' ? null : stack.calloc(8);
            LibFFI.ffi_call(entry.cif, functionPointer, rvalue, argPtrs);
            if (rvalue == null) {
                return 0L;
            }
            switch (entry.returnSort) {
                case 'Z':
                case 'B':
                case 'C':
                case 'S':
                case 'I':
                    return Pointer.POINTER_SIZE == 8 ? rvalue.getLong(0) : (rvalue.getInt(0) & 0xFFFFFFFFL);
                case 'J':
                    return rvalue.getLong(0);
                case 'F':
                    return Float.floatToRawIntBits(rvalue.getFloat(0)) & 0xFFFFFFFFL;
                case 'D':
                    return Double.doubleToRawLongBits(rvalue.getDouble(0));
                default:
                    throw new IllegalStateException("Unsupported libffi return sort: " + entry.returnSort);
            }
        }
    }

    /**
     * Queries the active OpenGL context's advertised extension set using {@code glGetStringi} on
     * OpenGL 3.0+ (Core-Profile safe) and {@code glGetString(GL_EXTENSIONS)} on older contexts.
     */
    public static Set<String> queryDriverExtensions(@Nullable GLCapabilities caps) {
        if (caps == null) {
            return Collections.emptySet();
        }
        Set<String> result = new HashSet<>();
        if (caps.OpenGL30 && caps.glGetStringi != 0L) {
            int count = GL11.glGetInteger(GL30.GL_NUM_EXTENSIONS);
            for (int i = 0; i < count; i++) {
                String ext = GL30.glGetStringi(GL11.GL_EXTENSIONS, i);
                if (ext != null && !ext.isEmpty()) {
                    result.add(ext);
                }
            }
        } else if (caps.glGetString != 0L) {
            String raw = GL11.glGetString(GL11.GL_EXTENSIONS);
            if (raw != null && !raw.isEmpty()) {
                addWhitespaceTokens(raw, result);
            }
        }
        return Collections.unmodifiableSet(result);
    }

    /** Resolves an OpenGL function address from {@code provider}, returning {@code 0L} on miss. */
    public static long getFunctionAddress(@Nullable FunctionProvider provider, String functionName) {
        if (provider == null) {
            return 0L;
        }
        return provider.getFunctionAddress(functionName);
    }

    private static void addWhitespaceTokens(String raw, Set<String> out) {
        int len = raw.length();
        int start = 0;
        while (start < len) {
            while (start < len && Character.isWhitespace(raw.charAt(start))) {
                start++;
            }
            int end = start;
            while (end < len && !Character.isWhitespace(raw.charAt(end))) {
                end++;
            }
            if (end > start) {
                out.add(raw.substring(start, end));
            }
            start = end;
        }
    }

    private static @Nullable FfiEntry[] loadFfiTable() {
        InputStream in = GLNativeDispatch.class.getResourceAsStream(FFI_DESCRIPTORS_RESOURCE);
        if (in == null) {
            return new @Nullable FfiEntry[0];
        }
        TreeMap<Integer, String> byId = new TreeMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                int eq = trimmed.indexOf('=');
                if (eq <= 0 || eq == trimmed.length() - 1) {
                    throw new IllegalStateException("Malformed libffi descriptor entry: " + trimmed);
                }
                int id = Integer.parseInt(trimmed.substring(0, eq).trim());
                String desc = trimmed.substring(eq + 1).trim();
                byId.put(id, desc);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read " + FFI_DESCRIPTORS_RESOURCE, e);
        }

        if (byId.isEmpty()) {
            return new @Nullable FfiEntry[0];
        }
        int maxId = byId.lastKey();
        @Nullable FfiEntry[] table = new @Nullable FfiEntry[maxId + 1];
        for (Map.Entry<Integer, String> entry : byId.entrySet()) {
            table[entry.getKey()] = prepareCif(entry.getValue());
        }
        return table;
    }

    private static FfiEntry prepareCif(String jvmDescriptor) {
        int closeParen = jvmDescriptor.indexOf(')');
        if (!jvmDescriptor.startsWith("(") || closeParen < 2 || closeParen != jvmDescriptor.length() - 2) {
            throw new IllegalArgumentException("Invalid REBIND libffi descriptor: " + jvmDescriptor);
        }
        String allParams = jvmDescriptor.substring(1, closeParen);
        if (allParams.charAt(allParams.length() - 1) != 'J') {
            throw new IllegalArgumentException(
                    "REBIND libffi descriptor must end with trailing long function_pointer: " + jvmDescriptor);
        }
        // Strip trailing `J` (function_pointer).
        int cArgCount = allParams.length() - 1;
        char[] argSorts = new char[cArgCount];
        for (int i = 0; i < cArgCount; i++) {
            argSorts[i] = allParams.charAt(i);
        }
        char returnSort = jvmDescriptor.charAt(closeParen + 1);

        FFICIF cif = FFICIF.calloc();
        PointerBuffer argTypes = cArgCount > 0 ? MemoryUtil.memAllocPointer(cArgCount) : null;
        if (argTypes != null) {
            for (int i = 0; i < cArgCount; i++) {
                argTypes.put(i, ffiTypeFor(argSorts[i]));
            }
            argTypes.flip();
        }
        int status = LibFFI.ffi_prep_cif(cif, LibFFI.FFI_DEFAULT_ABI, ffiTypeFor(returnSort), argTypes);
        if (status != LibFFI.FFI_OK) {
            cif.free();
            if (argTypes != null) {
                MemoryUtil.memFree(argTypes);
            }
            throw new IllegalStateException(
                    "ffi_prep_cif failed with status " + status + " for descriptor " + jvmDescriptor);
        }
        return new FfiEntry(cif, argTypes, argSorts, returnSort);
    }

    private static FFIType ffiTypeFor(char sort) {
        switch (sort) {
            case 'V':
                return LibFFI.ffi_type_void;
            case 'Z':
                return LibFFI.ffi_type_uint8;
            case 'B':
                return LibFFI.ffi_type_sint8;
            case 'C':
                return LibFFI.ffi_type_uint16;
            case 'S':
                return LibFFI.ffi_type_sint16;
            case 'I':
                return LibFFI.ffi_type_sint32;
            case 'J':
                return LibFFI.ffi_type_uint64;
            case 'F':
                return LibFFI.ffi_type_float;
            case 'D':
                return LibFFI.ffi_type_double;
            default:
                throw new IllegalArgumentException("Unsupported libffi type sort: " + sort);
        }
    }
}
