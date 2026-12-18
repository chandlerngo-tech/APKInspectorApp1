package com.example.apkinspector.data.dex

import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.formatter.DexFormatter
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.DualReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

enum class InstructionKind { INVOKE, BRANCH, RETURN, CONST, FIELD, THROW, OTHER }

/** One Dalvik instruction, formatted smali-style. */
data class InstructionLine(
    /** Offset in 16-bit code units from the start of the method. */
    val offset: Int,
    val opcode: String,
    val operands: String,
    val kind: InstructionKind,
    /** Branch / switch / try target, if any. */
    val target: Int? = null,
    /** Method descriptor this instruction calls, for tap-to-open. */
    val invokedMethod: String? = null,
    val isBranchTarget: Boolean = false
)

data class TryBlockInfo(val start: Int, val end: Int, val handlers: List<Pair<String, Int>>)

data class MethodDetail(
    val descriptor: String,
    val definingClass: String,
    val name: String,
    val accessFlags: String,
    val returnType: String,
    val parameters: List<String>,
    val registerCount: Int,
    val parameterRegisterCount: Int,
    val instructions: List<InstructionLine>,
    val tryBlocks: List<TryBlockInfo>,
    val callees: List<String>,
    val strings: List<String>,
    val fields: List<String>,
    val isNative: Boolean,
    val isAbstract: Boolean
) {
    val hasCode: Boolean get() = instructions.isNotEmpty()
}

/** Turns a dexlib2 Method into display-ready bytecode. CPU work: Dispatchers.Default. */
object MethodFormatter {

    fun format(method: Method): MethodDetail {
        val impl = method.implementation
        val isStatic = AccessFlags.STATIC.isSet(method.accessFlags)
        val paramRegs = method.parameterTypes.sumOf { val t = it.toString(); if (t == "J" || t == "D") 2 else 1 } +
            if (isStatic) 0 else 1
        val registerCount = impl?.registerCount ?: 0
        val firstParam = registerCount - paramRegs

        fun reg(r: Int) = if (r >= firstParam && firstParam >= 0) "p${r - firstParam}" else "v$r"

        val lines = mutableListOf<InstructionLine>()
        val callees = LinkedHashSet<String>()
        val strings = LinkedHashSet<String>()
        val fields = LinkedHashSet<String>()

        var offset = 0
        impl?.instructions?.forEach { insn ->
            val opcode = insn.opcode
            val parts = mutableListOf<String>()

            when (insn) {
                is FiveRegisterInstruction -> {
                    val all = listOf(insn.registerC, insn.registerD, insn.registerE, insn.registerF, insn.registerG)
                    parts += all.take(insn.registerCount).joinToString(", ", "{", "}") { reg(it) }
                }
                is RegisterRangeInstruction -> {
                    val start = insn.startRegister
                    val end = start + insn.registerCount - 1
                    parts += if (insn.registerCount == 0) "{}" else "{${reg(start)} .. ${reg(end)}}"
                }
                else -> {
                    if (insn is OneRegisterInstruction) parts += reg(insn.registerA)
                    if (insn is TwoRegisterInstruction) parts += reg(insn.registerB)
                    if (insn is ThreeRegisterInstruction) parts += reg(insn.registerC)
                }
            }

            if (insn is WideLiteralInstruction) {
                parts += "0x" + java.lang.Long.toHexString(insn.wideLiteral)
            }

            var invoked: String? = null
            if (insn is ReferenceInstruction) {
                val ref = insn.reference
                parts += DexFormatter.INSTANCE.getReference(ref)
                when (ref) {
                    is MethodReference -> methodDescriptor(ref).also { invoked = it; callees += it }
                    is StringReference -> strings += ref.string
                    is FieldReference -> fields += DexFormatter.INSTANCE.getFieldDescriptor(ref)
                    is TypeReference -> Unit
                }
            }
            if (insn is DualReferenceInstruction) {
                parts += DexFormatter.INSTANCE.getReference(insn.reference2)
            }

            var target: Int? = null
            if (insn is OffsetInstruction) {
                target = offset + insn.codeOffset
                parts += ":L%04x".format(target)
            }

            lines += InstructionLine(
                offset = offset,
                opcode = opcode.name,
                operands = parts.joinToString(", "),
                kind = kindOf(opcode),
                target = target,
                invokedMethod = invoked
            )
            offset += insn.codeUnits
        }

        // Mark instructions that something jumps to, so they can be shown as labels.
        val targets = lines.mapNotNull { it.target }.toHashSet()
        val tryBlocks = impl?.tryBlocks?.map { tb ->
            TryBlockInfo(
                start = tb.startCodeAddress,
                end = tb.startCodeAddress + tb.codeUnitCount,
                handlers = tb.exceptionHandlers.map {
                    (it.exceptionType ?: "<any>") to it.handlerCodeAddress
                }.onEach { targets += it.second }
            )
        }.orEmpty()
        val marked = lines.map { if (it.offset in targets) it.copy(isBranchTarget = true) else it }

        return MethodDetail(
            descriptor = methodDescriptor(method),
            definingClass = method.definingClass,
            name = method.name,
            accessFlags = AccessFlags.formatAccessFlagsForMethod(method.accessFlags),
            returnType = descriptorToJava(method.returnType),
            parameters = method.parameters.map { p ->
                descriptorToJava(p.type) + (p.name?.let { " $it" } ?: "")
            },
            registerCount = registerCount,
            parameterRegisterCount = paramRegs,
            instructions = marked,
            tryBlocks = tryBlocks,
            callees = callees.toList(),
            strings = strings.toList(),
            fields = fields.toList(),
            isNative = AccessFlags.NATIVE.isSet(method.accessFlags),
            isAbstract = AccessFlags.ABSTRACT.isSet(method.accessFlags)
        )
    }

    private fun kindOf(op: Opcode): InstructionKind {
        val n = op.name
        return when {
            n.startsWith("invoke") -> InstructionKind.INVOKE
            n.startsWith("if-") || n.startsWith("goto") || n.endsWith("switch") -> InstructionKind.BRANCH
            n.startsWith("return") -> InstructionKind.RETURN
            n.startsWith("const") -> InstructionKind.CONST
            n.startsWith("iget") || n.startsWith("iput") || n.startsWith("sget") || n.startsWith("sput") ->
                InstructionKind.FIELD
            n == "throw" -> InstructionKind.THROW
            else -> InstructionKind.OTHER
        }
    }
}
