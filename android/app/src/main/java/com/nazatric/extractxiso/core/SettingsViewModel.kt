package com.nazatric.extractxiso.core

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = SettingsRepository(application)

    val settings: StateFlow<AppSettings> = repository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    fun setTheme(mode: ThemeMode) = viewModelScope.launch { repository.setThemeMode(mode) }

    fun setDynamicColor(enabled: Boolean) = viewModelScope.launch { repository.setDynamicColor(enabled) }

    fun setOledBlack(enabled: Boolean) = viewModelScope.launch { repository.setOledBlack(enabled) }

    fun setDefaultDestination(uri: String, name: String) =
        viewModelScope.launch { repository.setDefaultDestination(uri, name) }

    fun clearDefaultDestination() = viewModelScope.launch { repository.clearDefaultDestination() }

    fun setDefaultFormat(kind: OutputKind) = viewModelScope.launch { repository.setDefaultFormat(kind) }

    fun setCompression(level: CompressionLevel) = viewModelScope.launch { repository.setCompression(level) }

    fun setOverwrite(policy: OverwritePolicy) = viewModelScope.launch { repository.setOverwrite(policy) }

    fun setKeepScreenOn(enabled: Boolean) = viewModelScope.launch { repository.setKeepScreenOn(enabled) }

    fun setVerify(enabled: Boolean) = viewModelScope.launch { repository.setVerify(enabled) }

    fun setScrub(enabled: Boolean) = viewModelScope.launch { repository.setScrub(enabled) }

    fun setSkipSystemUpdate(skip: Boolean) = viewModelScope.launch { repository.setSkipSystemUpdate(skip) }
}
