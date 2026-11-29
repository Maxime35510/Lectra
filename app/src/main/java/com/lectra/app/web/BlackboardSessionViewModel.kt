package com.lectra.app.web

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class BlackboardSessionState {
    NOT_CHECKED,

    /** Blackboard cookies are stored on the phone; not yet confirmed by a page load. */
    SAVED,
    CHECKING,
    AUTHENTICATING,
    CONNECTED,
    EXPIRED,
    SIGNED_OUT,
    ERROR,
}

class BlackboardSessionViewModel : ViewModel() {
    private val _state = MutableStateFlow(BlackboardSessionState.NOT_CHECKED)
    val state: StateFlow<BlackboardSessionState> = _state.asStateFlow()

    fun onNavigationStarted(location: BlackboardWebPolicy.Location) {
        _state.value = when (location) {
            BlackboardWebPolicy.Location.BLACKBOARD -> BlackboardSessionState.CHECKING
            BlackboardWebPolicy.Location.COLLABORATE -> BlackboardSessionState.CONNECTED
            BlackboardWebPolicy.Location.SIGN_IN -> BlackboardSessionState.AUTHENTICATING
            BlackboardWebPolicy.Location.BLOCKED -> BlackboardSessionState.ERROR
        }
    }

    fun onPageFinished(
        location: BlackboardWebPolicy.Location,
        authenticatedLearnPage: Boolean,
    ) {
        _state.value = when {
            authenticatedLearnPage -> BlackboardSessionState.CONNECTED
            location == BlackboardWebPolicy.Location.COLLABORATE -> BlackboardSessionState.CONNECTED
            location == BlackboardWebPolicy.Location.BLACKBOARD -> BlackboardSessionState.SIGNED_OUT
            else -> _state.value
        }
    }

    /** At launch: a stored session is shown as saved until a page confirms it. */
    fun onStoredSession(present: Boolean) {
        if (_state.value == BlackboardSessionState.NOT_CHECKED && present) _state.value = BlackboardSessionState.SAVED
    }

    /** No stored Blackboard session: nothing to check, the student is signed out. */
    fun onProbeSkipped() {
        if (_state.value == BlackboardSessionState.NOT_CHECKED) _state.value = BlackboardSessionState.SIGNED_OUT
    }

    /** Session check finished without an answer (offline, timeout): keep what is known. */
    fun onProbeInconclusive() {
        if (_state.value == BlackboardSessionState.CHECKING) _state.value = BlackboardSessionState.SAVED
    }

    val isSignedIn: Boolean
        get() = _state.value == BlackboardSessionState.CONNECTED || _state.value == BlackboardSessionState.SAVED

    fun onAuthenticationFailure() {
        _state.value = BlackboardSessionState.EXPIRED
    }

    fun onError() {
        _state.value = BlackboardSessionState.ERROR
    }

    fun onSignedOut() {
        _state.value = BlackboardSessionState.SIGNED_OUT
    }

    /** Another institution became active: its session is not known yet. */
    fun reset() {
        _state.value = BlackboardSessionState.NOT_CHECKED
    }
}
