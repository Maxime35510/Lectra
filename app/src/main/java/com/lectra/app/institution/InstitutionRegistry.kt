package com.lectra.app.institution

import java.util.Properties

/**
 * The institutions remembered on the phone and the active one. Immutable;
 * every change is a pure function returning a new registry, unit-tested on
 * the JVM. [InstitutionManager] persists it.
 *
 * Changing or removing an institution never touches downloaded files,
 * transcripts, the job history, Google accounts, Drive folders or general
 * preferences: those live elsewhere and are not keyed by this registry.
 */
data class InstitutionRegistry(
    val institutions: List<Institution> = emptyList(),
    /** The institution Home, Courses and Settings work with; null until the student chooses one. */
    val activeId: String? = null,
    /**
     * Only when the phone's WebView cannot keep separate profiles: the
     * institution whose session the single shared WebView storage holds.
     * Switching to another institution then clears that storage first.
     */
    val sharedSessionOwner: String? = null,
    /** Named WebView profiles of removed institutions still to delete (they were in use). */
    val pendingProfileDeletions: Set<String> = emptySet(),
    /** Set when the registry was created from an earlier single-institution install. */
    val migratedFrom: String? = null,
) {
    val active: Institution? get() = institutions.firstOrNull { it.id == activeId }

    fun find(id: String?): Institution? = institutions.firstOrNull { it.id == id }

    fun byHost(host: String): Institution? = institutions.firstOrNull { it.learnHost.equals(host, ignoreCase = true) }

    sealed interface Change {
        data class Done(val registry: InstitutionRegistry, val institution: Institution) : Change

        /** The address belongs to a tested institution: use that profile instead. */
        data class UseKnown(val known: KnownInstitution) : Change

        /** The same Learn host is already remembered. */
        data class AlreadyAdded(val existing: Institution) : Change

        data class Invalid(val problem: NameProblem) : Change

        /** A tested institution's address cannot be edited. */
        data object FixedAddress : Change

        data object NotFound : Change
    }

    enum class NameProblem { EMPTY, TOO_LONG }

    /** Adds an institution the student typed ("Other institution"). It is never a tested profile. */
    fun addOther(name: String, address: InstitutionUrl.Result.Valid, id: String, now: Long): Change {
        val cleanName = when (val n = InstitutionNames.clean(name)) {
            is InstitutionNames.Result.Ok -> n.name
            is InstitutionNames.Result.Bad -> return Change.Invalid(n.problem)
        }
        KnownInstitutions.byHost(address.host)?.let { return Change.UseKnown(it) }
        byHost(address.host)?.let { return Change.AlreadyAdded(it) }
        require(InstitutionIds.isValid(id) && KnownInstitutions.byId(id) == null && find(id) == null) { "Invalid institution id" }
        val institution = Institution(
            id = id,
            name = cleanName,
            learnHost = address.host,
            entryPath = address.entryPath,
            knownProfile = null,
            // Microsoft Entra is the most common Blackboard sign-in; any other host is approved by the student.
            signInHosts = SignInHosts.MICROSOFT,
            collaborateRegions = CollaborateRegions.defaultCodes,
            platform = LearnPlatform.UNKNOWN,
            createdAt = now,
        )
        return Change.Done(copy(institutions = institutions + institution), institution)
    }

    /** Adds (or finds) a tested institution's profile. */
    fun addKnown(known: KnownInstitution, now: Long): Change {
        find(known.id)?.let { return Change.Done(this, it) }
        byHost(known.learnHost)?.let { return Change.AlreadyAdded(it) }
        val institution = known.create(now)
        return Change.Done(copy(institutions = institutions + institution), institution)
    }

    /**
     * Renames an institution and, for one the student added, changes its
     * address. A new Learn host means another Blackboard site: the caller
     * clears that institution's session and catalog
     * ([hostChanged]), and its approved sign-in hosts are reset.
     */
    fun edit(id: String, name: String, address: InstitutionUrl.Result.Valid?): Change {
        val current = find(id) ?: return Change.NotFound
        val cleanName = when (val n = InstitutionNames.clean(name)) {
            is InstitutionNames.Result.Ok -> n.name
            is InstitutionNames.Result.Bad -> return Change.Invalid(n.problem)
        }
        var next = current.copy(name = cleanName)
        if (address != null && (address.host != current.learnHost || address.entryPath != current.entryPath)) {
            if (current.knownProfile != null) return Change.FixedAddress
            if (address.host != current.learnHost) {
                KnownInstitutions.byHost(address.host)?.let { return Change.UseKnown(it) }
                byHost(address.host)?.let { return Change.AlreadyAdded(it) }
                next = next.copy(
                    learnHost = address.host,
                    signInHosts = SignInHosts.MICROSOFT,
                    platform = LearnPlatform.UNKNOWN,
                    verifiedAt = null,
                )
            }
            next = next.copy(entryPath = address.entryPath)
        }
        return Change.Done(replace(next), next)
    }

    fun hostChanged(before: Institution, after: Institution) = before.learnHost != after.learnHost

    /**
     * Forgets an institution. The active institution becomes "none" (the
     * student chooses again); jobs and files are untouched.
     */
    fun remove(id: String): InstitutionRegistry {
        if (find(id) == null) return this
        return copy(
            institutions = institutions.filterNot { it.id == id },
            activeId = activeId.takeUnless { it == id },
            sharedSessionOwner = sharedSessionOwner.takeUnless { it == id },
        )
    }

    fun setActive(id: String): InstitutionRegistry = if (find(id) == null) this else copy(activeId = id)

    /** The student approved [host] as a sign-in page of institution [id] (validated by [InstitutionUrl.validSignInHost]). */
    fun approveSignInHost(id: String, host: String): InstitutionRegistry {
        val current = find(id) ?: return this
        if (current.knownProfile != null) return this // a tested profile keeps its reviewed hosts only
        val approved = current.signInHosts - SignInHosts.MICROSOFT
        if (host in current.signInHosts || approved.size >= SignInHosts.MAX_APPROVED) return this
        return replace(current.copy(signInHosts = current.signInHosts + host))
    }

    /** Forgets every sign-in host the student approved (the reviewed ones stay). */
    fun resetSignInHosts(id: String): InstitutionRegistry {
        val current = find(id) ?: return this
        val reviewed = KnownInstitutions.byId(current.knownProfile)?.signInHosts ?: SignInHosts.MICROSOFT
        return replace(current.copy(signInHosts = reviewed))
    }

    /** An authenticated Learn page of [id] was seen: records its experience the first time. */
    fun recordVerified(id: String, platform: LearnPlatform, now: Long): InstitutionRegistry {
        val current = find(id) ?: return this
        val next = current.copy(
            platform = if (current.platform == LearnPlatform.UNKNOWN) platform else current.platform,
            verifiedAt = current.verifiedAt ?: now,
        )
        return if (next == current) this else replace(next)
    }

    private fun replace(institution: Institution) = copy(institutions = institutions.map { if (it.id == institution.id) institution else it })
}

