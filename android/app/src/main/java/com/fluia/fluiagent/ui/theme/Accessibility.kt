package com.fluia.fluiagent.ui.theme

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Alvo mínimo de toque WCAG / Material (48×48 dp). */
val MinTouchTarget = 48.dp

fun Modifier.minTouchTarget(): Modifier =
    this.then(Modifier.defaultMinSize(minWidth = MinTouchTarget, minHeight = MinTouchTarget))

fun Modifier.minTouchHeight(): Modifier =
    this.then(Modifier.heightIn(min = MinTouchTarget))
