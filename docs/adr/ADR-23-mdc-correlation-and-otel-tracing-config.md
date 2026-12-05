# ADR-23: MDC Correlation and Explicit Tracing Configuration

**Status:** Accepted
**Reversibility:** high — filters and configuration.

## Context

A log line without correlation is nearly useless in an incident. "Failed to load
item" tells you it happened; it does not tell you which user, which request, or
what else that request did. Reconstructing a request from timestamps works while
there is one user.

Distributed tracing solves part of this, and brings its own trap: the tracing
exporter defaults to sending spans to a collector at a well-known local address.
With no collector there, the exporter retries in the background forever and logs
about each failure — so an observability feature that is not fully set up becomes a
source of noise and CPU.

## Decision

**Correlation into the logging context.** A request filter puts the authenticated
user id into the MDC, and the tracing integration puts the trace and span ids
there. The console format carries all three on every line:

```
%d{HH:mm:ss} %-5p [userId=%X{userId} traceId=%X{traceId} spanId=%X{spanId}] (%t) %s%e%n
```

An anonymous request gets no `userId` key at all rather than a placeholder: an
empty value in a log query is indistinguishable from a missing one, and "no user"
is a fact worth being able to filter on.

**Authentication is lazy** — `quarkus.http.auth.proactive=false` — and that is what
makes the filter's job possible rather than harmful. Every path is permit-all at the
HTTP layer, with the security annotation on each endpoint doing the real gating; an
endpoint without one is denied (ADR-49). Under proactive authentication
the framework validates any `Authorization` header up front, so a stale or malformed
token turns a public request into a 401 before it reaches the endpoint; the
signed-download path, which authorizes by a token in the URL and ignores the header,
would break for anyone whose browser still holds an expired one. Lazy means resolving
the identity is what triggers validation, so the filter has to resolve it defensively:
an `AuthenticationException` there is treated exactly like an anonymous request, and
authorization stays where it belongs, on the endpoints that declare it.

**Propagation is pinned explicitly** to `tracecontext,baggage` rather than
inherited. Propagation is part of the contract with callers, so it should not
change because a library default changed.

**The exporter is switched off where there is no collector**, and today that is
every environment. Development and tests never had one, and neither does the
deployment: `deploy/` runs no OTLP collector and sets no `OTEL_*` variables, so a
production exporter would send spans to `localhost:4318` and fail on every batch.
The setting is one unprofiled `quarkus.otel.traces.exporter=none`, with the reason
written next to it so it does not read as an omission.

`none` was chosen over `quarkus.otel.traces.enabled=false` on purpose. Since Quarkus
4 the second one removes the tracer altogether: no spans, so no `traceId` or
`spanId` in the MDC and no W3C trace context passed on to downstream calls. With
`none` the spans are still created and still propagated; they are only not shipped
anywhere. The correlation in the log lines keeps working, and so does a caller's
trace id arriving in a `traceparent` header.

OpenTelemetry carries traces and nothing else. Quarkus 4 also turns on OTel metrics
and OTel logs by default; both are off (`quarkus.otel.metrics.enabled=false`,
`quarkus.otel.logs.enabled=false`), because metrics already reach Prometheus through
Micrometer and logs already reach the collector over syslog.

**Turning trace export on** needs a rebuild, since the exporter key is fixed at build
time. It also needs:

- a collector that accepts OTLP, reachable from the backend container, added to
  `deploy/` like any other service;
- the endpoint from the environment (ADR-24), through
  `QUARKUS_OTEL_EXPORTER_OTLP_TRACES_ENDPOINT`. Quarkus 4 defaults to `http/protobuf`
  on port 4318, not gRPC on 4317, and protocol and port have to match the
  collector;
- a sampling rate somebody chose. The Quarkus 4 default is `parentbased_traceidratio`
  at 10%, where Quarkus 3 sampled everything. Ten percent is a sensible start for
  real traffic and useless for following one request in a test environment, so set
  `quarkus.otel.traces.sampler.arg` per environment instead of inheriting it;
- the `%prod` exporter override and the config-shape test changed in the same
  commit.

**Structured output goes to the log pipeline, plain text to the console** (ADR-24
covers how the endpoint is configured). Two sinks, because they have two different
readers: `docker compose logs` is read by a person, the shipped copy is read by a
query engine. One JSON console would make the first unreadable; one plain-text sink
would make the second unqueryable.

Shipping goes over UDP. Log delivery must never apply backpressure to a request
thread because the collector is briefly down — best-effort is the right trade for
logs, and the wrong one for the request being logged.

## Rationale

The MDC filter is a few lines and turns every log line into something joinable.
The explicit exporter setting is the kind of configuration that only looks
redundant until an environment without a collector spends a week retrying.

## Alternatives considered

**`quarkus.otel.traces.enabled=false`.** The obvious key for "no tracing", and
before Quarkus 4 it behaved like `none`. It now turns the tracer off, which costs the
trace ids in every log line. That is the half of tracing this setup actually uses.

**Leave the exporter on and accept the noise.** That costs a retry loop and a warning
per failed batch, in an environment where nobody would read the spans anyway.

**Add a collector now.** The real fix if traces are wanted, and a new service with
its own storage and retention to run. Nothing here reads traces yet, so it waits
until something does.

## Consequences

- The console format, the exporter setting and the OTel signal switches are pinned
  by a configuration-shape test, with the reason in each assertion message, so the
  values cannot drift back silently.
- Trace ids in production logs are real ids from real spans, but no backend holds
  those spans. A trace id joins log lines to each other, not to a trace view.
- The MDC is cleared per request by the filter's own lifecycle. A leaked MDC entry
  attributes one user's id to the next request on that thread, which is a
  privacy bug, so the clearing is not optional.

## Related

- ADR-14 — the log levels these lines carry
- ADR-24 — where the collector address comes from