object InstitutionNames {
    const val MAX_LENGTH = 80

    sealed interface Result {
        data class Ok(val name: String) : Result
        data class Bad(val problem: InstitutionRegistry.NameProblem) : Result
    }

    fun clean(raw: String): Result {
        val name = raw.filterNot { it.isISOControl() }.trim().replace(Regex("\\s+"), " ")
        return when {
            name.isEmpty() -> Result.Bad(InstitutionRegistry.NameProblem.EMPTY)
            name.length > MAX_LENGTH -> Result.Bad(InstitutionRegistry.NameProblem.TOO_LONG)
            else -> Result.Ok(name)
        }
    }
}

object InstitutionIds {
    private val VALID = Regex("[a-z0-9][a-z0-9-]{2,39}")

    fun isValid(id: String?): Boolean = id != null && VALID.matches(id)

    /** A new ID for an institution the student adds: `i-` and 16 hex characters from [random]. */
    fun create(random: java.util.Random): String = "i-" + (0 until 8).joinToString("") { "%02x".format(random.nextInt(256)) }
}

/**
 * WebView profile of each institution: the Default profile for the reference
 * institution (so a session saved before multi-institution support stays
 * valid), a named profile for every other institution.
 */
object WebProfileNames {
    const val DEFAULT = "Default"

    fun forInstitution(institution: Institution): String =
        if (institution.knownProfile == KnownInstitutions.PSB_ACADEMY_ID) DEFAULT else "lectra-${institution.id}"
}

