package com.lectra.app.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResponsibleUseAgreementTest {
    @Test
    fun onlyTheCurrentVersionCountsAsAccepted() {
        assertFalse(ResponsibleUseAgreement.isAccepted(null))
        assertFalse(ResponsibleUseAgreement.isAccepted(""))
        assertFalse(ResponsibleUseAgreement.isAccepted("rua-v0"))
        assertTrue(ResponsibleUseAgreement.isAccepted(ResponsibleUseAgreement.VERSION))
    }

    @Test
    fun agreementStatesItIsNotAPermission() {
        val text = ResponsibleUseAgreement.POINTS.joinToString(" ") { it.second }
        assertTrue(text.contains("does not replace those permissions"))
        assertTrue(text.contains("Do not sell, share, publish or redistribute"))
        assertTrue(text.contains("personal study"))
        assertTrue(ResponsibleUseAgreement.BUTTON == "Agree & Continue")
    }
}
