# ADR-49: Unannotated Endpoints Are Denied

**Status:** Accepted
**Reversibility:** high. One build-time property and one test class. Removing the
property makes unannotated endpoints public again; removing the test drops the
build-time check.

## Context

Access control in this backend has two layers. The HTTP path policy in
`application.properties` permits `/*`, and the decision is made on the resource by
its security annotation: `@RolesAllowed("user")` on `DemoItemsResource`,
`@RolesAllowed("admin")` on the archive trigger, `@PermitAll` on the signed
download. The path policy stays open for a reason that still holds: a deny-all
policy plus an allow list of paths puts the access rules in two places, and those
two places drift apart.

The gap was in the JAX-RS layer. Quarkus REST had no default for an endpoint
without a security annotation, so such an endpoint was public. A new resource
class that forgot `@RolesAllowed` compiled, passed its happy-path tests, and
answered anyone. `AppConfigResource` was public this way, by omission, and only
the fact that it is meant to be public made that correct. A test in the suite
showed the hole directly: a test-only resource with no annotation answered 200 to
an anonymous caller.

Quarkus has a switch for exactly this, `quarkus.security.jaxrs.deny-unannotated-endpoints`.
What it does in 4.0.1, read from the config model and the deployment processors in
`quarkus-rest-common-deployment` and `quarkus-rest-deployment`:

- It is a build-time property (`JaxRsSecurityConfig.denyJaxRs`, default `false`).
  When set, the processor registers `@DenyAll` as the default security check for
  JAX-RS endpoints.
- The default applies only to a resource method that has no security annotation
  on itself or on its class. Any of `@PermitAll`, `@RolesAllowed`, `@DenyAll`,
  `@Authenticated`, `@PermissionsAllowed` or an `@AuthorizationPolicy` counts, and
  a class-level annotation covers all of its methods.
- A denied request is answered like a failed `@RolesAllowed`: 401 for an anonymous
  caller, 403 for an authenticated one. Both raise the same security exceptions as
  a failed `@RolesAllowed`, so they get the same problem+json body, with the
  `WWW-Authenticate` challenge on the 401 (ADR-08).
- The check runs in the handler chain of the matched resource method. A path that
  matches no resource still gets the existing problem+json 404. Routes outside
  JAX-RS (`/q/health`, `/q/metrics`, the OpenAPI document) are not affected.
- It is independent of the HTTP path policy and of lazy authentication. The path
  policy still lets the request through, and the default check resolves the
  identity when it runs, the same way `@RolesAllowed` does under
  `quarkus.http.auth.proactive=false` (ADR-23).

## Decision

Two layers, each catching the same mistake at a different time.

**Runtime: fail closed.** `quarkus.security.jaxrs.deny-unannotated-endpoints=true`,
with the reason next to the key. An endpoint that says nothing is `@DenyAll`.
A forgotten annotation now gives an endpoint nobody can call. Somebody notices
that quickly. An endpoint everybody can call goes unnoticed.

**Build: fail early.** `SecurityAnnotationArchitectureTest` requires every endpoint
to state its protection. An endpoint is a method on a `@Path` class that carries an
HTTP method designator (`@GET`, `@POST` and so on, or any annotation meta-annotated
with `@HttpMethod`), or its own `@Path` as a sub-resource locator. The method or its
class must carry `@PermitAll`, `@RolesAllowed`, `@DenyAll` or `@Authenticated`. The
failure names the method and points here. Without this rule, the runtime layer alone
would turn a forgotten annotation into an endpoint that silently returns 401 until a
client calls it.

Every endpoint states its protection, with the same access as before.
`AppConfigResource` carries `@PermitAll` because the frontend fetches it before login.

Each layer has a test that shows it fires. `DenyUnannotatedEndpointsTest` deploys an
unannotated resource from the test source set and expects a 401 problem anonymously
and a 403 problem with a signed-in user; the same class is the negative case the ArchUnit test checks
its rule against. The ArchUnit rule imports production classes only, so that
fixture does not fail the build.

## Alternatives considered

**Deny-all HTTP path policy with an allow list.** Closes the hole too, but at the
path level. Every public endpoint would then need an entry in
`application.properties` as well as its annotation, so the access rules live in two
places that disagree as soon as one of them changes. That is the reason the
permit-all policy exists, and it still holds.

**Only the ArchUnit rule.** Catches the mistake in the build, but the runtime stays
fail-open. A rule can be skipped, weakened, or miss an endpoint shape it does not
know about, such as an annotation the predicate does not recognise. If that
happens the endpoint ships public. A guard whose failure mode is a security hole
needs a fallback that fails closed.

**Only the property.** Fails closed, but a forgotten annotation is found by a client
getting 401, possibly in production. The rule costs one test class and turns that
into a build failure with the reason attached.

**A custom `ContainerRequestFilter`.** A hand-rolled filter would have to find the
matched method, read its annotations and those of its class, and reproduce what
Quarkus already does at build time. It would run on every request, sit outside the
framework's security checks, and be one more thing to get wrong. Rejected because
the platform ships this switch.

**`quarkus.security.jaxrs.default-roles-allowed`.** Makes unannotated endpoints
require a role instead of denying them. That picks an access level on the
developer's behalf, which is the opposite of what we want: the annotation should be
a conscious choice, and a missing one should not quietly mean "any user".

## Consequences

- Every new endpoint needs a deliberate annotation. A public one says
  `@PermitAll`; nothing is public by accident anymore.
- Test-only resources under `src/test/java` are deployed in `@QuarkusTest` and fall
  under the same default. The fixtures carry `@PermitAll`, and a new one needs it
  too or it answers 401.
- The ArchUnit rule accepts four annotations. Runtime also accepts
  `@PermissionsAllowed` and `@AuthorizationPolicy`. If a project grown from this one
  adopts either, add it to `SECURITY_ANNOTATIONS` in the rule.
- The property is fixed at build time, so it cannot be switched off through the
  environment.

## Related

- ADR-19: the signed download, the one `@PermitAll` endpoint that authorizes by itself
- ADR-23: lazy authentication and the permit-all path policy
- ADR-45: how a token is validated once an endpoint asks for the identity
