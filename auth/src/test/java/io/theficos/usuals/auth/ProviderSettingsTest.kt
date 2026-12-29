package io.theficos.usuals.auth

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

class ProviderSettingsTest {

    @Test
    fun `provider defaults preserve model and locality choices`() {
        val cases = listOf(
            ProviderSettings.anthropic() to ProviderSettings(
                ProviderKind.ANTHROPIC, "Anthropic", "", ProviderSettings.DEFAULT_ANTHROPIC_MODEL, false,
            ),
            ProviderSettings.ollama(isLocal = true) to ProviderSettings(
                ProviderKind.OLLAMA, "Ollama", ProviderSettings.DEFAULT_OLLAMA_BASE_URL, "", true,
            ),
            ProviderSettings.ollama("https://ollama.example.com", isLocal = false) to ProviderSettings(
                ProviderKind.OLLAMA, "Ollama", "https://ollama.example.com", "", false,
            ),
            ProviderSettings.openAiCompatible("http://192.168.1.20:8080/v1", "qwen2.5:7b", isLocal = true) to ProviderSettings(
                ProviderKind.OPENAI_COMPATIBLE, "Custom endpoint", "http://192.168.1.20:8080/v1", "qwen2.5:7b", true,
            ),
            ProviderSettings.openAiCompatible("https://gateway.example.com/v1", "llama3.1", isLocal = true) to ProviderSettings(
                ProviderKind.OPENAI_COMPATIBLE, "Custom endpoint", "https://gateway.example.com/v1", "llama3.1", true,
            ),
        )
        for ((actual, expected) in cases) {
            assertWithMessage(expected.baseUrl).that(actual).isEqualTo(expected)
        }
    }

    /**
     * Structural half of invariant 5: there is no field here that could hold a
     * key, so there is nothing for the generated `toString()` to leak. If
     * someone adds one, this fails.
     */
    @Test
    fun `settings carry no secret to print`() {
        val settings = ProviderSettings.openAiCompatible(
            baseUrl = "https://gateway.example.com/v1",
            model = "llama3.1",
            label = "The box in the study",
            isLocal = false,
        )

        val fieldNames = ProviderSettings::class.java.declaredFields
            .map { it.name.lowercase() }
            .filterNot { it.startsWith("\$") }

        for (name in fieldNames) {
            assertWithMessage("ProviderSettings gained a field named '$name'")
                .that(name)
                .isNoneOf("key", "apikey", "token", "secret", "password", "credential")
        }
        assertThat(settings.toString()).contains("The box in the study")
    }
}
