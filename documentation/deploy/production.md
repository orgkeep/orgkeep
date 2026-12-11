---
title: Production deployment
description: Running Orgkeep behind a TLS-terminating reverse proxy, with health probes, secrets and the settings a real deployment must not keep from the demo.
sidebar:
  order: 11
---

This guide covers a real deployment of Orgkeep: a reverse proxy that terminates TLS in front of Keycloak and Orgkeep,
the settings each side needs, the secrets to manage, the settings to never carry over from a demo, health probes and
two reverse proxy snippets (Caddy, nginx) plus a Kubernetes snippet.

Example hostnames below are neutral placeholders: `dashboard.example.com` (the dashboard, browsers), `login.example.com`
(Keycloak, browsers) and `api.example.com` (a realm owner API protected by Orgkeep). Never use `orgkeep.*` hostnames:
the login hostname is seen by every user of every organisation, and nothing in it should reveal that Orgkeep sits
behind Keycloak.

## Architecture

```
Browser ──TLS──▶ Reverse proxy ──plain HTTP──▶ Keycloak
                              └──plain HTTP──▶ Orgkeep ──plain HTTP──▶ Keycloak (internal URL)
                                                              │
                                                     PostgreSQL (Keycloak's database only)
```

TLS ends at the reverse proxy. Keycloak and Orgkeep talk plain HTTP to each other and to the proxy, on a private
network the browser never reaches directly. PostgreSQL is Keycloak's database; Orgkeep has none of its own, everything
it needs is stored in Keycloak.

Two images, depending on what you deploy:

- `ghcr.io/orgkeep/orgkeep-core`: the REST API alone, for integrating Orgkeep through your own screens and tools.
- `ghcr.io/orgkeep/orgkeep`: the same API plus the dashboard (the web UI for the realm owner and the org admins), one
  process, one image.

## Keycloak side

Keycloak needs to know its own public URL and that it is behind a proxy:

| Setting | Value | Why |
|---|---|---|
| `KC_HOSTNAME` | `https://login.example.com` | The public URL browsers and token issuers use; without it Keycloak would advertise its internal address |
| `KC_PROXY_HEADERS` | `xforwarded` | Trust `X-Forwarded-*` from the proxy to resolve the public scheme, host and port |
| `KC_HTTP_ENABLED` | `true` | Keycloak itself serves plain HTTP; TLS is the proxy's job |
| `KC_HOSTNAME_BACKCHANNEL_DYNAMIC` | `true` | Orgkeep and the realm owner's APIs call Keycloak on its internal URL for token validation and the admin API; without this, Keycloak would only accept calls to `KC_HOSTNAME` |
| `KC_HEALTH_ENABLED` | `true` | Keycloak's own health probes, used by the orchestrator the same way as Orgkeep's |

