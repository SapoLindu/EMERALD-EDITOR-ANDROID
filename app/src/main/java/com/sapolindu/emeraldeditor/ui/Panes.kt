package com.sapolindu.emeraldeditor.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Lado a lado em telas largas; empilhado (com uma rolagem só) no celular. */
@Composable
internal fun Panes(content: @Composable (narrow: Boolean, fill: Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth < 600.dp) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                content(true, Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxSize().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                content(false, Modifier.weight(1f))
            }
        }
    }
}
