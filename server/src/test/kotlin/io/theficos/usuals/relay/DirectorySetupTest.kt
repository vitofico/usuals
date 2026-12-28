package io.theficos.usuals.relay

import com.google.common.truth.Truth.assertThat
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.server.testing.*
import io.theficos.usuals.sync.Wire
import org.junit.Test

class DirectorySetupTest {
    @Test fun onboardingAdvertisesActualDirectoryPolicyIndependentlyOfInvitations() = TestDatabase().use { database ->
        database.db.migrate()
        val f = RelayFixture(database.db)
        database.db.fence(f.identity.serverId, "setup")
        for (visibility in listOf("all", "collaborators")) testApplication {
            val web = WebIdentity(WebIdentityConfig(f.origin, null, true, directory = visibility), database.db, f.auth)
            application { relayModule(f.relay, webIdentity = web) }
            val config = Wire.json.decodeFromString(WebAuthConfig.serializer(), client.get("/auth/config").bodyAsText())
            assertThat(config.directoryVisibility).isEqualTo(visibility)
            assertThat(config.invitationOnly).isFalse()
            assertThat(config.localEnabled).isTrue()
        }
    }
}
