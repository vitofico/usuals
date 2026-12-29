package io.theficos.usuals.relay

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

class SettingsTest {
    private val origin = "https://usuals.example.org"

    @Test fun aWrongSettingIsNamedWithoutItsValue() {
        val shared = Files.createTempFile("usuals-shared-secret", ".txt")
        Files.writeString(shared, "x".repeat(32)); Files.setPosixFilePermissions(shared, PosixFilePermissions.fromString("rw-r-----"))
        val mail = mapOf("USUALS_EMAIL_INVITATIONS_ENABLED" to "true", "USUALS_SMTP_HOST" to "mail.example.org", "USUALS_SMTP_FROM" to "usuals@example.org")
        val sso = mapOf("USUALS_OIDC_ENABLED" to "true", "USUALS_OIDC_ISSUER" to "https://sso.example.org/", "USUALS_OIDC_CLIENT_ID" to "client", "USUALS_OIDC_CLIENT_SECRET_FILE" to shared.toString())
        val profile = """[{"id":"one","label":"One","baseUrl":"https://models.example.org/v1","model":"m","keyEnv":"MODEL_KEY"}]"""
        fun mail(name: String, value: String) = Triple(name, value) { MailConfiguration.fromEnvironment(origin, mail + (name to value)); Unit }
        fun web(name: String, value: String) = Triple(name, value) { WebIdentityConfig.fromEnvironment(origin, sso + (name to value)); Unit }
        fun ai(name: String, value: String) = Triple(name, value) { AiConfiguration.fromEnvironment(mapOf("USUALS_AI_PROFILES" to profile) + (name to value)); Unit }
        try {
            WebIdentityConfig.fromEnvironment(origin, sso); MailConfiguration.fromEnvironment(origin, mail); AiConfiguration.fromEnvironment(mapOf("USUALS_AI_PROFILES" to profile))
            for ((name, value, start) in listOf(
                mail("USUALS_EMAIL_INVITATIONS_ENABLED", "yes!"), mail("USUALS_SMTP_HOST", "bad host"), mail("USUALS_SMTP_PORT", "70000"), mail("USUALS_SMTP_PORT", "smtp!"),
                mail("USUALS_SMTP_STARTTLS", "yes!"), mail("USUALS_SMTP_STARTTLS", "false"), mail("USUALS_SMTP_FROM", "nobody!"), mail("USUALS_SMTP_PASSWORD_FILE", shared.toString()),
                mail("USUALS_INVITATIONS_PER_SENDER_MINUTE", "101"), mail("USUALS_INVITATIONS_PER_RECIPIENT_MINUTE", "11"), mail("USUALS_INVITATIONS_PER_MINUTE", "1001"),
                web("USUALS_OIDC_ENABLED", "yes!"), web("USUALS_OIDC_ISSUER", "https://sso.example.org/?bad query"), web("USUALS_OIDC_ADMIN_SUBJECTS", "someone!"), web("USUALS_OIDC_ALLOWED_GROUPS", "[17]"),
                web("USUALS_OIDC_REGISTRATION_ENABLED", "yes!"), web("USUALS_OIDC_LOCAL_HTTP", "yes!"), web("USUALS_OIDC_CLIENT_SECRET_FILE", "/nowhere/secret"),
                web("USUALS_LOCAL_AUTH_ENABLED", "yes!"), web("USUALS_INVITATION_ONLY", "yes!"), web("USUALS_DIRECTORY", "everyone!"),
                ai("USUALS_AI_PROFILES", "[{\"id\":\"private!\"}]"), ai("USUALS_AI_DEFAULT", "absent!"), ai("USUALS_AI_DAILY_LIMIT", "many!"), ai("USUALS_AI_DAILY_LIMIT", "10001"),
                ai("USUALS_AI_KEY_FILE", shared.toString()), ai("MODEL_KEY", "bad\nkey"),
                Triple("USUALS_LIST_KEY_FILE", shared.toString()) { ListCipher.fromEnvironment(mapOf("USUALS_LIST_KEY_FILE" to shared.toString())); Unit },
                Triple("USUALS_TRUSTED_PROXY_CIDRS", "10.1.0.0/99") { TrustedIngress.fromEnvironment(mapOf("USUALS_TRUSTED_PROXY_CIDRS" to "10.1.0.0/99")); Unit },
                Triple("USUALS_OPS_PORT", "port!") { number(mapOf("USUALS_OPS_PORT" to "port!"), "USUALS_OPS_PORT", 9090, 0..65535); Unit },
            )) {
                val error = assertThrows("$name=$value", IllegalArgumentException::class.java) { start() }
                assertWithMessage(value).that(error.message).isEqualTo("invalid_config:$name")
                assertThat(error).hasCauseThat().isNull()
            }
        } finally { Files.delete(shared) }
    }

    @Test fun onlyAKnownCommandWithAllItsArgumentsRuns() {
        for (known in listOf(emptyArray(), arrayOf("migrate"), arrayOf("list-rewrap", "old", "new"))) assertThat(usage(known)).isNull()
        for (wrong in listOf(arrayOf("migrat"), arrayOf("migrate", "now"), arrayOf("local-admin", "name"), arrayOf("--help"))) assertThat(usage(wrong)).contains("local-admin USERNAME SETUP_FILE")
    }
}
