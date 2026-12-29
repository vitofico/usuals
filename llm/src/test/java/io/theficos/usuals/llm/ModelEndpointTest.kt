package io.theficos.usuals.llm

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

class ModelEndpointTest {
    @Test fun localHttpRequiresConsentAndRejectsKeys() {
        for (url in listOf("http://localhost:11434/v1", "http://192.168.1.4", "http://[::1]", "http://ollama.local")) {
            assertThat(ModelEndpoint.permits(url, false, false)).isFalse()
            assertThat(ModelEndpoint.permits(url, true, true)).isFalse()
            assertThat(ModelEndpoint.permits(url, true, false)).isTrue()
        }
        assertThat(ModelEndpoint.permits("https://models.example/v1", false, true)).isTrue()
    }

    @Test fun consentCannotAuthorizePublicOrMalformedHttpEndpoints() {
        for (url in listOf("http://example.org", "http://10.0.0.1.example", "http://192.168.1.256",
            "http://user@localhost", "http://localhost:99999", "http://localhost/?key=x", "ftp://localhost")) {
            assertThat(ModelEndpoint.permits(url, true, false)).isFalse()
        }
    }

    /** The privacy label is only honest if this table is, including the hosts that look homely and are not. */
    @Test fun onlyAddressesInsideTheNetworkAreLocalByDefault() {
        val local = listOf("http://localhost:11434", "HTTP://LocalHost:11434", "http://127.0.0.1:11434/v1", "http://[::1]:11434",
            "http://192.168.1.42:11434", "http://10.0.0.7:8080/v1", "http://172.16.0.5:11434", "http://172.31.255.254",
            "https://ollama.local", " http://nas.local ", "http://user@192.168.0.9:11434/v1/chat")
        val hosted = listOf("http://172.15.0.1:11434", "http://172.32.0.1", "http://100.64.0.1", "https://ollama.example.com:11434/v1",
            "https://10.example.com", "https://192.168.example.com", "https://localhost.example.com", "https://user@api.example.com/v1",
            "http://", "not a url", "", "   ")
        for (url in local) assertWithMessage(url).that(ModelEndpoint.isLocal(url)).isTrue()
        for (url in hosted) assertWithMessage(url).that(ModelEndpoint.isLocal(url)).isFalse()
    }
}
