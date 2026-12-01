package net.morphismmc.lwjglx.tooling.graph

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

class ClassGraphTest {
    @Test
    fun `first entry wins and rawBytes returns defensive copy`(
        @TempDir tempDir: Path,
    ) {
        val dir1 = tempDir.resolve("cp1")
        val dir2 = tempDir.resolve("cp2")
        val missing = tempDir.resolve("does-not-exist")

        writeClass(
            dir1,
            "org/lwjgl/Foo",
            classBytes("org/lwjgl/Foo") { cw ->
                cw
                    .visitField(
                        Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL,
                        "VER",
                        "I",
                        null,
                        1,
                    ).visitEnd()
            },
        )
        writeClass(
            dir2,
            "org/lwjgl/Foo",
            classBytes("org/lwjgl/Foo") { cw ->
                cw
                    .visitField(
                        Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL,
                        "VER",
                        "I",
                        null,
                        2,
                    ).visitEnd()
            },
        )

        val graph = ClassGraph.read(listOf(missing, dir1, dir2))
        val foo = checkNotNull(graph.nodes["org/lwjgl/Foo"])
        assertEquals(1, foo.fields.single().value)

        val copy1 = checkNotNull(graph.rawBytes("org/lwjgl/Foo"))
        val originalFirstByte = copy1[0]
        copy1[0] = (originalFirstByte.toInt() xor 0xFF).toByte()
        val copy2 = checkNotNull(graph.rawBytes("org/lwjgl/Foo"))
        assertEquals(originalFirstByte, copy2[0])
        assertNull(graph.rawBytes("org/lwjgl/Missing"))
    }

