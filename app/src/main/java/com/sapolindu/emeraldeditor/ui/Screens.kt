package com.sapolindu.emeraldeditor.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sapolindu.emeraldeditor.AppViewModel
import com.sapolindu.emeraldeditor.HomeSection
import com.sapolindu.emeraldeditor.UiState

@Composable
fun AppRoot(vm: AppViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.onFolderPicked(uri)
    }

    when (val s = state) {
        UiState.Loading -> LoadingScreen()
        is UiState.NeedProject -> OpenProjectScreen(error = s.error, onPick = { picker.launch(null) })
        is UiState.Home -> HomeScreen(
            projectName = s.projectName,
            onOpen = vm::openSection,
            onChangeProject = vm::changeProject,
        )
        is UiState.Section -> if (s.section == HomeSection.TRAINERS && vm.projectUri != null) {
            androidx.compose.material3.Surface { TrainersScreen(vm.projectUri!!, vm::backToHome) }
        } else if (s.section == HomeSection.POKEMON && vm.projectUri != null) {
            PokemonScreen(vm.projectUri!!, vm::backToHome)
        } else if (s.section == HomeSection.MOVES && vm.projectUri != null) {
            MovesScreen(vm.projectUri!!, vm::backToHome)
        } else if (s.section == HomeSection.ITEMS && vm.projectUri != null) {
            ItemsScreen(vm.projectUri!!, vm::backToHome)
        } else if (s.section == HomeSection.OW_SPRITES && vm.projectUri != null) {
            OwScreen(vm.projectUri!!, vm::backToHome)
        } else if (s.section == HomeSection.MAPS && vm.projectUri != null) {
            MapsScreen(vm.projectUri!!, vm::backToHome)
        } else SectionScreen(
            projectName = s.projectName,
            section = s.section,
            onBack = vm::backToHome,
        )
    }
}

@Composable
private fun LoadingScreen() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator()
    }
}

/** Tela 1: pede a pasta do projeto pokeemerald. */
@Composable
fun OpenProjectScreen(error: String?, onPick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("\uD83D\uDC8E", fontSize = 56.sp)
        Spacer(Modifier.height(8.dp))
        Text(
            "Emerald Editor",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            "Escolha a pasta do seu projeto pokeemerald (a que contém src, data e include).",
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onPick) {
            Text("Escolher pasta do projeto")
        }

        if (error != null) {
            Spacer(Modifier.height(20.dp))
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(error, modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }

        Spacer(Modifier.height(24.dp))
        Text(
            "Dica: o Android não deixa escolher a raiz do armazenamento, a pasta Download inteira " +
                "nem Android/data. Deixe o projeto numa pasta própria, por exemplo Documents/pokeemerald.",
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
        )
    }
}

/** Tela 2: Home com os botoes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    projectName: String,
    onOpen: (HomeSection) -> Unit,
    onChangeProject: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(projectName) },
                actions = { TextButton(onClick = onChangeProject) { Text("Trocar projeto") } },
            )
        },
    ) { inner ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(inner),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    "Ir para:",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            items(HomeSection.entries) { section ->
                SectionCard(section = section, onClick = { onOpen(section) })
            }
        }
    }
}

@Composable
private fun SectionCard(section: HomeSection, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .height(130.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(section.emoji, fontSize = 36.sp)
            Spacer(Modifier.height(6.dp))
            Text(section.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (section.note.isNotBlank()) {
                Text(section.note, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
        }
    }
}

/** Placeholder das abas: cada uma vira uma tela de verdade nas proximas etapas. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SectionScreen(projectName: String, section: HomeSection, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("${section.label} · $projectName") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
                    }
                },
            )
        },
    ) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(section.emoji, fontSize = 48.sp)
            Spacer(Modifier.height(12.dp))
            Text("${section.label}: em construção", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text(
                "Essa aba ainda vai ser portada do Emerald Editor do PC.",
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