The management port **9000** (Keycloak's health and metrics) is not proxied, for the same reason as Orgkeep's: it is
not meant to be reachable from the browser side.

Paths to proxy to Keycloak: `/realms/`, `/resources/` and, in ON_PREM mode, `/admin/` too, since the realm owner uses
the Keycloak console (confined to its own realm). A separate admin hostname is possible with `KC_HOSTNAME_ADMIN` if
you prefer to keep `/admin/` off the public hostname.

## Orgkeep side

| Setting | Value | Why |
|---|---|---|
| `KEYCLOAK_URL` | the internal URL, e.g. `http://keycloak:8080` | How Orgkeep itself reaches Keycloak (admin API, token validation) |
| `ORGKEEP_KEYCLOAK_PUBLIC_URL` | `https://login.example.com` | Keycloak as browsers see it: the token issuer, and the console link shown to the realm owner |
| `ORGKEEP_DASHBOARD_URL` | `https://dashboard.example.com` | **Must equal the public origin exactly** (scheme, host, and port if not the default one). Orgkeep builds the dashboard client's redirect URI from it |

Orgkeep accepts forwarded headers out of the box in the image (no extra setting needed): it resolves the request's
scheme, host and port from `X-Forwarded-Proto`, `X-Forwarded-Host` and `X-Forwarded-Port` (or `Forwarded`), which fixes
the dashboard's `redirect_uri`, the `Secure` flag of its session cookie and the post-logout URI together. The proxy
must send `X-Forwarded-Proto` and `X-Forwarded-Host` on every request; `X-Forwarded-Port` is also needed whenever the
public port is not the default one for the scheme (`443` for `https`).

If a login request reaches Orgkeep with a resolved origin that does not match `ORGKEEP_DASHBOARD_URL`, Orgkeep logs a
rate-limited WARN naming both origins, for example:

```
Dashboard login reached as http://orgkeep:8284 but ORGKEEP_DASHBOARD_URL is https://dashboard.example.com: Keycloak
will refuse the redirect_uri. Behind a reverse proxy, make it send X-Forwarded-Proto, X-Forwarded-Host and
X-Forwarded-Port; otherwise fix ORGKEEP_DASHBOARD_URL.
```

That WARN is the signal to check first when a login fails with Keycloak's opaque "Invalid parameter: redirect_uri":
either the proxy is not forwarding those headers correctly, or `ORGKEEP_DASHBOARD_URL` does not match the hostname
the browser actually uses.

Optional: `QUARKUS_HTTP_PROXY_TRUSTED_PROXIES` restricts which source addresses Orgkeep trusts to set forwarded
headers (a comma-separated list of addresses or CIDR ranges). Without it, anyone who can reach Orgkeep's port directly
(bypassing the proxy) can forge these headers; see "Security" below for why the impact is limited, and keep Orgkeep's
port off the public network regardless.

The management port **9000** (health) is not proxied either; see "Health" below.

## Secrets

| Secret | Notes |
|---|---|
| `ORGKEEP_KEYCLOAK_CLIENT_SECRET` | The secret of the `orgkeep-admin` client Orgkeep calls the Keycloak admin API with. Keep it as a managed secret, not a plain environment variable in a compose file or manifest checked into a repository |
| `KEYCLOAK_ADMIN_USER` / `KEYCLOAK_ADMIN_PASSWORD` | Only needed for the very **first startup** (realm creation). **Remove them afterwards**: Orgkeep logs a WARN at every later startup if they are still set, and never uses them again |
| `ORGKEEP_OWNER_PASSWORD` | The realm owner's initial password, only required when the realm is created; the owner changes it at the first login |
| `ORGKEEP_SMTP_PASSWORD` | SMTP authentication, if `ORGKEEP_SMTP_USERNAME` is set |
| `QUARKUS_OIDC_DASHBOARD_TOKEN_STATE_MANAGER_ENCRYPTION_SECRET` | Optional. Encrypts the dashboard's session cookie (`quarkus.oidc.dashboard.token-state-manager.encryption-secret`). By default Quarkus derives this key from the dashboard client's secret (which Keycloak generates and Orgkeep never exposes), so sessions do not survive a secret rotation (Keycloak console, Regenerate). Set it explicitly if you want sessions to keep working across a rotation |

## Never in production

The demo compose turns on several settings that must never reach a real deployment:

- `ORGKEEP_DEMO_ENABLED=true`: creates a demo organisation and accounts with fixed, published passwords.
- `ORGKEEP_SWAGGER_UI_LOGIN=true`: lets a browser authenticate with a username and a password straight from Swagger UI.
- `ORGKEEP_LOGIN_PASSWORD_MIN_LENGTH` below `8`: a weak password policy on the realm (the default, `12`, is fine; `0`
  disables the policy entirely).

With `ORGKEEP_DASHBOARD_URL` set to an `https` URL, Orgkeep itself warns at startup about each of these if it finds
them. This WARN is a safety net, not a guarantee: it only fires for the image with the dashboard, since the dashboard
URL is the only "this looks like production" signal Orgkeep has. A **core-only** deployment (image `orgkeep-core`,
no dashboard URL) gets no such WARN whatever `ORGKEEP_KEYCLOAK_PUBLIC_URL` is set to — this section is the only
safeguard for that case, so check these three settings yourself.

## Startup

At startup, Orgkeep probes Keycloak before doing anything else. If Keycloak is not reachable yet (connection refused,
unknown host, or a 5xx while it is still starting), Orgkeep retries for about **2 minutes** (a fixed window, not
configurable) before exiting with the same "unreachable" message as before. This lets Orgkeep and Keycloak start
together on an orchestrator without Orgkeep crash-looping while Keycloak comes up. Other failures (a wrong secret, a
missing realm without bootstrap credentials) still fail immediately: retrying them would only delay the message.

The very first successful startup creates the realm, its owner, the login client and the default catalog. Every later
startup completes what is missing, it never resets an existing realm.

## Health

Orgkeep exposes three standard health endpoints, anonymous (no bearer token needed), on the **management port 9000**
in the images:

| Endpoint | What it checks |
|---|---|
| `/q/health/live` | The process is up. Never depends on Keycloak: a Keycloak outage must not restart Orgkeep |
| `/q/health/ready` | The startup bootstrap finished, and at least one of Orgkeep's OIDC tenants reached Keycloak |
| `/q/health/started` | The startup bootstrap finished |

Port 9000 is not meant to be reached from outside the private network: do not proxy it, the same way you would not
proxy Keycloak's own management port.

## Caddy snippet

The shape below matches what the project's own TLS-enabled demo compose uses, with real hostnames instead of a
self-signed certificate:

```caddy
dashboard.example.com {
    reverse_proxy orgkeep:8284
}

login.example.com {
    reverse_proxy keycloak:8080
}
```

Caddy sends `X-Forwarded-Proto`, `X-Forwarded-Host` and `X-Forwarded-For` by default, obtains and renews certificates
automatically, and needs no extra configuration for the forwarded headers Orgkeep relies on.

## nginx snippet

```nginx
server {
    listen 443 ssl;
    server_name dashboard.example.com;

    # ... ssl_certificate, ssl_certificate_key ...

    location / {
        proxy_pass http://orgkeep:8284;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_set_header X-Forwarded-Host $host;
        proxy_set_header X-Forwarded-Port $server_port;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;

        # Keycloak and Orgkeep send large Set-Cookie headers (session, SSO cookies): nginx's defaults
        # (4k/8k depending on platform) are too small and answer 502 "upstream sent too big header" otherwise.
        proxy_buffer_size 16k;
        proxy_buffers 4 16k;
        proxy_busy_buffers_size 16k;
        # The dashboard's own session cookie coming back in on later requests needs the same room on the way in.
        large_client_header_buffers 4 16k;
    }
}
```

A matching `server` block, pointed at `keycloak:8080`, proxies Keycloak on its own hostname (`login.example.com`).

The buffer values above are not measured against a running deployment in this repository (the TLS compose used to
verify the Caddy snippet does not exercise nginx): they follow the sizing nginx's and Keycloak's own reverse-proxy
documentation recommend for large cookies, scaled up from nginx's default (4k or 8k depending on the platform) to a
safe round number. Treat them as a starting point, and raise them further if your proxy's own logs still show
"upstream sent too big header" for a particular deployment (extra claims, many organizations or roles on a token can
grow the cookies further).

## Kubernetes

No Helm chart, and no manifests shipped with the project: Orgkeep does not support several instances behind a load
balancer yet (bootstrap is a single in-process sequence, and the resource locks it and the rest of the API take are
in-memory, not distributed; the same goes for the background jobs that enable or disable an organisation, which a
restart resumes from a marker kept on the organisation). Keep `replicas: 1` and `strategy: Recreate`, so that a new
instance never starts while the old one is still running such a job.

```yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: orgkeep
spec:
  replicas: 1
  strategy:
    type: Recreate
  selector:
    matchLabels:
      app: orgkeep
  template:
    metadata:
      labels:
        app: orgkeep
    spec:
      containers:
        - name: orgkeep
          image: ghcr.io/orgkeep/orgkeep:<version>
          ports:
            - containerPort: 8284
            - containerPort: 9000
          envFrom:
            - configMapRef:
                name: orgkeep-config
            - secretRef:
                name: orgkeep-secrets
          startupProbe:
            httpGet:
              path: /q/health/started
              port: 9000
            periodSeconds: 5
            failureThreshold: 36 # 3 minutes: above the 2-minute Keycloak retry, plus the first bootstrap
          readinessProbe:
            httpGet:
              path: /q/health/ready
              port: 9000
          livenessProbe:
            httpGet:
              path: /q/health/live
              port: 9000
```

`strategy: Recreate` avoids a rolling update briefly running two instances at once; the probes above only make sense
with `replicas: 1`. `startupProbe` gates the other two probes until it succeeds, so `failureThreshold` needs enough
room for Keycloak's own startup retry window plus Orgkeep's first-time bootstrap (realm creation), not just a cold
start on an existing realm.

## Security

- Keep Orgkeep's port (8282 / 8284) and the management port (9000) off the public network; only the reverse proxy
  should be reachable from the browser side.
- `QUARKUS_HTTP_PROXY_TRUSTED_PROXIES` is worth setting if Orgkeep's port could otherwise be reached directly: without
  it, anyone reaching that port can forge `X-Forwarded-*` headers. The impact of a forged header is limited (Keycloak
  still only accepts the dashboard's real redirect URI, the actual OIDC URLs Orgkeep's own code uses are unaffected),
  but a forged request still trips the login-origin WARN, which is rate-limited precisely because of this.
