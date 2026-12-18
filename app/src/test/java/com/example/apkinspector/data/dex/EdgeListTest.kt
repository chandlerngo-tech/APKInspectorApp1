package com.example.apkinspector.data.dex

import org.junit.Assert.assertEquals
import org.junit.Test

/** The compact call index: (callee, caller) edges become one flat array per callee bucket. */
class EdgeListTest {

    private fun Csr.bucketValues(i: Int) = bucket(i).map { values[it] }

    @Test fun groupsCallersByCalleeAndDropsRepeats() {
        val edges = EdgeList()
        // caller 0 calls method 2 twice and method 0 once; caller 1 calls method 2; caller 3 calls method 0
        edges.add(2, 0); edges.add(0, 0); edges.add(2, 0)
        edges.add(2, 1)
        edges.add(0, 3)

        val csr = edges.toCsr(keyCount = 3)

        assertEquals(listOf(0, 3), csr.bucketValues(0))
        assertEquals(emptyList<Int>(), csr.bucketValues(1))
        assertEquals(listOf(0, 1), csr.bucketValues(2))
        // raw call-site counts keep the repeats (used for "N call sites")
        assertEquals(3, edges.rawCount(2))
        assertEquals(2, edges.rawCount(0))
    }

    @Test fun outOfRangeKeysAreSkipped() {
        val edges = EdgeList()
        edges.add(5, 0)
        edges.add(-1, 0)
        edges.add(1, 7)
        val csr = edges.toCsr(keyCount = 2)
        assertEquals(listOf(7), csr.bucketValues(1))
        assertEquals(1, csr.values.size)
    }

    @Test fun growableIntsGrowsPastCapacity() {
        val ints = GrowableInts(capacity = 2)
        repeat(100) { ints.add(it) }
        assertEquals(100, ints.size)
        assertEquals((0 until 100).toList(), ints.toArray().toList())
    }
}
