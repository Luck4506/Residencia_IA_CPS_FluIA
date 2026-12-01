package com.fluia.fluiagent.chat

import org.junit.Assert.*
import org.junit.Test

/** Verifica o gesto sem depender de relógio real ou emulador. */
class DeveloperTapGateTest {
    @Test fun `abre apenas no setimo toque e reinicia`() {
        val gate = DeveloperTapGate()
        repeat(6) { assertFalse(gate.tap(it * 100L)) }
        assertTrue(gate.tap(600))
        assertFalse(gate.tap(700))
    }
    @Test fun `pausa longa reinicia contagem`() {
        val gate = DeveloperTapGate()
        repeat(6) { gate.tap(it * 100L) }
        assertFalse(gate.tap(3000))
        repeat(5) { assertFalse(gate.tap(3100L + it * 100)) }
        assertTrue(gate.tap(3700))
    }
}
