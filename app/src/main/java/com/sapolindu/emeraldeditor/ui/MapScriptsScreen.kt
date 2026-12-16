package com.sapolindu.emeraldeditor.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sapolindu.emeraldeditor.map.MapsViewModel

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/**
 * Map Scripts Editor (menu ☰ > Tools): mesma tela do editor de script do PC (Voltar, Salvar, texto
 * colorido), mas mostra o scripts.pory do mapa inteiro. Fica em pé (vertical) enquanto estiver aberto.
 * Ainda não tem o corretor/autocompletar nem a prévia da caixa de texto.
 */
@Composable
fun MapScriptsDialog(vm: MapsViewModel) {
    val ctx = LocalContext.current
    DisposableEffect(Unit) {
        val act = ctx.findActivity()
        act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        onDispose {
            // não devolve a horizontal quando é só a activity sendo recriada pela própria rotação
            if (act != null && !act.isChangingConfigurations) act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    var confirmClose by remember { mutableStateOf(false) }
    var fontSp by rememberSaveable { mutableIntStateOf(12) }
    val tryClose = { if (vm.scriptsDirty) confirmClose = true else vm.closeMapScripts() }

    Dialog(onDismissRequest = tryClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().height(44.dp).background(MaterialTheme.colorScheme.surfaceVariant),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = tryClose) { Text("< Voltar") }
                    TextButton(onClick = { vm.saveMapScripts() }, enabled = vm.scriptsDirty) { Text("Salvar") }
                    Text(
                        if (vm.scriptsDirty) "•" else "",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { fontSp = (fontSp - 1).coerceAtLeast(8) }) { Text("A−") }
                    TextButton(onClick = { fontSp = (fontSp + 1).coerceAtMost(28) }) { Text("A+") }
                }
                Text(
                    vm.scriptsInfo.ifEmpty { vm.scriptsPath },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
                when {
                    vm.scriptsLoading -> Row(Modifier.fillMaxSize().background(ScriptColors.bg), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.padding(24.dp))
                        Text("Lendo scripts.pory…", color = ScriptColors.text)
                    }
                    vm.scriptsError.isNotEmpty() -> Text(
                        vm.scriptsError,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.fillMaxSize().padding(16.dp),
                    )
                    else -> ScriptTextArea(vm, fontSp)
                }
            }
        }
    }

    if (confirmClose) {
        AlertDialog(
            onDismissRequest = { confirmClose = false },
            title = { Text("Alterações não salvas") },
            text = { Text("Salvar o script do mapa antes de fechar?") },
            confirmButton = {
                Row {
                    TextButton(onClick = { confirmClose = false; vm.saveMapScripts { vm.closeMapScripts() } }) { Text("Salvar") }
                    TextButton(onClick = { confirmClose = false; vm.closeMapScripts() }) { Text("Descartar") }
                }
            },
            dismissButton = { TextButton(onClick = { confirmClose = false }) { Text("Cancelar") } },
        )
    }
}

/** Texto sem quebra de linha (rola para os lados e para baixo), colorido como no PC. */
@Composable
private fun ScriptTextArea(vm: MapsViewModel, fontSp: Int) {
    val transform = remember { ScriptHighlightTransformation() }
    BoxWithConstraints(Modifier.fillMaxSize().background(ScriptColors.bg)) {
        val minW = maxWidth
        val minH = maxHeight
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
            BasicTextField(
                value = vm.scriptsField,
                onValueChange = { vm.onScriptsEdit(it) },
                textStyle = TextStyle(
                    color = ScriptColors.text,
                    fontFamily = FontFamily.Monospace,
                    fontSize = fontSp.sp,
                    lineHeight = (fontSp * 1.35f).sp,
                ),
                cursorBrush = SolidColor(ScriptColors.comment),
                visualTransformation = transform,
                modifier = Modifier.widthIn(min = minW).heightIn(min = minH).padding(8.dp),
            )
        }
    }
}
