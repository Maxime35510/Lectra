package com.lectra.app.institution

import com.lectra.app.web.BlackboardWebPolicy

/** Institutions for unit tests: PSB Academy's tested profile and fictitious ones on reserved domains. */
object TestInstitutions {
    val PSB: Institution = KnownInstitutions.PSB_ACADEMY.create(now = 0)
    val PSB_POLICY = BlackboardWebPolicy(PSB)

    /** A fictitious institution a student added ("Other institution"), Collaborate in the same region. */
    val NORTHWIND = Institution(
        id = "i-0000000000000001",
        name = "Northwind University",
        learnHost = "learn.northwind.example",
        signInHosts = SignInHosts.MICROSOFT + "sso.northwind.example",
        collaborateRegions = setOf("au"),
        createdAt = 0,
    )

    /** Another fictitious institution, with no Collaborate region. */
    val CONTOSO = Institution(
        id = "i-0000000000000002",
        name = "Contoso Institute",
        learnHost = "contoso.blackboard.example",
        signInHosts = setOf("idp.contoso.example"),
        createdAt = 0,
    )

    fun valid(url: String, allowTest: Boolean = true): InstitutionUrl.Result.Valid =
        InstitutionUrl.validate(url, allowTest) as InstitutionUrl.Result.Valid
}
