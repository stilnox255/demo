package de.ingoschindler.infrastructure.security;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsStringIgnoringCase;

/**
 * Pins that a 401 problem body still carries the authentication challenge (ADR-08).
 *
 * <p>The suite runs with the OIDC tenant disabled, and without a tenant there is no mechanism to
 * issue a challenge. This class turns the tenant on with a fixed public key, so the bearer
 * mechanism is live without a Keycloak to discover. The key belongs to no issuer; no token here
 * can pass validation, which is what both tests need.</p>
 */
@QuarkusTest
@TestProfile(AuthenticationChallengeTest.OidcTenantEnabledProfile.class)
class AuthenticationChallengeTest {

    static final String PROTECTED = "/api/demo-items";

    @Test
    void anonymousCallerGetsTheBearerChallengeAndProblemDetails() {
        given().when().get(PROTECTED).then().statusCode(401).header("WWW-Authenticate", equalTo("Bearer"))
                .contentType("application/problem+json").body("type", equalTo("urn:starter:error:unauthorized"))
                .body("status", equalTo(401));
    }

    @Test
    void rejectedTokenGetsTheSameAnswerWithoutTheReason() {
        given().header("Authorization", "Bearer not-a-jwt").when().get(PROTECTED).then().statusCode(401)
                .header("WWW-Authenticate", equalTo("Bearer")).contentType("application/problem+json")
                .body("type", equalTo("urn:starter:error:unauthorized"))
                .body("detail", equalTo("Authentication is required to access this resource."))
                .body(not(containsStringIgnoringCase("jwt")));
    }

    /** Enables the bearer mechanism with a local public key instead of a discovered JWKS. */
    public static class OidcTenantEnabledProfile implements QuarkusTestProfile {

        static final String UNRELATED_PUBLIC_KEY = "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA7gJnYaCbuGW7wAkkKMfuunPdB3tBDvO39"
                + "IsNYNsHmlghHaGpUJCsPzSxfzUZjHS9PfSRTaMXcZ+xaJSv/9vaeyjwdhGNh72xE34ssIL6ro+TVuvr4nExqfOkRidTs0PTIYEyI7"
                + "vBTYU9VJIFSBGwnpwO7zxCcs8TiwCpvZ4EgvPP6iSlN77Sc8mcWOKYMuUC7CISLFXJ/ONvf3FrkuSxRvjM0nmIkQUfTZLHblHMGM"
                + "tOvuDUaz05kW+gGE+thcrrN0E1ykrn00hIn7shroH2oqOOTRW/vkSOG0BDinvUws6enyD1qE76+0TS6STmJDHJMZVj9PYWt4GGWo"
                + "yqveHeiQIDAQAB";

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("%test.quarkus.oidc.tenant-enabled", "true", "%test.quarkus.oidc.public-key",
                    UNRELATED_PUBLIC_KEY);
        }
    }
}
