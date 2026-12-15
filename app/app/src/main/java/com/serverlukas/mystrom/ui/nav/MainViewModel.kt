package com.serverlukas.mystrom.ui.nav

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.serverlukas.mystrom.data.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MainViewModel @Inject constructor(settings: SettingsRepository) : ViewModel() {
    /** Null while DataStore is read, then whether the setup is done. */
    private val _configured = MutableStateFlow<Boolean?>(null)
    val configured: StateFlow<Boolean?> = _configured

    init {
        viewModelScope.launch { _configured.value = settings.current() != null }
    }
}
