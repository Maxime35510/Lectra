package com.lectra.app.catalog

import org.json.JSONTokener

/** Reads only Learn's own account ID. Callers must first verify the Learn origin and route. */
internal object BlackboardIdentity {
    val SCRIPT = """
        (() => { const id = window.__initialContext && window.__initialContext.user && window.__initialContext.user.id;
          return (typeof id === 'string' && /^_[0-9]+_[0-9]+${'$'}/.test(id)) ? id : ''; })()
    """.trimIndent()

    private val ID = Regex("_[0-9]{1,20}_[0-9]{1,20}")

    fun read(raw: String?): String? = raw?.takeIf { it.length <= 50 }?.let {
        runCatching { JSONTokener(it).nextValue() as? String }.getOrNull()?.takeIf(ID::matches)
    }

    fun matches(expected: String, identity: String?): Boolean = identity != null && AccountKey.of(identity) == expected
}