    @Test
    fun `multi release jar picks highest version up to 21 and skips module info`(
        @TempDir tempDir: Path,
    ) {
        val jarPath = tempDir.resolve("mr.jar")
        val baseBytes =
            classBytes("org/lwjgl/MrClass") { cw ->
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "RELEASE", "I", null, 8).visitEnd()
            }
        val v17Bytes =
            classBytes("org/lwjgl/MrClass") { cw ->
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "RELEASE", "I", null, 17).visitEnd()
            }
        val v21Bytes =
            classBytes("org/lwjgl/MrClass") { cw ->
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "RELEASE", "I", null, 21).visitEnd()
            }
        val v25Bytes =
            classBytes("org/lwjgl/MrClass") { cw ->
                cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "RELEASE", "I", null, 25).visitEnd()
            }
        val moduleInfo =
            ClassWriter(0)
                .apply {
                    visit(Opcodes.V9, Opcodes.ACC_MODULE, "module-info", null, null, null)
                    visitModule("org.lwjgl.test", 0, null).visitEnd()
                    visitEnd()
                }.toByteArray()

        JarOutputStream(Files.newOutputStream(jarPath)).use { jos ->
            putEntry(jos, "module-info.class", moduleInfo)
            putEntry(jos, "org/lwjgl/MrClass.class", baseBytes)
            putEntry(jos, "META-INF/versions/17/org/lwjgl/MrClass.class", v17Bytes)
            putEntry(jos, "META-INF/versions/21/org/lwjgl/MrClass.class", v21Bytes)
            putEntry(jos, "META-INF/versions/25/org/lwjgl/MrClass.class", v25Bytes)
        }

        val graph = ClassGraph.read(listOf(jarPath))
        assertEquals(setOf("org/lwjgl/MrClass"), graph.nodes.keys)
        assertEquals(
            21,
            graph.nodes
                .getValue("org/lwjgl/MrClass")
                .fields
                .single()
                .value,
        )
    }

    @Test
    fun `flattens supertypes methods fields refs and computes common super class`(
        @TempDir tempDir: Path,
    ) {
        val dir = tempDir.resolve("classes")
        writeClass(
            dir,
            "org/lwjgl/Iface",
            classBytes(
                name = "org/lwjgl/Iface",
                access = Opcodes.ACC_PUBLIC or Opcodes.ACC_INTERFACE or Opcodes.ACC_ABSTRACT,
            ) { cw ->
                cw
                    .visitField(
                        Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL,
                        "SHARED",
                        "I",
                        null,
                        10,
                    ).visitEnd()
                cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_ABSTRACT, "ifaceMethod", "()V", null, null).visitEnd()
            },
        )
        writeClass(
            dir,
            "org/lwjgl/Base",
            classBytes("org/lwjgl/Base") { cw ->
                cw
                    .visitField(
                        Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL,
                        "SHARED",
                        "I",
                        null,
                        20,
                    ).visitEnd()
                cw.visitField(Opcodes.ACC_PRIVATE, "secretField", "I", null, null).visitEnd()
                cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null).visitEnd()
                cw.visitMethod(Opcodes.ACC_PUBLIC, "inherited", "()I", null, null).visitEnd()
                cw.visitMethod(Opcodes.ACC_PUBLIC, "overridden", "()V", null, null).visitEnd()
                cw.visitMethod(Opcodes.ACC_PRIVATE, "secretMethod", "()V", null, null).visitEnd()
            },
        )
        writeClass(
            dir,
            "org/lwjgl/Sub",
            classBytes(
                name = "org/lwjgl/Sub",
                superName = "org/lwjgl/Base",
                interfaces = arrayOf("org/lwjgl/Iface"),
            ) { cw ->
                cw.visitMethod(Opcodes.ACC_PUBLIC, "overridden", "()V", null, null).visitEnd()
            },
        )

        val graph = ClassGraph.read(listOf(dir))
        val flat = checkNotNull(graph.flattened["org/lwjgl/Sub"])

        assertEquals(listOf("org/lwjgl/Base", "java/lang/Object", "org/lwjgl/Iface"), flat.supertypes.toList())
        assertEquals("org/lwjgl/Base", flat.exactMethods[MemberSig("inherited", "()I")]?.owner)
        assertEquals("org/lwjgl/Sub", flat.exactMethods[MemberSig("overridden", "()V")]?.owner)
        assertEquals("org/lwjgl/Iface", flat.exactMethods[MemberSig("ifaceMethod", "()V")]?.owner)
        assertNull(flat.exactMethods[MemberSig("<init>", "()V")])
        assertNull(flat.exactMethods[MemberSig("secretMethod", "()V")])

        // JVMS §5.4.3.2: superinterfaces take precedence over superclass; private superclass fields are excluded.
        assertEquals("org/lwjgl/Iface", flat.fields[MemberSig("SHARED", "I")]?.owner)
        assertNull(flat.fields[MemberSig("secretField", "I")])

        assertTrue("org/lwjgl/Base" in graph.outgoingRefs.getValue("org/lwjgl/Sub"))
        assertTrue("org/lwjgl/Iface" in graph.outgoingRefs.getValue("org/lwjgl/Sub"))
        assertTrue("org/lwjgl/Sub" in graph.incomingRefs.getValue("org/lwjgl/Base"))

        assertTrue(graph.isAssignableFrom("org/lwjgl/Base", "org/lwjgl/Sub"))
        assertTrue(graph.isAssignableFrom("org/lwjgl/Iface", "org/lwjgl/Sub"))
        assertFalse(graph.isAssignableFrom("org/lwjgl/Sub", "org/lwjgl/Base"))
        assertEquals("org/lwjgl/Base", graph.commonSuperClass("org/lwjgl/Sub", "org/lwjgl/Base"))
        assertEquals("java/nio/Buffer", graph.commonSuperClass("java/nio/IntBuffer", "java/nio/FloatBuffer"))
    }

    private fun classBytes(
        name: String,
        access: Int = Opcodes.ACC_PUBLIC,
        superName: String = "java/lang/Object",
        interfaces: Array<String>? = null,
        configure: (ClassWriter) -> Unit = {},
    ): ByteArray {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V1_8, access, name, null, superName, interfaces)
        configure(cw)
        cw.visitEnd()
        return cw.toByteArray()
    }

    private fun writeClass(
        root: Path,
        internalName: String,
        bytes: ByteArray,
    ) {
        val target = root.resolve("$internalName.class")
        Files.createDirectories(target.parent)
        Files.write(target, bytes)
    }

    private fun putEntry(
        jos: JarOutputStream,
        name: String,
        bytes: ByteArray,
    ) {
        jos.putNextEntry(JarEntry(name))
        jos.write(bytes)
        jos.closeEntry()
    }
}
