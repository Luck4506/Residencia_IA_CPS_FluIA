package com.fluia.fluiagent.ui

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.fluia.fluiagent.R

/** Único recurso de marca para as telas; a descrição fica na chamada quando necessária. */
@Composable
internal fun FluiaLogo(modifier: Modifier = Modifier, contentDescription: String? = null) {
    Image(painter = painterResource(R.drawable.fluia_logo),
        contentDescription = contentDescription, modifier = modifier)
}
