package com.lectra.app.web

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class BlackboardSessionState {
    NOT_CHECKED,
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
            BlackboardWebPolicy.Location.MICROSOFT_AUTHENTICATION -> BlackboardSessionState.AUTHENTICATING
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

    fun onAuthenticationFailure() {
        _state.value = BlackboardSessionState.EXPIRED
    }

    fun onError() {
        _state.value = BlackboardSessionState.ERROR
    }

    fun onSignedOut() {
        _state.value = BlackboardSessionState.SIGNED_OUT
    }
}
