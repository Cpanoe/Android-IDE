package com.cpanoe.androidide.probe

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ProbeUiState(
    val running: Boolean = false,
    val steps: List<RuntimeProbe.Step> = emptyList(),
)

class RuntimeProbeViewModel(private val probe: RuntimeProbe) : ViewModel() {

    private val _uiState = MutableStateFlow(ProbeUiState())
    val uiState: StateFlow<ProbeUiState> = _uiState.asStateFlow()

    fun start() {
        if (_uiState.value.running) return
        _uiState.update { it.copy(running = true, steps = emptyList()) }
        viewModelScope.launch {
            val steps = withContext(Dispatchers.IO) { probe.run() }
            _uiState.update { it.copy(running = false, steps = steps) }
        }
    }

    companion object {
        fun factory(probe: RuntimeProbe): ViewModelProvider.Factory = viewModelFactory {
            initializer { RuntimeProbeViewModel(probe) }
        }
    }
}
