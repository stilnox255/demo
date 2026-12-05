package de.ingoschindler.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import io.quarkus.security.Authenticated;
import jakarta.annotation.security.DenyAll;
import jakarta.annotation.security.PermitAll;
import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.HttpMethod;
import jakarta.ws.rs.Path;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.util.List;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every JAX-RS endpoint states who may call it (ADR-49).
 *
 * <p>At runtime {@code quarkus.security.jaxrs.deny-unannotated-endpoints} already denies an endpoint
 * that says nothing, so a forgotten annotation is no longer a hole. It is still a bug: the endpoint
 * answers 401/403 to everyone, and nobody finds out until a client calls it. This rule moves that
 * finding to the build, with the reason attached.</p>
 *
 * <p>An endpoint is a method on a {@code @Path} class that carries an HTTP method designator
 * ({@code @GET}, {@code @POST}, ..., or any annotation meta-annotated with {@code @HttpMethod}), or
 * its own {@code @Path} (a sub-resource locator). The annotation may sit on the method or on its
 * class.</p>
 */
class SecurityAnnotationArchitectureTest {

    static final List<Class<? extends Annotation>> SECURITY_ANNOTATIONS = List.of(PermitAll.class, RolesAllowed.class,
            DenyAll.class, Authenticated.class);

    static final ArchRule ENDPOINTS_DECLARE_THEIR_PROTECTION = methods().that().areDeclaredInClassesThat()
            .areAnnotatedWith(Path.class).should(declareASecurityAnnotationOnItselfOrItsClass())
            .because("an endpoint without one is denied at runtime; say who may call it, and mark public"
                    + " endpoints @PermitAll (ADR-49)");

    @Test
    void everyEndpointDeclaresItsProtection() {
        ENDPOINTS_DECLARE_THEIR_PROTECTION.check(HexagonalArchitectureTest.CLASSES);
    }

    /**
     * The rule fires on the unannotated fixture that {@code DenyUnannotatedEndpointsTest} deploys. Imported by
     * package because the test class holding it is package-private.
     */
    @Test
    void ruleRejectsAnUnannotatedEndpoint() {
        JavaClasses fixture = new ClassFileImporter().importPackages("de.ingoschindler.infrastructure.security");

        AssertionError violation = assertThrows(AssertionError.class,
                () -> ENDPOINTS_DECLARE_THEIR_PROTECTION.check(fixture));
        assertTrue(violation.getMessage().contains("UnannotatedResource.reachable()"), violation.getMessage());
    }

    static ArchCondition<JavaMethod> declareASecurityAnnotationOnItselfOrItsClass() {
        return new ArchCondition<>(
                "declare @PermitAll, @RolesAllowed, @DenyAll or @Authenticated on the method or its class") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                if (!isEndpoint(method)) {
                    return;
                }
                boolean protectionDeclared = SECURITY_ANNOTATIONS.stream()
                        .anyMatch(a -> method.isAnnotatedWith(a) || method.getOwner().isAnnotatedWith(a));
                String message = "Endpoint " + method.getFullName()
                        + (protectionDeclared ? " declares" : " declares no") + " security annotation";
                events.add(new SimpleConditionEvent(method, protectionDeclared, message));
            }
        };
    }

    static boolean isEndpoint(JavaMethod method) {
        return method.isMetaAnnotatedWith(HttpMethod.class) || method.isAnnotatedWith(Path.class);
    }
}
