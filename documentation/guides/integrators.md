---
title: Integrating your applications and APIs
description: How an application gets its tokens, and how an API checks a feature, counts against the quota pools and reads the parameters, with full and lightweight tokens, with the Java library for Spring Boot and Quarkus.
sidebar:
  order: 10
---

This guide is for the developers of the realm owner: the ones who build the applications that log users in, and the
APIs that sit behind Orgkeep. It goes task by task. The format of the token is not repeated here: each step links to the
page of the concepts that describes it.

What Orgkeep does: it puts the rights and the quotas of the user in the token, in the standard `resource_access` claim
and in a claim per catalog (see [The token](../../concepts/token/)). What it does not do: it does not count usage. Your
API checks the token, and keeps its own counters against the pools (see [Quotas and pools](../../concepts/quotas/)).

The examples use the names of the [demo stack](../../getting-started/): the realm `demo`, the catalog `prod`, the
organisation `acme`. Replace them with your own.

For a Java API, the work of the second half of this guide (verifying the token, checking a feature, counting against the
pools, reading the parameters) is done by [a library](#java-library): each section starts with it, and keeps the steps
for the other stacks.

## Two clients, two tokens

An application may need two kinds of token, from two different Keycloak clients.

| Client | clientId | For | Catalogs | Lightweight |
|---|---|---|---|---|
| Login client | the realm name (`demo`) | the APIs of the realm owner | `scope=<catalog>`, or the default catalogs | when the realm owner switches it |
| Orgkeep API | `orgkeep-api` | the REST API of Orgkeep (your own admin screens) | never | never |

Most applications only need the **login client**. `orgkeep-api` is for an application that builds its own screens on
the REST API of Orgkeep (core alone, without the dashboard).

### The login client

Both clients are public and use the authorization code flow with PKCE (`S256`). Orgkeep sets these settings back at
every start and on every update of the client (public, authorization code flow only, PKCE `S256`), so changing them in
the Keycloak console does not last. The authorization request asks for the
catalogs of the APIs you are going to call:

```
GET {issuer}/protocol/openid-connect/auth
    ?client_id=demo
    &response_type=code
    &scope=openid%20prod
    &redirect_uri=https://app.example.com/callback
    &code_challenge=...
    &code_challenge_method=S256
```

where `{issuer}` is `http://localhost:8280/realms/demo` in the demo. Then the application exchanges the code:

```
POST {issuer}/protocol/openid-connect/token
     grant_type=authorization_code
     client_id=demo
     code=...
     redirect_uri=https://app.example.com/callback
     code_verifier=...
```

**Mobile apps.** A native app uses the same flow with PKCE. Its redirect URI is on a private-use scheme in reverse
domain notation, such as `com.example.app:/callback` (RFC 8252), and the authorization request is opened in the system
browser, not in an embedded web view. The realm owner registers the URI on the login client (Configuration, Applications
tab), like a web redirect URI. A scheme without a dot (`myapp://callback`) is refused, and so is one with an
uppercase letter: an iOS app declares its URL scheme in lowercase. `orgkeep-api` accepts web URIs only, so it refuses
every app scheme.

Which catalogs end up in the token is explained in [Which catalogs are in the token](../../concepts/token/#which-catalogs-are-in-the-token).

### `orgkeep-api`

Same requests with `client_id=orgkeep-api` and `scope=openid`. Add `prompt=none` to the authorization request: the user
already has a Keycloak session from the first login, so no login page is shown. Each client has its own refresh token,
and one logout ends both sessions.

Orgkeep's API is called on behalf of a logged-in person (the realm owner or an org admin): a backend uses the token of
that person. A service account of an organisation cannot call it, because its token holds no role of the organisation.

The redirect URIs of both clients are set by the realm owner on the **Configuration** page, **Applications** tab (login
client) and **Orgkeep API** tab, or with `PUT /api/admin/login-client` and `PUT /api/admin/orgkeep-api-client`.

### Do not swap them

Send Orgkeep only `orgkeep-api` tokens, and your APIs only login client tokens:

- Orgkeep answers `401` to a lightweight token, which is what a login client token becomes once the realm owner turns
  lightweight tokens on;
- an API of the realm owner refuses an `orgkeep-api` token: it has no catalog in its audience.

### Service accounts

A backend that calls your APIs with no user gets its token by client credentials, with `client_id=org-<org>.<sa>` (see
[A service account](../../concepts/token/#a-service-account)). Service accounts call the APIs of the realm owner, not
Orgkeep's.

In the demo, the password grant is on for the login client only (see [Getting started](../../getting-started/#first-steps)),
never for `orgkeep-api`. It is for trying things by hand: use the code flow in an application.

## Verify the token in your API

Before reading anything, the API checks the token. How depends on whether it is a full or a lightweight token. The API
tells them apart by the claim `"lightweight": true` of the latter (see
[Lightweight tokens](../../concepts/token/#lightweight-tokens)).

### With the Java library

[orgkeep-token](https://github.com/orgkeep/orgkeep-token) is published on Maven Central, group `org.orgkeep`, one
version for its three modules: `orgkeep-token` (plain Java, no dependency), `orgkeep-token-spring` and
`orgkeep-token-quarkus`. The two framework modules bring the first one. In Maven:

```xml
<dependency>
    <groupId>org.orgkeep</groupId>
    <artifactId>orgkeep-token-spring</artifactId>            <!-- or orgkeep-token-quarkus, orgkeep-token -->
    <version>0.1.0</version>
</dependency>
```

and in Gradle:

```groovy
implementation 'org.orgkeep:orgkeep-token-spring:0.1.0'
```

**Spring Boot 4** (servlet stack, with `spring-boot-starter-oauth2-resource-server`). The auto-configuration is active
as soon as the catalog is set:

```properties
spring.security.oauth2.resourceserver.jwt.issuer-uri=http://localhost:8280/realms/demo
orgkeep.token.catalog=prod
# only for lightweight tokens: the credentials of the catalog client (the secret of the catalog)
orgkeep.token.introspection.client-secret=${CATALOG_CLIENT_SECRET:}
```

It maps the roles of the catalog to authorities (no prefix), requires the catalog in the audience, refuses a lightweight
token on the offline path, introspects it with a cache, and declares the beans used below. Spring Boot does not let a
library change your filter chain, so one line is yours: plug the resolver that sends each token to the right way.

```java
@Bean
SecurityFilterChain api(HttpSecurity http, LightweightTokenResolver resolver) throws Exception {
    return http
            .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
            .oauth2ResourceServer(server -> server.authenticationManagerResolver(resolver))   // the line to add
            .build();
}
```

Without that line the full tokens still work and a lightweight token gets a `401`, never an empty `200`. Add
`@EnableMethodSecurity` to a configuration class to use `@RequiresFeature` (below).

The introspection answers are cached until the token expires, at most `orgkeep.token.introspection.cache.max-ttl` (`5m`
by default) and at most `orgkeep.token.introspection.cache.max-size` of them (`10000`). When the name of Keycloak's
issuer is not reachable from your API (in Docker, for instance), set
`spring.security.oauth2.resourceserver.jwt.jwk-set-uri` to the internal URL of the keys next to `issuer-uri`, and
`orgkeep.token.introspection.uri` to the internal URL of the introspection, as the Spring example does.

**Quarkus** (3.x and 4.x, with `quarkus-oidc`). A plain library of CDI beans, not an extension: the OIDC configuration
stays in your `application.properties`, with two tenants, the second one always introspecting:

```properties
orgkeep.token.catalog=prod
# a build property: registers the resolver that sends the lightweight tokens to their tenant
orgkeep.token.lightweight-tenant-resolver.enabled=true

# the default tenant: full tokens, verified offline only
quarkus.oidc.auth-server-url=https://login.example.com/realms/acme
quarkus.oidc.application-type=service
quarkus.oidc.client-id=prod
quarkus.oidc.token.audience=prod
quarkus.oidc.token.allow-jwt-introspection=false
quarkus.oidc.token.allow-opaque-token-introspection=false

# the tenant "lightweight": always introspected, with the credentials of the catalog client
quarkus.oidc.lightweight.auth-server-url=https://login.example.com/realms/acme
quarkus.oidc.lightweight.application-type=service
quarkus.oidc.lightweight.client-id=prod
quarkus.oidc.lightweight.credentials.secret=${CATALOG_CLIENT_SECRET}
quarkus.oidc.lightweight.token.require-jwt-introspection-only=true
quarkus.oidc.token-cache.max-size=1000
quarkus.oidc.token-cache.time-to-live=5M
```

The library turns the roles of the catalog into Quarkus roles for both kinds of tokens, so there is no
`quarkus.oidc.roles.role-claim-path`, and refuses a lightweight token that reaches the default tenant. If you have your
own `TenantResolver`, leave the build property out and call `QuarkusLightweight.isMarked(bearer)` in it.

Both modules refuse, with a `401`, a lightweight token they did not introspect, and both read the catalog from
`orgkeep.token.catalog`. The README of the library has every setting.

### In any other stack

**A full token** is verified offline: signature with the keys of the realm (JWKS), `iss`, `exp`, and **`aud` must
contain your catalog**. The audience check matters: a token asked without the catalog, or from a user who has nothing in
it, has no catalog in `aud`, and must not get in.

**A lightweight token** holds no rights, so it is verified by introspection with the credentials of the catalog (the
secret the realm owner generates for it, see [Lightweight tokens](../../concepts/token/#lightweight-tokens)). Cache the
answer until the `exp` of the token, and treat **any** answer other than `200` as `401`, not only `"active": false`: for
instance Keycloak answers `400` for a member who left the organisation.

The pitfall: an API that only verifies JWTs accepts a lightweight token, since its signature is valid, and sees nothing
in it. Either refuse the marked tokens, or introspect them. Never accept a marked token on its own claims.

Reading the marker before verifying the token is safe: removing it breaks the signature (the token is then taken for a
full one and has no rights), and adding it to a forged token only sends it to Keycloak, which answers `"active": false`.

**Switching to lightweight tokens**, in this order: first every API learns to introspect (it also works with full
tokens), then the realm owner turns lightweight tokens on.

How it looks in each stack of the examples:

| Stack | How | Example |
|---|---|---|
| Spring Boot | `orgkeep-token-spring`: a resolver picks the JWT or the introspection per token | [greetings-api-spring](https://github.com/orgkeep/orgkeep-examples/tree/main/greetings-api-spring) |
| Quarkus | `orgkeep-token-quarkus`: two OIDC tenants and the `TenantResolver` of the library | [greetings-api-quarkus](https://github.com/orgkeep/orgkeep-examples/tree/main/greetings-api-quarkus) |
| Vert.x | the core module `orgkeep-token` reads the verified claims; two `OAuth2Auth` providers, chosen per token, verify them | [greetings-api-vertx](https://github.com/orgkeep/orgkeep-examples/tree/main/greetings-api-vertx) |
| API gateway | the gateway introspects and passes a full token to the API behind it (phantom token) | [gateway-go](https://github.com/orgkeep/orgkeep-examples/tree/main/gateway-go) |

The core module reads claims that your framework has already verified, as plain Java (`Map`, `List`, `String`,
`Number`, `Boolean`): it never parses a raw token. With Vert.x, convert the `JsonObject` of the verified token (a few
lines, in the example) and pass it to `OrgkeepToken.of(claims)`.

## Check a feature

The rights are roles of the catalog in `resource_access.<catalog>.roles`: `<product>:<feature>` for a feature of a
metered product (`billing:search`), `<product>` for a simple product (see
[The shape of the token](../../concepts/token/#the-shape-of-the-token)).

Answer `401` when there is no valid token, and `403` when the token is valid but does not give the feature. With the
library, put `@RequiresFeature("billing:search")` on the endpoint, or `@RequiresProduct("shop-repository")` for a simple
product. In Spring (after `@EnableMethodSecurity`):

```java
@GetMapping("/billing/search")
@RequiresFeature("billing:search")        // org.orgkeep.token.spring.RequiresFeature
ResponseEntity<?> search(OrgkeepToken token) { ... }
```

In Quarkus (`org.orgkeep.token.quarkus.RequiresFeature`; if you set
`quarkus.security.jaxrs.deny-unannotated-endpoints=true`, add `@Authenticated` to these methods too):

```java
@GET
@Path("/billing/search")
@RequiresFeature("billing:search")
public Response search() { ... }
```

They are the same as `hasAuthority("billing:search")` in the request rules of Spring and `@RolesAllowed("billing:search")`
in Quarkus. Without the library, map the roles of the catalog to authorities (Spring, no prefix; do it for the introspection answer
too). In Quarkus, `quarkus.oidc.roles.role-claim-path=resource_access/prod/roles` only works for full tokens: after an
introspection, Quarkus reads the roles in the claims of the JWT, which are empty for a lightweight token, so you also
need a `SecurityIdentityAugmentor` that adds the roles of `resource_access.prod.roles` read from the introspection answer
(this is what the library does). Elsewhere in plain Java,
`token.catalog("prod").hasFeature("billing", "search")` tells.

Check the feature before counting anything: a refused call must not use up a quota.

## Count against the pools

The pools of the user are in the claim of the product or of the feature (see
[Where the pools are in the token](../../concepts/quotas/#where-the-pools-are-in-the-token)), and each counter is keyed
by the organisation, the catalog, the product, the feature if any, the pool, and the start of the current UTC period
(see [The key of a counter](../../concepts/quotas/#the-key-of-a-counter)). The organisation is the first value of the
claim `organization`.

The strategy to start with is "all" (see [How an API counts](../../concepts/quotas/#how-an-api-counts)): the call
counts against every pool of the user. The library does it:

```java
// Spring: a bean of the auto-configuration. Quarkus: the same, injected, with CurrentOrgkeepToken for the token.
Consumption consumption = quotaCounter.consume(token, "prod", "billing", "search");   // a simple product: consume(token, "prod", "shop-repository")
if (!consumption.allowed()) {
    // 429, with the header Retry-After: consumption.retryAfterSeconds()
    // consumption.fullPools() are the pools that are full, consumption.pools() the usage of each
}
// the call is counted: do the work
```

The `Consumption` says what happened: `COUNTED`, `NOT_METERED` (no pool to count: a plain permission), `QUOTA_EXCEEDED`
(a hard pool is full, nothing was counted), `NO_ORGANISATION` (the token has none: refuse) or `UNREADABLE_POOL` (see
below). The call is counted before the work, and a failure afterwards is not refunded.

**The counters live in a `CounterStore`.** The default one is in memory, per instance, and forgets at a restart: fine for
a single instance, tests and demos (the library logs a warning saying so). An API that runs several instances needs a
store shared by all of them: implement `CounterStore`, one method that checks the hard counters and increments all of
them as **one atomic step** (a Redis Lua script or `MULTI`, a SQL transaction), and declare it as a bean (Spring, Quarkus)
or pass it to `new QuotaCounter(store, Clock.systemUTC())` (plain Java). An API that serves several realms adds the
issuer to its keys itself.

**Unreadable pools.** A pool the library cannot read (a `cycle` it does not know yet, a quota that is not a positive
integer) is ignored by default, logged, and listed in `consumption.skipped()`: an Orgkeep upgrade must not break your
API. When money is involved, refuse the call instead (`orgkeep.token.quota.skipped-pools=refuse`, or
`SkippedPools.REFUSE` in the constructor): the outcome is `UNREADABLE_POOL`.

### In any other stack

The steps of "all", to write yourself:

1. Read the pools of the claim (`prod.billing.search`) and the organisation (`organization[0]`). No organisation: refuse.
2. Build the key of each pool: organisation, catalog, product, feature, pool name, current UTC period of its `cycle`.
3. If a **hard** pool has reached its quota, answer `429` with `Retry-After` (the start of the next period of the full
   pools), and **count nothing**.
4. Otherwise increment the counters of **every** pool, soft ones too (the overage of a soft pool is recorded), and do the
   work.

Three things to get right:

- **The check and the increments are one atomic step.** Otherwise two concurrent calls can both pass the check and
  exceed a hard quota, or a call can count against the first pool and be refused by the second. In memory, one lock; with
  Redis, a Lua script (or `MULTI`); with SQL, a transaction.
- **Share the counters between instances.** An API that runs several instances needs a shared store, not a counter in
  each process.
- **Read leniently.** A value you do not know (a new `limit`, a new `cycle`) must not break the API: see the reading
  rules in [The shape of the token](../../concepts/token/#the-shape-of-the-token). What to do with a pool you cannot
  read is your choice; refusing the call is the safe one when money is involved.

A soft pool never refuses a call: the overage is recorded for billing. The other strategies (first pool only, overflow
from one pool of team to the next) are explained in [Quotas and pools](../../concepts/quotas/#how-an-api-counts); the
library only does "all" for now.

The example APIs count with the library and the in-memory store. Their code is meant to be read and copied.

## Read the parameters

The values negotiated by the organisation for a product are in `<catalog>.<product>.params`, typed after the schema of
the product (see [Parameters](../../concepts/token/#parameters)). They are the same for the whole organisation, whatever
the team of the user. For a metered product, `params` is alone in the claim of the product: `prod.billing.params`.

With the library: `token.catalog("prod").params("billing")` gives them as a map (empty when there are none), and
`token.catalog("prod").param("billing", "region")` one value. Without it, read the claim `prod.billing` and its `params`
key.

## Try it on the demo

Start the [demo stack](../../getting-started/) and ask for a token of `paul` with `scope=openid prod`, as in
[Getting started](../../getting-started/#first-steps). Each example API has its own counters: `greetings-api-spring`
(8290), `greetings-api-vertx` (8291) and `greetings-api-quarkus` (8293). The gateway on 8292 goes to the counters of 8290.

1. Call `GET /billing/search` 51 times on 8290. The 50 first answers are `200`, the 51st is `429`: the team pool `/sales`
   of Paul allows 50 a day. The answer lists the pools, with what is used and what remains.
2. Get a token of `emma` and call the same endpoint: it is `200`. She has only the pool `/` of the organisation (200 a
   day), shared with Paul, so what Paul used is already counted.
3. Call `GET /shop/search` as Paul more than 100 times: every call is `200`. The pool of the organisation is soft, so
   past 100 the answers show an `overage`.
4. As `realm-owner`, turn on lightweight tokens (**Configuration**, **Tokens** tab), ask for a new token and repeat: the
   API now introspects the token, and the counting is the same.

The README of each example lists the requests.

## Java library

[orgkeep-token](https://github.com/orgkeep/orgkeep-token) reads an Orgkeep token for the APIs of the realm owner: the
features, the pools, the parameters, the organisation, and the counting of calls against the pools. It is published on
Maven Central (`org.orgkeep:orgkeep-token`, `-spring` and `-quarkus`) and has its own version, with this compatibility
table (its README is the source of truth):

| orgkeep-token | Orgkeep | Java | Spring Boot | Quarkus |
|---|---|---|---|---|
| 0.1.x | 0.4.0 and later, until a breaking change of the token format | 17+ (21+ with Quarkus 4) | 4.x | 3.x, 4.x |

In 0.x, a minor version of the library may change its Java API. A TypeScript reader is planned.
