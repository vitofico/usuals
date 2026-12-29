package io.theficos.usuals.relay

class WebIdentityConfig(val origin: String, val oidc: OidcConfig?, val localEnabled: Boolean,
    val invitationOnly: Boolean = false, val directory: String = "all", val accountLimits: AccountLimits = AccountLimits()) {
    val secureCookies = java.net.URI(origin).scheme == "https"
    init {
        require(setting("USUALS_ORIGIN") { canonicalOrigin(origin, !secureCookies) } == origin)
        require(oidc == null || oidc.origin == origin)
        require(oidc != null || localEnabled)
        require(!invitationOnly || oidc != null) { "invalid_config:USUALS_INVITATION_ONLY" }
        require(directory in setOf("all", "collaborators")) { "invalid_config:USUALS_DIRECTORY" }
    }
    fun accepts(issuer: String) = issuer == oidc?.issuer || localEnabled && issuer == LOCAL_ISSUER
    fun administrator(issuer: String, subject: String, localAdmin: Boolean) =
        if (issuer == LOCAL_ISSUER) localEnabled && localAdmin else oidc?.let { issuer == it.issuer && subject in it.adminSubjects } == true
    companion object {
        const val LOCAL_ISSUER = "urn:usuals:local"
        fun fromEnvironment(origin: String, environment: Map<String, String> = System.getenv()): WebIdentityConfig? {
            val local = flag(environment, "USUALS_LOCAL_AUTH_ENABLED")
            val oidc = OidcConfig.fromEnvironment(origin, environment)
            val invited = flag(environment, "USUALS_INVITATION_ONLY")
            val limits = AccountLimits.fromEnvironment(environment)
            return if (oidc == null && !local) null else WebIdentityConfig(origin, oidc, local, invited, environment["USUALS_DIRECTORY"] ?: "all", limits)
        }
    }
}