/** Plain-text encoding (java.util.Properties); entries that fail validation are dropped. */
object InstitutionRegistryCodec {
    private const val VERSION = "1"

    fun encode(r: InstitutionRegistry): Properties = Properties().apply {
        this["version"] = VERSION
        r.activeId?.let { this["active"] = it }
        r.sharedSessionOwner?.let { this["sharedOwner"] = it }
        r.migratedFrom?.let { this["migratedFrom"] = it }
        if (r.pendingProfileDeletions.isNotEmpty()) this["pendingProfileDeletions"] = r.pendingProfileDeletions.sorted().joinToString(",")
        this["count"] = r.institutions.size.toString()
        r.institutions.forEachIndexed { i, inst ->
            this["i.$i.id"] = inst.id
            this["i.$i.name"] = inst.name
            this["i.$i.host"] = inst.learnHost
            this["i.$i.path"] = inst.entryPath
            inst.knownProfile?.let { this["i.$i.known"] = it }
            this["i.$i.signIn"] = inst.signInHosts.sorted().joinToString(",")
            this["i.$i.regions"] = inst.collaborateRegions.sorted().joinToString(",")
            this["i.$i.platform"] = inst.platform.name
            this["i.$i.created"] = inst.createdAt.toString()
            inst.verifiedAt?.let { this["i.$i.verified"] = it.toString() }
        }
    }

    fun decode(p: Properties): InstitutionRegistry? {
        if (p.getProperty("version") != VERSION) return null
        val count = p.getProperty("count")?.toIntOrNull()?.coerceIn(0, 100) ?: 0
        val list = (0 until count).mapNotNull { i -> decodeOne(p, i) }.distinctBy { it.id }.distinctBy { it.learnHost }
        val ids = list.map { it.id }.toSet()
        return InstitutionRegistry(
            institutions = list,
            activeId = p.getProperty("active")?.takeIf { it in ids },
            sharedSessionOwner = p.getProperty("sharedOwner")?.takeIf { it in ids },
            pendingProfileDeletions = p.getProperty("pendingProfileDeletions").orEmpty().split(',')
                .filter { it.startsWith("lectra-") && InstitutionIds.isValid(it.removePrefix("lectra-")) }.toSet(),
            migratedFrom = p.getProperty("migratedFrom")?.takeIf { it.length <= 40 },
        )
    }

    private fun decodeOne(p: Properties, i: Int): Institution? = runCatching {
        val id = p.getProperty("i.$i.id")?.takeIf(InstitutionIds::isValid) ?: return null
        val host = p.getProperty("i.$i.host") ?: return null
        val path = p.getProperty("i.$i.path") ?: "/"
        val address = InstitutionUrl.validate("https://$host$path", allowTestDomains = true) as? InstitutionUrl.Result.Valid ?: return null
        if (address.host != host || address.pathDropped) return null
        val known = p.getProperty("i.$i.known")?.let { KnownInstitutions.byId(it) }
        // A tested profile is only valid with its own ID and host.
        if (known != null && (known.id != id || known.learnHost != host)) return null
        val name = (InstitutionNames.clean(p.getProperty("i.$i.name").orEmpty()) as? InstitutionNames.Result.Ok)?.name ?: return null
        val signIn = p.getProperty("i.$i.signIn").orEmpty().split(',').filter { it.isNotBlank() }
            .mapNotNull { InstitutionUrl.validSignInHost(it, host, allowTestDomains = true) }.toSet()
        Institution(
            id = id,
            name = name,
            learnHost = host,
            entryPath = path,
            knownProfile = known?.id,
            signInHosts = if (known != null) known.signInHosts else signIn,
            collaborateRegions = p.getProperty("i.$i.regions").orEmpty().split(',').filter { CollaborateRegions.byCode(it) != null }.toSet(),
            platform = p.getProperty("i.$i.platform")?.let { runCatching { LearnPlatform.valueOf(it) }.getOrNull() } ?: LearnPlatform.UNKNOWN,
            createdAt = p.getProperty("i.$i.created")?.toLongOrNull() ?: 0,
            verifiedAt = p.getProperty("i.$i.verified")?.toLongOrNull(),
        )
    }.getOrNull()
}
