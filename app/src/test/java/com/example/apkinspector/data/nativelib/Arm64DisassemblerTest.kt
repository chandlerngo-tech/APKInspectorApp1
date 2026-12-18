package com.example.apkinspector.data.nativelib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** Known encodings, decoded by hand from the ARM Architecture Reference Manual. */
class Arm64DisassemblerTest {

    private fun text(insn: Long, pc: Long = 0): String =
        Arm64Disassembler.decode(insn.toInt(), pc).let { "${it.mnemonic} ${it.operands}".trim() }

    @Test fun returnAndNop() {
        assertEquals("ret", text(0xd65f03c0))
        assertEquals("nop", text(0xd503201f))
    }

    @Test fun functionPrologueAndEpilogue() {
        assertEquals("stp x29, x30, [sp, #-16]!", text(0xa9bf7bfd))
        assertEquals("mov x29, sp", text(0x910003fd))
        assertEquals("ldp x29, x30, [sp], #16", text(0xa8c17bfd))
    }

    @Test fun registerMoveIsOrrAlias() {
        // orr x0, xzr, x2
        assertEquals("mov x0, x2", text(0xaa0203e0))
    }

    @Test fun moveWideImmediate() {
        assertEquals("mov w0, #0", text(0x52800000))
    }

    @Test fun branchWithLinkComputesTarget() {
        val line = Arm64Disassembler.decode(0x94000088.toInt(), 0xf20)
        assertEquals("bl", line.mnemonic)
        assertEquals(0x1140L, line.target)
    }

    @Test fun backwardBranch() {
        // b with imm26 = -1 jumps to the previous instruction
        val line = Arm64Disassembler.decode(0x17ffffff, 0x100)
        assertEquals("b", line.mnemonic)
        assertEquals(0xfcL, line.target)
    }

    @Test fun compareAndBranch() {
        val line = Arm64Disassembler.decode(0xb4000040.toInt(), 0x200)
        assertEquals("cbz", line.mnemonic)
        assertEquals(0x208L, line.target)
    }

    @Test fun loadWithScaledOffset() {
        assertEquals("ldr x1, [sp, #16]", text(0xf9400be1))
    }

    @Test fun unknownInstructionIsNotGuessed() {
        val line = Arm64Disassembler.decode(0x00000000, 0)
        assertFalse(line.isKnown)
    }

    @Test fun disassembleWalksFourBytesAtATime() {
        val code = byteArrayOf(
            0xfd.toByte(), 0x7b, 0xbf.toByte(), 0xa9.toByte(),   // stp (little-endian)
            0xc0.toByte(), 0x03, 0x5f, 0xd6.toByte()             // ret
        )
        val lines = Arm64Disassembler.disassemble(code, 0x1000)
        assertEquals(listOf(0x1000L, 0x1004L), lines.map { it.address })
        assertEquals(listOf("stp", "ret"), lines.map { it.mnemonic })
    }

    @Test fun bitMaskImmediates() {
        // and x0, x0, #0xff        -> N=1, immr=0, imms=7
        assertEquals(0xffL, Arm64Disassembler.decodeBitMask(1, 7, 0, 64))
        // 32-bit #0xff
        assertEquals(0xffL, Arm64Disassembler.decodeBitMask(0, 7, 0, 32))
        // 0x5555555555555555: 2-bit element "01" repeated
        assertEquals(0x5555555555555555L, Arm64Disassembler.decodeBitMask(0, 0b111100, 0, 64))
        // 0xff00000000000000: eight ones rotated right by 8
        assertEquals(0xff00000000000000uL.toLong(), Arm64Disassembler.decodeBitMask(1, 7, 8, 64))
        // all ones is reserved (not encodable)
        assertNull(Arm64Disassembler.decodeBitMask(1, 0b111111, 0, 64))
    }

    @Test fun signExtension() {
        assertEquals(-1L, Arm64Disassembler.signExtend(0x3ffffff, 26))
        assertEquals(0x88L, Arm64Disassembler.signExtend(0x88, 26))
    }
}
