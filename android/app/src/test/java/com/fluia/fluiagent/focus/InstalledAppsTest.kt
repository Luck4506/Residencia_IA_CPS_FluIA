package com.fluia.fluiagent.focus

import org.junit.Assert.*
import org.junit.Test

class InstalledAppsTest {
    @Test fun `usa salvos instalados antes da previa`() {
        val installed = listOf(
            LauncherApp("a.one", "Alpha"),
            LauncherApp("b.two", "Beta"),
            LauncherApp("c.three", "Gamma"),
            LauncherApp("d.four", "Delta"),
        )
        assertEquals(
            setOf("c.three", "a.one"),
            defaultAllowedPackages(installed, setOf("c.three", "missing", "a.one")),
        )
    }

    @Test fun `sem salvos marca os tres primeiros do launcher`() {
        val installed = listOf(
            LauncherApp("a.one", "Alpha"),
            LauncherApp("b.two", "Beta"),
            LauncherApp("c.three", "Gamma"),
            LauncherApp("d.four", "Delta"),
        )
        assertEquals(
            setOf("a.one", "b.two", "c.three"),
            defaultAllowedPackages(installed, emptySet()),
        )
    }

    @Test fun `lista vazia preserva salvos`() {
        assertEquals(setOf("x.y"), defaultAllowedPackages(emptyList(), setOf("x.y")))
    }
}
