package de.ingoschindler.infrastructure.security;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.equalTo;

/**
 * Pins the runtime half of ADR-49: a JAX-RS endpoint without a security annotation is denied, not
 * public. {@code quarkus.security.jaxrs.deny-unannotated-endpoints} is a build-time switch, so this is
 * the only place that notices if somebody removes it or a Quarkus upgrade changes what it means.
 *
 * <p>The fixture below lives in the test source set on purpose. Test classes are part of the
 * application in a {@code @QuarkusTest}, so it gets deployed like any production resource, while
 * the ArchUnit rule that would reject it only imports production classes. That one class is also
 * the negative case for {@code SecurityAnnotationArchitectureTest}.</p>
 *
 * <p>The denial goes through the same exception mappers as a failed {@code @RolesAllowed}, so the
 * body is the problem+json of ADR-08. The {@code WWW-Authenticate} challenge is covered by
 * {@code AuthenticationChallengeTest}, because the suite runs with the OIDC tenant disabled.</p>
 */
@QuarkusTest
class DenyUnannotatedEndpointsTest {

    static final String PATH = "/test/security/unannotated";

    @Test
    void anonymousCallerIsRejectedWith401ProblemDetails() {
        given().when().get(PATH).then().statusCode(401).contentType("application/problem+json")
                .body("type", equalTo("urn:starter:error:unauthorized")).body("title", equalTo("Unauthorized"))
                .body("status", equalTo(401))
                .body("detail", equalTo("Authentication is required to access this resource."))
                .body("instance", endsWith(PATH));
    }

    @Test
    @TestSecurity(user = "alice", roles = {"user", "admin"})
    void authenticatedCallerIsRejectedWith403ProblemDetailsWhateverTheirRoles() {
        given().when().get(PATH).then().statusCode(403).contentType("application/problem+json")
                .body("type", equalTo("urn:starter:error:forbidden")).body("title", equalTo("Forbidden"))
                .body("status", equalTo(403)).body("detail", equalTo("You are not allowed to access this resource."))
                .body("instance", endsWith(PATH));
    }

    /** Deliberately without a security annotation. Do not "fix" it: being unannotated is the test. */
    @Path(PATH)
    public static class UnannotatedResource {

        @GET
        public String reachable() {
            return "this must never be served";
        }
    }
}
