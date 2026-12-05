package de.ingoschindler.infrastructure.security;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;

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
 * <p>Only the status is asserted. The denial goes through Quarkus's own security exception mappers,
 * the same as a failed {@code @RolesAllowed}, which answer without a problem+json body.</p>
 */
@QuarkusTest
class DenyUnannotatedEndpointsTest {

    static final String PATH = "/test/security/unannotated";

    @Test
    void anonymousCallerIsRejectedWith401() {
        given().when().get(PATH).then().statusCode(401);
    }

    @Test
    @TestSecurity(user = "alice", roles = {"user", "admin"})
    void authenticatedCallerIsRejectedWith403WhateverTheirRoles() {
        given().when().get(PATH).then().statusCode(403);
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
