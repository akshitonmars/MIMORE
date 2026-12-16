package com.mimore.app.voice

import android.service.voice.VoiceInteractionService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * OS-bound VoiceInteractionService making Mimore selectable as the phone's
 * Default Digital Assistant App (Power button hold, corner swipe, earbuds).
 */
class MimoreVoiceInteractionService : VoiceInteractionService() {

    override fun onReady() {
        super.onReady()
        _isServiceActive.value = true
    }

    override fun onShutdown() {
        _isServiceActive.value = false
        super.onShutdown()
    }

    companion object {
        private val _isServiceActive = MutableStateFlow(false)
        val isServiceActive: StateFlow<Boolean> = _isServiceActive.asStateFlow()
    }
}
