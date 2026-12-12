package com.sapolindu.emeraldeditor

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sapolindu.emeraldeditor.data.ProjectChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface UiState {
    data object Loading : UiState
    data class NeedProject(val error: String? = null) : UiState
    data class Home(val projectName: String) : UiState
    data class Section(val projectName: String, val section: HomeSection) : UiState
}

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow<UiState>(UiState.Loading)
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        restoreSavedProject()
    }

    private fun restoreSavedProject() {
        val saved = prefs.getString(KEY_URI, null)
        if (saved == null) {
            _state.value = UiState.NeedProject()
            return
        }
        val uri = Uri.parse(saved)
        val resolver = getApplication<Application>().contentResolver
        val stillGranted = resolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
        if (!stillGranted) {
            prefs.edit().remove(KEY_URI).apply()
            _state.value = UiState.NeedProject("A permissão da pasta anterior foi perdida. Escolha a pasta de novo.")
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { ProjectChecker.check(getApplication(), uri) }
            _state.value = when (result) {
                is ProjectChecker.Result.Valid -> UiState.Home(result.name)
                is ProjectChecker.Result.Invalid -> UiState.NeedProject("O projeto salvo não abriu: ${result.reason}")
            }
        }
    }

    fun onFolderPicked(uri: Uri) {
        _state.value = UiState.Loading
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { ProjectChecker.check(getApplication(), uri) }
            when (result) {
                is ProjectChecker.Result.Valid -> {
                    savePermission(uri)
                    _state.value = UiState.Home(result.name)
                }
                is ProjectChecker.Result.Invalid -> _state.value = UiState.NeedProject(result.reason)
            }
        }
    }

    val projectUri: Uri? get() = prefs.getString(KEY_URI, null)?.let(Uri::parse)

    private fun savePermission(uri: Uri) {
        val resolver = getApplication<Application>().contentResolver
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            resolver.takePersistableUriPermission(uri, flags)
        } catch (e: SecurityException) {
            // Sem permissao persistente: o app volta a pedir a pasta na proxima abertura.
        }
        val old = prefs.getString(KEY_URI, null)
        if (old != null && old != uri.toString()) {
            try {
                resolver.releasePersistableUriPermission(Uri.parse(old), flags)
            } catch (e: SecurityException) {
                // Ignora: permissao antiga ja nao existe.
            }
        }
        prefs.edit().putString(KEY_URI, uri.toString()).apply()
    }

    fun openSection(section: HomeSection) {
        val current = _state.value
        if (current is UiState.Home) _state.value = UiState.Section(current.projectName, section)
    }

    fun backToHome() {
        val current = _state.value
        if (current is UiState.Section) _state.value = UiState.Home(current.projectName)
    }

    fun changeProject() {
        _state.value = UiState.NeedProject()
    }

    private companion object {
        const val PREFS = "emerald_prefs"
        const val KEY_URI = "project_tree_uri"
    }
}
