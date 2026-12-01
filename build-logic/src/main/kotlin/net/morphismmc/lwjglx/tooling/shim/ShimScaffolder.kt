package net.morphismmc.lwjglx.tooling.shim

import net.morphismmc.lwjglx.tooling.generate.ApiAnnotationSupport
import net.morphismmc.lwjglx.tooling.support.BytecodeSupport
import net.morphismmc.lwjglx.tooling.support.JavaLiteralFormatter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldNode
import org.objectweb.asm.tree.MethodNode

/**
 * Pure Java 8 source skeleton renderer for hand-written LWJGL 2 shims (`./gradlew scaffoldShim`).
 */
object ShimScaffolder {
    fun renderSkeleton(node: ClassNode): String {
        val pkg = node.name.substringBeforeLast('/', "")
        val simpleName = node.name.substringAfterLast('/')
        val isInterface = (node.access and Opcodes.ACC_INTERFACE) != 0
        val isAbstract = !isInterface && (node.access and Opcodes.ACC_ABSTRACT) != 0
        val isFinal = !isInterface && (node.access and Opcodes.ACC_FINAL) != 0

        return buildString {
            if (pkg.isNotEmpty()) {
                appendLine("package ${pkg.replace('/', '.')};")
                appendLine()
            }
            append("public ")
            if (isInterface) {
                append("interface ")
            } else {
                if (isAbstract) append("abstract ")
                if (isFinal) append("final ")
                append("class ")
            }
            append(simpleName)
            if (!isInterface && node.superName != null && node.superName != BytecodeSupport.JAVA_LANG_OBJECT) {
                append(" extends ${formatInternalName(node.superName, pkg)}")
            }
            val ifaces = node.interfaces.orEmpty()
            if (ifaces.isNotEmpty()) {
                val kw = if (isInterface) " extends " else " implements "
                append(kw)
                append(ifaces.joinToString(", ") { formatInternalName(it, pkg) })
            }
            appendLine(" {")

            val fields =
                node.fields
                    .orEmpty()
                    .filter { ApiAnnotationSupport.isPublicOrProtectedApi(it.access) }
                    .sortedWith(compareBy({ it.value == null }, { it.name }))
            for (f in fields) {
                appendLine("    ${renderField(f, pkg, isInterface)}")
            }
            if (fields.isNotEmpty()) appendLine()

            val ctors =
                node.methods
                    .orEmpty()
                    .filter { it.name == "<init>" && ApiAnnotationSupport.isPublicOrProtectedApi(it.access) }
                    .sortedBy { it.desc }
            for (c in ctors) {
                appendLine(renderConstructor(c, simpleName, pkg))
            }

            val methods =
                node.methods
                    .orEmpty()
                    .filter { it.name != "<init>" && it.name != "<clinit>" && ApiAnnotationSupport.isPublicOrProtectedApi(it.access) }
                    .sortedWith(compareBy({ it.name }, { it.desc }))
            for (m in methods) {
                appendLine(renderMethod(m, node.name, pkg, isInterface))
            }

            appendLine("}")
        }
    }

    private fun renderField(
        f: FieldNode,
        pkg: String,
        inInterface: Boolean,
    ): String {
        val sb = StringBuilder()
        if (!inInterface) {
            sb.append(visibility(f.access))
            if ((f.access and Opcodes.ACC_STATIC) != 0) sb.append("static ")
            if ((f.access and Opcodes.ACC_FINAL) != 0) sb.append("final ")
        }
        sb.append(formatType(Type.getType(f.desc), pkg))
        sb.append(' ').append(f.name)
        if (f.value != null) {
            sb.append(" = ").append(JavaLiteralFormatter.formatLiteral(f.desc, f.value))
        }
        sb.append(';')
        return sb.toString()
    }

    private fun renderConstructor(
        c: MethodNode,
        simpleName: String,
        pkg: String,
    ): String {
        val args =
            Type.getArgumentTypes(c.desc).mapIndexed { i, t -> "${formatType(t, pkg)} arg$i" }.joinToString(", ")
        val throwsClause = formatThrows(c.exceptions, pkg)
        return buildString {
            appendLine("    ${visibility(c.access)}$simpleName($args)$throwsClause {")
            appendLine("        throw new UnsupportedOperationException(\"TODO: implement $simpleName.<init>\");")
            appendLine("    }")
        }
    }

    private fun renderMethod(
        m: MethodNode,
        owner: String,
        pkg: String,
        inInterface: Boolean,
    ): String {
        val args =
            Type.getArgumentTypes(m.desc).mapIndexed { i, t -> "${formatType(t, pkg)} arg$i" }.joinToString(", ")
        val ret = formatType(Type.getReturnType(m.desc), pkg)
        val throwsClause = formatThrows(m.exceptions, pkg)
        val isAbstract = (m.access and Opcodes.ACC_ABSTRACT) != 0
        val isStatic = (m.access and Opcodes.ACC_STATIC) != 0
        val prefix =
            buildString {
                if (!inInterface) {
                    append(visibility(m.access))
                    if (isStatic) append("static ")
                    if (isAbstract) append("abstract ")
                    if ((m.access and Opcodes.ACC_FINAL) != 0) append("final ")
                } else if (isStatic) {
                    append("static ")
                }
            }
        return if (isAbstract) {
            "    $prefix$ret ${m.name}($args)$throwsClause;\n"
        } else {
            buildString {
                appendLine("    $prefix$ret ${m.name}($args)$throwsClause {")
                appendLine("        throw new UnsupportedOperationException(\"TODO: implement ${owner.replace('/', '.')}.${m.name}\");")
                appendLine("    }")
            }
        }
    }

    private fun visibility(access: Int): String =
        when {
            (access and Opcodes.ACC_PUBLIC) != 0 -> "public "
            (access and Opcodes.ACC_PROTECTED) != 0 -> "protected "
            (access and Opcodes.ACC_PRIVATE) != 0 -> "private "
            else -> ""
        }

    private fun formatThrows(
        exceptions: List<String>?,
        pkg: String,
    ): String {
        if (exceptions.isNullOrEmpty()) return ""
        return " throws " + exceptions.joinToString(", ") { formatInternalName(it, pkg) }
    }

    private fun formatType(
        type: Type,
        currentPkg: String,
    ): String =
        when (type.sort) {
            Type.VOID -> "void"
            Type.BOOLEAN -> "boolean"
            Type.BYTE -> "byte"
            Type.CHAR -> "char"
            Type.SHORT -> "short"
            Type.INT -> "int"
            Type.LONG -> "long"
            Type.FLOAT -> "float"
            Type.DOUBLE -> "double"
            Type.ARRAY -> "${formatType(type.elementType, currentPkg)}[]"
            Type.OBJECT -> formatInternalName(type.internalName, currentPkg)
            else -> type.descriptor
        }

    private fun formatInternalName(
        internal: String,
        currentPkg: String,
    ): String {
        val pkg = internal.substringBeforeLast('/', "")
        val name = internal.substringAfterLast('/').replace('$', '.')
        return if (pkg == "java/lang" || pkg == currentPkg) name else internal.replace('/', '.').replace('$', '.')
    }
}
