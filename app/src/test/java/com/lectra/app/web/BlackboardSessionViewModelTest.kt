package com.lectra.app.web

import org.junit.Assert.assertEquals
import org.junit.Test

class BlackboardSessionViewModelTest {
    @Test
    fun `plain Blackboard landing page is not treated as authenticated`() {
        val model = BlackboardSessionViewModel()

        model.onNavigationStarted(BlackboardWebPolicy.Location.BLACKBOARD)
        model.onPageFinished(
            location = BlackboardWebPolicy.Location.BLACKBOARD,
            authenticatedLearnPage = false,
        )

        assertEquals(BlackboardSessionState.SIGNED_OUT, model.state.value)
    }

    @Test
    fun `authenticated Ultra page is treated as connected`() {
        val model = BlackboardSessionViewModel()

        model.onPageFinished(
            location = BlackboardWebPolicy.Location.BLACKBOARD,
            authenticatedLearnPage = true,
        )

        assertEquals(BlackboardSessionState.CONNECTED, model.state.value)
    }
}
