---
title: Configuration
description: Every setting of the Orgkeep core and dashboard, with its environment variable and default.
sidebar:
  order: 10
---

Orgkeep is configured with environment variables (or the matching properties in `application.properties`:
`orgkeep.realm-name` for `ORGKEEP_REALM_NAME`...). The core settings apply to both images, `ghcr.io/orgkeep/orgkeep-core`
(the API alone) and `ghcr.io/orgkeep/orgkeep` (the core and the dashboard); the dashboard settings only to the second.

The application listens on port **8282** (core) or **8284** (core + dashboard): `QUARKUS_HTTP_PORT` changes it.

At the first startup, Orgkeep creates the realm, its owner (who changes the password at the first login), the login
client of the realm and the default catalog `products`. At every startup, it adds what is missing, so an existing realm
is completed, never reset.

See [Production deployment](../../deploy/production/) for running Orgkeep behind a reverse proxy: forwarded headers,
secrets, health probes and the settings below that must never reach a real deployment.

## Keycloak

| Variable | Default | What |
|---|---|---|
| `KEYCLOAK_URL` | **required** | Base URL of Keycloak as Orgkeep reaches it, without `/realms/...` (`http://keycloak:8080` inside Docker, `https://keycloak:8443` with TLS on every hop). Used for the admin API and to verify the tokens. For an internal HTTPS URL signed by your own CA, see [TLS on every hop](../../deploy/production/#tls-on-every-hop) |
| `ORGKEEP_KEYCLOAK_CLIENT_SECRET` | **required** | Secret of the client `orgkeep-admin` of the realm, whose service account Orgkeep calls the Keycloak admin API with. Given to the client when Orgkeep creates the realm |
| `ORGKEEP_KEYCLOAK_CLIENT_ID` | `orgkeep-admin` | The id of that client |
| `KEYCLOAK_ADMIN_USER` / `KEYCLOAK_ADMIN_PASSWORD` | none | An admin of the `master` realm, **for the first startup only**: Orgkeep uses it to create the realm and its client, nothing else. Remove them afterwards |
| `ORGKEEP_KEYCLOAK_PUBLIC_URL` | the base of `KEYCLOAK_URL` | Keycloak as the browsers see it (`https://login.example.com`): the issuer of the tokens. Set it when `KEYCLOAK_URL` is an internal URL |
| `ORGKEEP_KEYCLOAK_ADMIN_URL` | `ORGKEEP_KEYCLOAK_PUBLIC_URL` | The Keycloak console as the realm owner's browser sees it (`https://admin.example.com`, the `KC_HOSTNAME_ADMIN` of Keycloak): the console link shown to the realm owner. Only that link uses it |

### How Orgkeep calls Keycloak

At runtime, Orgkeep calls the Keycloak admin API as the service account of the client `orgkeep-admin` of **its own
realm**, with these 18 roles of `realm-management` of that realm only (`realm-admin` without `impersonation`,
`manage-authorization` and `view-authorization`): `manage-realm`, `view-realm`, `query-realms`, `manage-clients`,
`view-clients`, `query-clients`, `create-client`, `manage-users`, `view-users`, `query-users`, `query-groups`,
`manage-identity-providers`, `view-identity-providers`, `manage-events`, `view-events`, `manage-organizations`,
`view-organizations`, `query-organizations`. A leak of its secret exposes that realm, not the whole Keycloak, and does not
allow impersonating a user. The realm role `realm-owner` includes the same roles in `on-prem` mode. At each startup,
Orgkeep narrows both to this set, so a realm that still has `realm-admin` is reduced at its first startup. Regenerating
the secret in the Keycloak console stops Orgkeep until `ORGKEEP_KEYCLOAK_CLIENT_SECRET` is updated and Orgkeep
restarted. The credentials of the `master` realm are never kept.

With *Full scope allowed*, these roles let Orgkeep manage that realm, impersonation excepted, and nothing in other
realms or in `master`. Only the roles mapped directly to the service account are narrowed at startup. The details are
in [Privileges](../../concepts/architecture/#privileges).

- **First startup**: the realm does not exist yet. With `KEYCLOAK_ADMIN_USER` and `KEYCLOAK_ADMIN_PASSWORD`, Orgkeep
  creates, in one call to Keycloak, the realm, the client `orgkeep-admin` (with the secret `ORGKEEP_KEYCLOAK_CLIENT_SECRET`)
  and its service account, then does everything else as that service account. Remove the two variables afterwards.
- **Every other startup**: Orgkeep asks Keycloak for a token of its own client and never contacts `master`. If
  `KEYCLOAK_ADMIN_USER` / `KEYCLOAK_ADMIN_PASSWORD` are still set, it logs a warning (they are neither used nor tested).
- At the first startup, the log may show the error "OIDC Server is not available" once: the OIDC extension looks for
  the realm before Orgkeep has created it, and recovers on its own.

Do not change `orgkeep-admin` in the Keycloak console: a realm owner can read or regenerate its secret, disable or delete
the client, or turn its *Full scope allowed* off, and Orgkeep then fails at the next call or startup. The startup errors
say what to check:

| Message | Cause |
|---|---|
| `Realm '...' not found at ...` | The realm does not exist and `KEYCLOAK_ADMIN_USER` / `KEYCLOAK_ADMIN_PASSWORD` are not set. Set them for the first startup, and check `KEYCLOAK_URL` and `ORGKEEP_REALM_NAME` |
| `Keycloak refused the client '...'` | Wrong `ORGKEEP_KEYCLOAK_CLIENT_SECRET`, or the client was deleted or disabled (see Clients > `orgkeep-admin` > Credentials; if the admin events are on in the realm, they tell which). A deleted client is created again: confidential, service account enabled, *Full scope allowed* on, service account with the 18 roles of `realm-management` above (`realm-admin` is fine too: Orgkeep narrows it at the next startup) |
| `The client '...' lacks rights on the admin API` | The service account lost one of the 18 roles of `realm-management` listed above (give them back, or `realm-admin`, as a realm admin or in the master realm; give the roles directly to the service account, not through a group or a composite role), or *Full scope allowed* is off (Clients > `orgkeep-admin` > Client scopes > Dedicated scope) |
| `Keycloak refused KEYCLOAK_ADMIN_USER / KEYCLOAK_ADMIN_PASSWORD` | The admin of `master` was refused at the first startup |

A realm created by a version before this one has no `orgkeep-admin` client (there is no upgrade path in 0.x): create
the realm again, or create the client by hand as above, with the secret you set in `ORGKEEP_KEYCLOAK_CLIENT_SECRET`.
If Orgkeep stops between the creation of the realm and the end of the startup, the realm may lack its default
catalog: delete the realm and start again.

## Realm and its owner

| Variable | Default | What |
|---|---|---|
| `ORGKEEP_REALM_NAME` | **required** | The realm managed by Orgkeep, created at the first startup. The API only accepts tokens of this realm |
| `ORGKEEP_OWNER_EMAIL` | **required** | The realm owner: created with the realm, and the user the configuration names at every startup (see below) |
| `ORGKEEP_OWNER_PASSWORD` | **required** when the realm is created | Its initial password. Not used afterwards |
| `ORGKEEP_OWNER_USERNAME` | the email | Its username. At every startup, the user is looked up by this username when it is set, otherwise by the email |
| `ORGKEEP_OWNER_FIRST_NAME` / `ORGKEEP_OWNER_LAST_NAME` | **required** when the realm is created | Keycloak asks for them at the first login otherwise |
| `ORGKEEP_OWNER_TEMPORARY_PASSWORD` | `true` | The owner must change the password at the first login |
| `ORGKEEP_MODE` | `on-prem` | `on-prem`: the realm owner also gets the Keycloak admin console of the realm. `saas` is reserved for the hosted offer |

### Languages of the login pages

A realm created by Orgkeep has internationalisation on, with English and French as languages and English as the
default. Keycloak's login pages (the dashboard's and those of the organisation users) follow the browser language and
show a language list. When a user has picked a language in the dashboard (the selector of its header), the dashboard
passes it on and its own login page opens in that language (see [The dashboard](../../guides/dashboard/#language-and-dark-mode)). Change the languages in the Keycloak console (Realm settings > Localization): Orgkeep never
changes them again after the creation. A realm created by an older version has internationalisation off: enable it
there.

### The configuration decides who the realm owner is

In `on-prem` mode, at every startup on an existing realm, the user named by `ORGKEEP_OWNER_USERNAME` (or by
`ORGKEEP_OWNER_EMAIL` when no username is set) is the realm owner, and the only one: Orgkeep gives them the realm roles
`realm-owner`, `realm-admin` and `realm-user` they lack, and removes these roles from every other user who holds them
directly, and closes their sessions (a WARN line in the log names each of them). The Keycloak console access of the
realm owner comes with `realm-owner`, so it goes with it. A co-owner added in the Keycloak console loses the roles at
the next startup. Nothing is written when the realm already matches.

To take over a realm whose owner left:

1. Pick an existing user of the realm: enabled, and not a member of any organisation.
2. Set `ORGKEEP_OWNER_USERNAME` (and `ORGKEEP_OWNER_EMAIL`, which must be that user's email) to this user.
3. Restart Orgkeep.

Orgkeep refuses to start, with a message naming the variables, when the user does not exist, is disabled (it is never
re-enabled for you), has an email different from `ORGKEEP_OWNER_EMAIL` when found by username, or is a member of an
organisation. Nothing is changed in these cases.

Limits:

- Only direct role mappings are handled. A user who holds one of the three roles through a group or a composite role
  keeps it.
- Console access given directly through the `realm-management` roles, without `realm-owner`, is left alone.
- An access token already issued keeps its roles until it expires; the refresh tokens stop working at once.

## Emails

Invitations are sent by Keycloak, through the SMTP server of the realm. When `ORGKEEP_SMTP_HOST` is set, Orgkeep
writes these settings on the realm at every startup, and they become read-only elsewhere: the dashboard shows them, and
`PUT` and `DELETE /api/admin/smtp` answer `409`. Without it, Orgkeep starts normally and the realm owner sets the
server in the dashboard (**Configuration**, **Email server** tab, see [The dashboard](../../guides/dashboard/)) or with
`/api/admin/smtp`. With a host, the sender address is required: Orgkeep refuses to start without `ORGKEEP_SMTP_FROM`.

| Variable | Default | What |
|---|---|---|
| `ORGKEEP_SMTP_HOST` | none | SMTP server |
| `ORGKEEP_SMTP_PORT` | `25` | |
| `ORGKEEP_SMTP_FROM` | **required** with a host | Sender address |
| `ORGKEEP_SMTP_FROM_DISPLAY_NAME` | none | Sender name |
| `ORGKEEP_SMTP_USERNAME` / `ORGKEEP_SMTP_PASSWORD` | none | Authentication, enabled when the username is set |
| `ORGKEEP_SMTP_STARTTLS` | `true` | On by default: invitation and password-reset links travel in these emails. Turn it off only for a relay on your own network (Mailpit in the demo). Opportunistic: the connection is upgraded to TLS when the server offers STARTTLS, and the mail goes in clear when it does not, so an attacker on the network path can remove the offer and read the mail. For a server outside your network, use `ORGKEEP_SMTP_SSL` |
| `ORGKEEP_SMTP_SSL` | `false` | Implicit TLS from the first byte (usually port 465). Never falls back to clear text. Exclusive with STARTTLS: when `true`, STARTTLS is stored `false` |
| `ORGKEEP_INVITATION_LINK_LIFESPAN` | `72h` | Validity of the link of the invitation email |

## Concurrency and background operations

| Variable | Default | What |
|---|---|---|
| `ORGKEEP_LOCKS_MAX_WAIT` | `2s` | How long a short write (adding or removing a member, creating an organisation) waits for a change in progress on the same organisation before answering `409`. Enabling, disabling and deleting an organisation never wait |
| `ORGKEEP_ORGANISATIONS_OPERATIONS_CONCURRENCY` | `2` | Organisations enabled or disabled at the same time in the background (at least 1). The members of one organisation are processed one by one |
| `ORGKEEP_ORGANISATIONS_OPERATIONS_RETRY_DELAYS` | `10s,1m,5m` | Delay before each retry of a failed enable or disable: its size is the number of retries, after which the operation is reported as failed on the organisation |

## Login security

A realm created by Orgkeep has the "Forgot password?" link, a temporary brute force protection and a minimum
password length. Every variable below is only read when set: unset, the default at creation applies and an existing
realm is never changed by a startup where none of these are set. A variable set is written on the realm at every
ON_PREM startup, overwriting any value changed in the Keycloak console (a warning names the variable when it does).

| Variable | Default at creation | What |
|---|---|---|
| `ORGKEEP_LOGIN_PASSWORD_MIN_LENGTH` | `12` | Minimum password length; `0` disables the password policy. Orgkeep only owns this length and the `notUsername` / `notEmail` terms: any other term added in the Keycloak console is kept |
| `ORGKEEP_LOGIN_RESET_PASSWORD` | `true` | "Forgot password?" link on the login page |
| `ORGKEEP_LOGIN_BRUTE_FORCE_ENABLED` | `true` | Brute force protection, always temporary: a locked account is free again after a wait. Permanent lockout is never exposed by Orgkeep (set it in the Keycloak console if you need it) |
| `ORGKEEP_LOGIN_BRUTE_FORCE_MAX_FAILURES` | `10` | Failed logins before a lock. An org admin can see whether a member is locked and unlock them through the API (see [Managing accounts](../../guides/accounts/#lockout-after-failed-logins)) |
| `ORGKEEP_LOGIN_BRUTE_FORCE_WAIT_INCREMENT` | `60s` | Added to the wait at each lock |
| `ORGKEEP_LOGIN_BRUTE_FORCE_MAX_WAIT` | `15m` | Longest wait |
| `ORGKEEP_LOGIN_BRUTE_FORCE_FAILURE_RESET` | `12h` | Failures are forgotten after this time without a failure |

The owner's password (`ORGKEEP_OWNER_PASSWORD`) must satisfy `ORGKEEP_LOGIN_PASSWORD_MIN_LENGTH` when the realm is
created: Orgkeep refuses to start otherwise, naming both variables. A password generated by Orgkeep (no
`ORGKEEP_OWNER_PASSWORD` given) always passes.

## Dashboard client

Read by the core even without the dashboard, since the core manages the realm.

| Variable | Default | What |
|---|---|---|
| `ORGKEEP_DASHBOARD_CLIENT_ID` | `orgkeep-dashboard` | The Keycloak client of the dashboard |
| `ORGKEEP_DASHBOARD_LOGIN_THEME` | none | Login theme set on the dashboard client only (`orgkeep` for the Orgkeep look: the theme must be in Keycloak, see the `orgkeep-theme` module). The users of the organisations keep the theme of the realm |

## API documentation and demo

| Variable | Default | What |
|---|---|---|
| `QUARKUS_SWAGGER_UI_ENABLED` | `false` | Swagger UI on `/q/swagger-ui` (always in the image, off by default) |
| `ORGKEEP_SWAGGER_UI_LOGIN` | `false` | Login with a username and a password in Swagger UI, instead of pasting a token |
| `ORGKEEP_SWAGGER_UI_AUTH_SERVER_URL` | the realm under `ORGKEEP_KEYCLOAK_PUBLIC_URL` | The realm as the browser sees it, for this login |
| `ORGKEEP_DEMO_ENABLED` | `false` | Creates the demo organisation, accounts and catalogs (fixed passwords: never in production) |

The OpenAPI contract of the REST API is always served on `/q/openapi`, whatever these settings say: a client can be
generated from it (see [Getting started](../../getting-started/#the-rest-api)).

`ORGKEEP_DEMO_ENABLED`, `ORGKEEP_SWAGGER_UI_LOGIN` and an `ORGKEEP_LOGIN_PASSWORD_MIN_LENGTH` below `8` must never
reach a real deployment (see [Production deployment](../../deploy/production/)). With the dashboard's public URL set to
`https`, Orgkeep warns at startup about each of these it finds; a core-only deployment (no dashboard URL) is not
covered by that warning.

Any other [Quarkus setting](https://quarkus.io/guides/all-config) works the same way (`QUARKUS_LOG_LEVEL`...).

## Dashboard (image `ghcr.io/orgkeep/orgkeep`)

On top of everything above, the dashboard needs its public URL. Orgkeep creates the Keycloak client the browser logs in
with (`orgkeep-dashboard`) and repairs it at each startup, like the login client of the realm:

| Variable | Default | What |
|---|---|---|
| `ORGKEEP_DASHBOARD_URL` | **required** | The public URL of the dashboard, an origin: `https://dashboard.example.com` (`http` on `localhost` only), without path. The client's redirect URI is this URL followed by `/*`. The image does not start without it |
| `ORGKEEP_DASHBOARD_CLIENT_ID` | `orgkeep-dashboard` | The client id. A client left behind by a changed id is neither deleted nor touched |
| `ORGKEEP_DASHBOARD_LOGIN_THEME` | none | `orgkeep` for the login page of the dashboard in the Orgkeep look (the theme must be in Keycloak) |

### The login client and the `orgkeep-api` client

At each startup, and on each update through the API, Orgkeep sets back what it owns on these two clients: public
client, authorization code flow only (no implicit flow, no direct access grant, no service account), PKCE `S256`.
Changing them in the Keycloak console does not last. Redirect URIs, web origins and the other settings are not touched.

Exception: with `ORGKEEP_DEMO_ENABLED=true`, the direct access grant (password grant) of the login client is not set
back, because the demo gets its tokens with it. Everything else stays enforced, and `orgkeep-api` always is.

### The dashboard client in Keycloak

Nothing to create, and no secret to configure: Keycloak generates the secret when Orgkeep creates the client, and the
dashboard reads it through Orgkeep. At each startup Orgkeep rewrites what it owns on the client (confidential, standard
flow only, redirect URI, post logout redirect URIs `+`, PKCE `S256`, login theme): the configuration wins over a change
made in the Keycloak console. The secret is never changed by a startup, as the session cookies of the users depend on it.

To rotate the secret, click **Regenerate** in the Keycloak console (Clients > `orgkeep-dashboard` > Credentials), then
restart Orgkeep: until then, logins to the dashboard fail. A client deleted in the console is created again, with a new
secret, at the next startup (the users have to log in again).

Example:

```
docker run -p 8284:8284 \
  -e KEYCLOAK_URL=https://keycloak.example.com \
  -e KEYCLOAK_ADMIN_USER=admin -e KEYCLOAK_ADMIN_PASSWORD=... \
  -e ORGKEEP_KEYCLOAK_CLIENT_SECRET=... \
  -e ORGKEEP_REALM_NAME=acme \
  -e ORGKEEP_OWNER_EMAIL=owner@acme.com -e ORGKEEP_OWNER_PASSWORD=... \
  -e ORGKEEP_OWNER_FIRST_NAME=Alice -e ORGKEEP_OWNER_LAST_NAME=Martin \
  -e ORGKEEP_DASHBOARD_URL=https://dashboard.example.com \
  ghcr.io/orgkeep/orgkeep:<version>
```

`KEYCLOAK_ADMIN_USER` and `KEYCLOAK_ADMIN_PASSWORD` are only for the first startup: remove them afterwards.
