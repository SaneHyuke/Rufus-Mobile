package com.rufusmobile.app.service

import com.rufusmobile.app.domain.model.WriteProgressState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-local holder for the active write job.
 * The UI and the foreground service share this state.
 */
object WriteJobHolder {
    private val _state = MutableStateFlow<WriteProgressState>(WriteProgressState.Idle)
    val state: StateFlow<WriteProgressState> = _state.asStateFlow()

    @Volatile
    var activeJob: Job? = null

    fun update(state: WriteProgressState) {
        _state.value = state
    }

    fun reset() {
        _state.value = WriteProgressState.Idle
    }

    fun cancel() {
        activeJob?.cancel()
    }

    fun isRunning(): Boolean {
        val s = _state.value
        return s is WriteProgressState.Preparing || s is WriteProgressState.Writing || s is WriteProgressState.Verifying
    }
}
