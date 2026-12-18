package com.example.apkinspector.data.dex

import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedClassDef
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.formatter.DexFormatter
import com.android.tools.smali.dexlib2.iface.Method
import java.util.zip.ZipFile

/** One classesN.dex file from the APK. */
class NamedDex(val name: String, val file: DexBackedDexFile, val sizeBytes: Long)

/** Lightweight row for the class list. The ClassDef is kept to open the class later. */
class ClassSummary(
    val type: String,          // descriptor, e.g. Lcom/example/Foo;
    val dexName: String,
    val accessFlags: Int,
    val superclass: String?,
    val classDef: DexBackedClassDef
) {
    /** com.example.Foo */
    val javaName: String = descriptorToJava(type)
    val packageName: String = javaName.substringBeforeLast('.', "")
    val simpleName: String = javaName.substringAfterLast('.')
    val isInterface: Boolean get() = AccessFlags.INTERFACE.isSet(accessFlags)
}

/** All classes from every DEX file in the APK (classes.dex, classes2.dex, …). */
class DexIndex(
    val dexFiles: List<NamedDex>,
    val classes: List<ClassSummary>
) {
    private val byType: Map<String, ClassSummary> = classes.associateBy { it.type }

    val packages: List<Pair<String, Int>> by lazy {
        classes.groupingBy { it.packageName }.eachCount()
            .toList().sortedBy { it.first }
    }

    fun findClass(type: String): ClassSummary? = byType[type]

    fun findMethod(descriptor: String): Method? {
        val type = descriptor.substringBefore("->")
        val cls = byType[type] ?: return null
        return cls.classDef.methods.firstOrNull { methodDescriptor(it) == descriptor }
    }

    /** Every string constant, per DEX file. */
    fun strings(): List<Pair<String, String>> = dexFiles.flatMap { dex ->
        val section = dex.file.stringSection
        (0 until section.size).map { dex.name to section[it] }
    }

    val totalMethods: Int get() = dexFiles.sumOf { it.file.methodSection.size }
    val totalFields: Int get() = dexFiles.sumOf { it.file.fieldSection.size }
    val totalStrings: Int get() = dexFiles.sumOf { it.file.stringSection.size }
}

/** Reads every classes*.dex entry from the APK with dexlib2. Blocking: Dispatchers.IO. */
class DexLoader {
    fun load(apkPath: String): DexIndex {
        val dexFiles = ZipFile(apkPath).use { zip ->
            zip.entries().asSequence()
                .filter { it.name.matches(Regex("classes\\d*\\.dex")) }
                .sortedWith(compareBy({ it.name.length }, { it.name }))
                .map { entry ->
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    NamedDex(entry.name, DexBackedDexFile(Opcodes.getDefault(), bytes), entry.size)
                }
                .toList()
        }
        require(dexFiles.isNotEmpty()) { "This APK contains no DEX code (resource-only or split APK)" }

        val classes = dexFiles.flatMap { dex ->
            dex.file.classes.map { def ->
                ClassSummary(def.type, dex.name, def.accessFlags, def.superclass, def)
            }
        }.sortedBy { it.javaName }

        return DexIndex(dexFiles, classes)
    }
}

fun methodDescriptor(method: com.android.tools.smali.dexlib2.iface.reference.MethodReference): String =
    DexFormatter.INSTANCE.getMethodDescriptor(method)

/** Lcom/example/Foo; -> com.example.Foo, [I -> int[] */
fun descriptorToJava(type: String): String {
    var dims = 0
    var t = type
    while (t.startsWith("[")) { dims++; t = t.substring(1) }
    val base = when (t) {
        "V" -> "void"; "Z" -> "boolean"; "B" -> "byte"; "S" -> "short"; "C" -> "char"
        "I" -> "int"; "J" -> "long"; "F" -> "float"; "D" -> "double"
        else -> if (t.startsWith("L") && t.endsWith(";")) {
            t.substring(1, t.length - 1).replace('/', '.')
        } else t
    }
    return base + "[]".repeat(dims)
}
