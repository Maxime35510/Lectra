package com.lectra.app.web

/**
 * Authorizes at most one script-initiated popup window, for a short time,
 * after an explicit native user action (for example "Open recording").
 *
 * The gate only decides *whether* a popup may be created. The popup's target
 * URL must still pass [BlackboardWebPolicy.isAllowedTopLevelNavigation].
 * Times are monotonic milliseconds supplied by the caller, so this class has
 * no Android dependency and is unit-tested on the JVM.
 */
class OneShotPopupGate(private val validityMillis: Long = DEFAULT_VALIDITY_MILLIS) {
    private var armedUntil: Long? = null

    fun arm(nowMillis: Long) {
        armedUntil = nowMillis + validityMillis
    }

    fun disarm() {
        armedUntil = null
    }

    fun isArmed(nowMillis: Long): Boolean = armedUntil?.let { nowMillis <= it } ?: false

    /** Returns true once if armed and not expired; always disarms. */
    fun consume(nowMillis: Long): Boolean {
        val allowed = isArmed(nowMillis)
        disarm()
        return allowed
    }

    companion object {
        const val DEFAULT_VALIDITY_MILLIS = 15_000L
    }
}
