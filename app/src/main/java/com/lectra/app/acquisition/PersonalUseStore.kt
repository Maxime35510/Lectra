package com.lectra.app.acquisition

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Properties

/**
 * The student's own confirmations for an institution's personal-use route
 * (Phase 7.6), in app-private storage (`files/personal_use.properties`,
 * excluded from backups like all app data):
 *
 * - the personal-use conditions ([PersonalUseTerms]), accepted once per
 *   institution, with the text version and the date;
 * - per Blackboard account (hashed key) and module, that the student's
 *   lecturer or School confirmed the module's recordings may be downloaded
 *   (the partner caveat of the institution's statement).
 *
 * Holds no token, cookie, URL or name. Withdrawing removes both, and queued
 * jobs of that route then stop before downloading. Synchronous and small:
 * read by the UI and by the background service.
 */
object PersonalUseStore {
    private const val FILE = "personal_use.properties"
    private val lock = Any()
    private val _changes = MutableStateFlow(0L)

    /** Changes each time a confirmation is saved or withdrawn. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    fun access(context: Context, policy: PersonalUsePolicy?, accountKey: String?): InstitutionAccess {
        if (policy == null) return InstitutionAccess.NONE
        val p = load(context)
        val accepted = p.getProperty(conditionsKey(policy))?.substringBefore('|') == PersonalUseTerms.VERSION
        val prefix = moduleKey(policy, accountKey, "")
        val modules = if (accountKey == null) emptySet() else p.stringPropertyNames().filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet()
        return InstitutionAccess(policy, modules, accepted)
    }

    /** Date (epoch ms) the conditions were accepted, or null. */
    fun acceptedAt(context: Context, policy: PersonalUsePolicy): Long? =
        load(context).getProperty(conditionsKey(policy))?.takeIf { it.startsWith(PersonalUseTerms.VERSION + "|") }
            ?.substringAfter('|')?.toLongOrNull()

    /** Number of modules confirmed for [policy]'s institution, all accounts together (for Settings). */
    fun confirmedModuleCount(context: Context, policy: PersonalUsePolicy): Int =
        load(context).stringPropertyNames().count { it.startsWith("module.${policy.institutionId}.") }

    fun acceptConditions(context: Context, policy: PersonalUsePolicy, now: Long = System.currentTimeMillis()) =
        edit(context) { it.setProperty(conditionsKey(policy), "${PersonalUseTerms.VERSION}|$now") }

    fun confirmModule(context: Context, policy: PersonalUsePolicy, accountKey: String, courseId: String, now: Long = System.currentTimeMillis()) {
        require(courseId.matches(Regex("_[0-9]+_1")))
        edit(context) { it.setProperty(moduleKey(policy, accountKey, courseId), now.toString()) }
    }

    /** Withdraws the conditions and every module confirmation of [policy]'s institution. */
    fun withdraw(context: Context, policy: PersonalUsePolicy) = edit(context) { p ->
        p.stringPropertyNames().filter { it == conditionsKey(policy) || it.startsWith("module.${policy.institutionId}.") }.forEach(p::remove)
    }

    private fun conditionsKey(policy: PersonalUsePolicy) = "conditions.${policy.institutionId}"
    private fun moduleKey(policy: PersonalUsePolicy, accountKey: String?, courseId: String) = "module.${policy.institutionId}.$accountKey.$courseId"

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE)

    private fun load(context: Context): Properties = synchronized(lock) {
        Properties().apply { runCatching { file(context).takeIf { it.isFile }?.inputStream()?.use(::load) } }
    }

    private fun edit(context: Context, change: (Properties) -> Unit) {
        synchronized(lock) {
            val p = load(context)
            change(p)
            val target = file(context)
            val tmp = File(target.parentFile, "$FILE.tmp")
            tmp.outputStream().use { out ->
                p.store(out, null)
                out.fd.sync()
            }
            if (!tmp.renameTo(target)) {
                target.delete()
                tmp.renameTo(target)
            }
        }
        _changes.value = _changes.value + 1
    }
}
