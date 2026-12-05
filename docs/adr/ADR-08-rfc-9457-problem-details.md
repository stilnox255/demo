# ADR-08: RFC 9457 Problem Details for Errors

**Status:** Accepted
**Reversibility:** medium — the error body is part of the contract, but only the error path.

## Context

Error responses get invented per endpoint. One returns `{"error": "not found"}`,
another a bare string, a third an HTML page from the container's default error
handler. A client then needs a parser per endpoint, and in practice writes none:
it checks the status code and shows a generic message, which is how "something
went wrong" becomes the entire error experience.

The framework's default is part of the problem. An unmapped exception produces
whatever the container decides, usually an HTML page, from a JSON API.

## Decision

RFC 9457 Problem Details for every error response, with
`Content-Type: application/problem+json`:

```json
{
  "type": "urn:starter:error:validation",
  "title": "Validation Failed",
  "status": 400,
  "detail": "Validation failed",
  "instance": "/api/demo-items",
  "errors": [ { "field": "name", "message": "must not be blank" } ]
}
```

- `type` is a URN a client can branch on, stable across wording changes.
  `about:blank` where the status alone says everything.
- `title` is human-readable and short; `detail` is specific to this occurrence.
- `instance` is the request path, filled from the request URI where one is
  available.
- `errors` is a documented extension member for field-level validation, so a
  client can annotate a form from one response.

Every layer that can produce an error produces this shape: bean-validation
failures, persistence failures, domain exceptions, and a catch-all mapper for
anything unmapped. The catch-all matters most — it is what stops the container's
HTML page from reaching a client.

**Security failures use the same shape.** A failed security check (`@RolesAllowed`,
`@Authenticated`, or the deny-by-default of ADR-49) answers with these bodies:

| Status | `type` | `title` | `detail` |
|---|---|---|---|
| 401 | `urn:starter:error:unauthorized` | Unauthorized | Authentication is required to access this resource. |
| 403 | `urn:starter:error:forbidden` | Forbidden | You are not allowed to access this resource. |

This needed its own mapper. Quarkus REST registers mappers for its security
exceptions, and they answered 401 with `text/plain` "Not Authenticated" and 403 with
an empty body. Because `quarkus.http.auth.proactive=false`, every authentication and
authorization failure on a JAX-RS endpoint is thrown inside the JAX-RS chain, so a
mapper sees all of them. `SecurityExceptionMappers` maps `UnauthorizedException`
(no identity), `AuthenticationFailedException` (a token was sent and rejected) and
`io.quarkus.security.ForbiddenException` (an identity without the role). The
built-in mappers have priority 5001; ours have the default 5000, and for the same
exception type the lower number wins. Nothing is disabled, so removing our mapper
brings the old responses back.

A 401 keeps its `WWW-Authenticate` header. The mapper does not write the header. It
asks the request's `HttpAuthenticator` for the challenge, the same call the
built-in mapper makes, and copies the headers it returns. The OIDC bearer
mechanism returns `WWW-Authenticate: Bearer`. If the challenge is not a 401, for
example a login redirect, it is passed on without a body. A request without an
authenticator, as in the test suite where the OIDC tenant is off, gets the 401
problem without the header. The challenge is asynchronous, which is why these are
`@ServerExceptionMapper` methods returning `Uni` and not plain `ExceptionMapper`s.

`detail` is fixed text. The exception message can say why a token was rejected
(expired, wrong issuer, bad signature), and that is for the log, not for the
caller. `AuthenticationRedirectException` and `AuthenticationCompletionException`
stay with the Quarkus mappers: they belong to the browser code flow, which this
service tenant does not use, and a redirect is not an error.

**A 500 never leaks the cause.** `detail` is a fixed generic sentence; the
exception goes to the log with the correlation ids. An exception message is a
gift to an attacker and rarely useful to the caller.

## Rationale

The standard exists, is implemented by client libraries, and answers the
questions a house format would have to answer anyway — a machine-readable code, a
human message, a per-occurrence detail. Inventing one costs the same effort and
the documentation on top.

## Consequences

- Error mappers are infrastructure, not per-resource code.
- The `errors` extension is non-standard but documented; RFC 9457 explicitly
  allows extension members.
- Log level per mapper follows ADR-14, so a 404 does not arrive as an error. A 401
  or 403 is a client outcome and logs at DEBUG.
- The security mapper depends on a Quarkus internal detail: the priority of the
  built-in mappers. `DenyUnannotatedEndpointsTest`, `AuthenticationChallengeTest`
  and the 401/403 cases in `DemoItemsResourceIT` assert the content type and the
  challenge header, so an upgrade that changes the priority fails the build.

## Related

- ADR-09 — what produces the validation errors
- ADR-14 — how these responses are logged
- ADR-49: the deny-by-default check whose 401 and 403 use this shape
