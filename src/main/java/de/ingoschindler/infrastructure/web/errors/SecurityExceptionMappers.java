package de.ingoschindler.infrastructure.web.errors;

import de.ingoschindler.infrastructure.web.RequestUris;
import de.ingoschindler.kernel.problem.ProblemDetails;
import io.quarkus.security.AuthenticationFailedException;
import io.quarkus.security.ForbiddenException;
import io.quarkus.security.UnauthorizedException;
import io.quarkus.vertx.http.runtime.security.ChallengeData;
import io.quarkus.vertx.http.runtime.security.HttpAuthenticator;
import io.quarkus.vertx.http.runtime.security.HttpSecurityUtils;
import io.smallrye.mutiny.Uni;
import io.vertx.ext.web.RoutingContext;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;
import org.jboss.logging.Logger;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import java.net.URI;

/**
 * Renders the 401 and 403 of a failed security check as {@code application/problem+json} (ADR-08).
 *
 * <p>Quarkus REST ships its own mappers for these exception types, registered at priority 5001.
 * These methods use the default priority 5000, and for the same exception type the lower number
 * wins, so they replace the built-in ones without disabling anything.</p>
 *
 * <p>A 401 keeps the authentication challenge. The headers come from
 * {@link HttpAuthenticator#getChallenge}, the same call the built-in mapper makes, so the
 * {@code WWW-Authenticate} value is whatever the active mechanism sends ({@code Bearer} for the
 * OIDC service tenant). A challenge that is not a 401, such as a login redirect, is passed on
 * unchanged and gets no problem body. Getting the challenge is asynchronous, which is why these
 * are {@code @ServerExceptionMapper} methods returning {@link Uni} rather than a plain
 * {@code ExceptionMapper}.</p>
 *
 * <p>{@code AuthenticationRedirectException} and {@code AuthenticationCompletionException} stay
 * with the built-in mappers: both belong to the browser code flow, which this service tenant does
 * not use, and a redirect is not an error response.</p>
 *
 * <p>The body never carries the exception message, which can name the reason a token was
 * rejected. Both outcomes are client-side and log at DEBUG without a throwable (ADR-14).</p>
 */
public class SecurityExceptionMappers {

    static final URI UNAUTHORIZED_TYPE = URI.create("urn:starter:error:unauthorized");
    static final URI FORBIDDEN_TYPE = URI.create("urn:starter:error:forbidden");

    private static final Logger LOGGER = Logger.getLogger(SecurityExceptionMappers.class);

    @Inject
    RequestUris requestUris;

    @ServerExceptionMapper(UnauthorizedException.class)
    public Uni<Response> unauthorized(RoutingContext routingContext) {
        return challenge(routingContext);
    }

    @ServerExceptionMapper(AuthenticationFailedException.class)
    public Uni<Response> authenticationFailed(RoutingContext routingContext, AuthenticationFailedException exception) {
        // Keeps the failure visible to Quarkus security events, as the built-in mapper does.
        HttpSecurityUtils.addAuthenticationFailureToEvent(exception, routingContext);
        return challenge(routingContext);
    }

    @ServerExceptionMapper(ForbiddenException.class)
    public Response forbidden() {
        URI instance = currentUri();
        LOGGER.debugf("access_denied status=403 path=%s", pathOf(instance));
        return problem(403, FORBIDDEN_TYPE, "Forbidden", "You are not allowed to access this resource.", instance)
                .build();
    }

    private Uni<Response> challenge(RoutingContext routingContext) {
        URI instance = currentUri();
        LOGGER.debugf("authentication_required status=401 path=%s", pathOf(instance));
        HttpAuthenticator authenticator = routingContext.get(HttpAuthenticator.class.getName());
        if (authenticator == null) {
            return Uni.createFrom().item(unauthorized(instance).build());
        }
        return authenticator.getChallenge(routingContext).map(challenge -> withChallenge(challenge, instance))
                .onFailure().recoverWithItem(() -> unauthorized(instance).build());
    }

    private static Response withChallenge(ChallengeData challenge, URI instance) {
        if (challenge == null) {
            return unauthorized(instance).build();
        }
        Response.ResponseBuilder builder = challenge.status == 401
                ? unauthorized(instance)
                : Response.status(challenge.status);
        challenge.getHeaders().forEach((name, value) -> builder.header(name.toString(), value));
        return builder.build();
    }

    private static Response.ResponseBuilder unauthorized(URI instance) {
        return problem(401, UNAUTHORIZED_TYPE, "Unauthorized", "Authentication is required to access this resource.",
                instance);
    }

    private static Response.ResponseBuilder problem(int status, URI type, String title, String detail, URI instance) {
        return Response.status(status).type(ProblemDetails.MEDIA_TYPE)
                .entity(ProblemDetails.of(type, status, title, detail, instance));
    }

    private URI currentUri() {
        return requestUris == null ? null : requestUris.currentOrNull();
    }

    private static String pathOf(URI instance) {
        return instance == null ? "?" : instance.getPath();
    }
}
