package cta.app

import io.zonky.test.db.AutoConfigureEmbeddedDatabase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * `public-pages-moved` is seeded off. When an admin turns it on, the dashboard's own public pages
 * (/organisation-device-request, /delivery-booking) send visitors to the standalone public app
 * (request.communitytechaid.org.uk). The dashboard reads it anonymously, before login, through
 * featureFlagsPublic, so it must appear there.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@AutoConfigureEmbeddedDatabase(type = AutoConfigureEmbeddedDatabase.DatabaseType.POSTGRES)
class PublicPagesMovedFlagSeedTest {
    @MockitoBean
    lateinit var jwtDecoder: JwtDecoder

    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var featureFlags: FeatureFlagRepository

    @Test
    fun `the flag is seeded off`() {
        val flag = featureFlags.findById("public-pages-moved")
        assertThat(flag).isPresent
        assertThat(flag.get().enabled).isFalse()
    }

    @Test
    fun `an anonymous caller sees it in featureFlagsPublic`() {
        mockMvc
            .perform(
                post("/graphql")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"query":"{ featureFlagsPublic { key enabled } }"}"""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.featureFlagsPublic[?(@.key == 'public-pages-moved')].enabled").value(false))
    }
}
