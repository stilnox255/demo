# ADR-48: Blocking Endpoints Run on Virtual Threads

**Status:** Accepted
**Reversibility:** high. One build-time property; rolling back is deleting it and
shipping a new image.

## Context

Every endpoint in this backend is blocking. They call use cases that go through
JDBC and Hibernate, the synchronous S3 client, and the Redis-backed cache, and
Quarkus REST runs all of them on the worker pool. That pool is sized at the larger
of 200 threads and eight per core. A request holds one of those threads for as long
as it waits on the database or on S3, so most of the pool is usually waiting, not
working.

Quarkus 4 adds a switch for this: `quarkus.rest.blocking.signatures.execution.mode`.
With `virtual-thread`, every endpoint the framework treats as blocking runs on a
virtual thread instead. Endpoints that return a reactive type stay on the event
loop, and an explicit `@Blocking`, `@NonBlocking` or `@RunOnVirtualThread` still
wins. This codebase has none of those annotations, so the switch covers every
endpoint.

The old objection was pinning. Up to JDK 23, a virtual thread that blocked inside a
`synchronized` block kept its carrier thread, and JDBC drivers, connection pools
and HTTP clients are full of `synchronized`. JEP 491, delivered in JDK 24, removed
that: a virtual thread now unmounts while blocked in a monitor or in
`Object.wait()`. This backend runs on Java 25. JEP 491 leaves pinning in place only
for native frames and class initialisation, and neither applies to a request path
here. The `jdk.VirtualThreadPinned` JFR event reports any pinning that is left.

## Decision

`quarkus.rest.blocking.signatures.execution.mode=virtual-thread`, application wide,
with the reason next to the key in `application.properties`.

## What changes under load

The worker pool was never meant to be a bulkhead, but it acted as one. With 200
threads, at most 200 requests could be inside the application at once, and request
201 queued in front of the pool where it cost almost nothing. On virtual threads
that limit is gone. Every request that arrives starts executing, and it stops at
the first resource that actually has a limit. In this application those limits
are:

- **The database pool.** `max-size=20` with `acquisition-timeout=PT5S`. Under
  overload, requests now pile up waiting for a connection, and the ones that wait
  longer than five seconds fail. That is the intended behaviour, in the sense of
  Release It!: a saturated pool is an overload signal, and failing fast beats
  queueing forever. It also means the acquisition timeout is now the main
  back-pressure mechanism, so the pool-saturation panel matters more than before.
- **S3.** The application uses the URL-connection client, which has no connection
  pool and therefore no concurrency cap of its own. The S3 limits are the transport
  timeouts (connect 3s, read 60s) and the fault-tolerance timeouts on
  `ObjectStorageAdapter` (ADR-20). Many concurrent downloads now each hold a socket
  until they finish or time out. If that becomes a problem, the fix is a
  `@Bulkhead` on the adapter, sized on purpose, rather than going back to the worker
  pool as an accidental one.
- **Memory.** A virtual thread is cheap, but a request that has read a multipart
  body or built a large response is not. The body size limit (`max-body-size=100M`)
  bounds a single request, not the sum of them.

The connection-pool formula in `application.properties` still holds; what it
counts as "threads" is now the number of requests that reach the database at the
same time, not a pool size.

## How the libraries behave on virtual threads

- **SmallRye Fault Tolerance `@Timeout`** (7.1.1) on a synchronous method records
  the calling thread and interrupts it when the timeout fires. On a platform thread
  that interrupt does not stop a blocking socket read; the thread stays stuck until
  the transport timeout. On a virtual thread, according to the `java.net.Socket`
  documentation in JDK 25, an interrupt during connect, read or write closes the
  socket and the call throws `SocketException`. So the method timeouts in ADR-20
  become effective rather than advisory for the S3 calls. That follows from the JDK
  documentation and the SmallRye bytecode; no test in this repository exercises it.
- **`@Retry`** delays on synchronous methods use `Thread.sleep`
  (`ThreadSleepDelay`), which unmounts a virtual thread instead of holding a
  carrier.
- **`@Transactional`** (Narayana) binds the transaction to the current thread
  through thread-local state, which a virtual thread has like any other thread. No
  Narayana documentation on virtual threads turned up either way, so this is
  unverified beyond the integration suite, which passes with the switch on and
  covers the transactional write paths.
- **Agroal** 3.2.1 checks `Thread.isVirtual()` in its connection acquisition path,
  so the pool is aware of virtual threads. What exactly it does differently was not
  examined.
- **MDC and tracing.** The integration suite's log lines show `userId`, `traceId`
  and `spanId` on `quarkus-virtual-thread-*` threads, so the correlation from ADR-23
  survives the switch.

## Alternatives considered

**Stay on the worker pool.** No change and no new risk. It keeps paying for
hundreds of platform threads that mostly wait, and it keeps an implicit
concurrency limit that nobody chose and that changes with the core count of the
machine it runs on.

**`@RunOnVirtualThread` per endpoint.** Lets the switch happen one endpoint at a
time and keeps the decision visible on the method. It costs an annotation on every
resource method, and it is easy to forget on the next one, which leaves the
application half on one model and half on the other. The global property can
still be overridden per endpoint with `@Blocking` if one turns out to need the
worker pool.

**A virtual-thread switch with an explicit concurrency limit in front of it.**
A `@Bulkhead` or a semaphore filter that recreates the old cap on purpose. Not done
yet, because no measurement says where the limit should sit; picking 200 again
would only rename the accident.

## Validation

This is a capacity question, so the integration suite only proves that nothing
breaks functionally. The evidence for the decision is a run of the Gatling module
(ADR-43) against a deployed environment, once on the previous image and once on
this one, with the same rate and the same seed:

- p99 and error rate of each scenario;
- pool saturation and acquisition-timeout errors from the Agroal metrics;
- `jdk.VirtualThreadPinned` events from a JFR recording on the backend.

If the virtual-thread run is worse, or shows acquisition timeouts the worker-pool
run did not, the property goes and a new image ships. Nothing else depends on it.

## Consequences

- Concurrency is bounded by the database pool and the S3 timeouts, not by a thread
  count. Under overload, clients see fast 5xx responses from acquisition timeouts
  instead of slow responses from a queue.
- Thread names in logs change from `executor-thread-*` to
  `quarkus-virtual-thread-*`. A log query or alert that matches on thread names
  needs updating.
- The key is fixed at build time, so neither the switch nor the rollback can be
  done through the environment.

## Related

- ADR-20: the fault-tolerance timeouts that now bound S3 calls
- ADR-22: the per-instance limits this changes
- ADR-23: the MDC correlation that has to survive the thread switch
- ADR-43: the capacity harness that validates it
