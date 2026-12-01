package com.lectra.app.notifications

/** The OS checks access to the private alias. The data selects only an entry and one of its actions. */
internal data class NotificationTap(val id: String, val join: Boolean) {
    companion object {
        const val COMPONENT = "com.lectra.app.NotificationEntryPoint"
        private val DATA = Regex("lectra-notification:(open|join)/([0-9a-f]{24})")

        fun decode(component: String?, data: String?): NotificationTap? {
            if (component != COMPONENT) return null
            val match = data?.let(DATA::matchEntire) ?: return null
            return NotificationTap(match.groupValues[2], match.groupValues[1] == "join")
        }
    }

    fun data() = "lectra-notification:${if (join) "join" else "open"}/$id"
}
