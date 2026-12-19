---
title: Production deployment
description: Running Orgkeep behind a reverse proxy with TLS on every hop (browser, proxy, Keycloak, Orgkeep, PostgreSQL), with certificates, health probes, secrets and the settings a real deployment must not keep from the demo.
sidebar:
  order: 11
---

:::caution
Orgkeep 0.x is not production-ready yet: there is no upgrade path between 0.x versions, there is a single instance per
realm and no high availability, and the other known limitations are listed in the
[README](https://github.com/orgkeep/orgkeep#readme). Orgkeep will be production-ready with its 1.0. This guide is what
a production deployment will look like; follow it for a pilot or an evaluation on real servers. See also
[Architecture and security](../../concepts/architecture/).
:::

This guide covers a real deployment of Orgkeep: a reverse proxy in front of Keycloak and Orgkeep, with **TLS on every
hop**, the certificates and the settings each side needs, the secrets to manage, the settings to never carry over from a
demo, health probes and two reverse proxy snippets (Caddy, nginx) plus a Kubernetes snippet. Plain HTTP between the
components is only for everything on a single machine, see [the box at the end](#everything-on-a-single-machine).

Example hostnames below are neutral placeholders: `dashboard.example.com` (the dashboard, browsers), `login.example.com`
(Keycloak, browsers), `admin.example.com` (the Keycloak console, internal network only) and `api.example.com` (a
realm owner API protected by Orgkeep). Never use `orgkeep.*` hostnames: the login hostname is seen by every user of
every organisation, and nothing in it should reveal that Orgkeep is used.
The internal names (`keycloak`, `orgkeep`, `postgres`) are those of the services on your private network: the names of
a compose file or of Kubernetes services.

## Architecture

```
Browser ──TLS─▶ Proxy ─┬─TLS─▶ Keycloak ──TLS─▶ PostgreSQL
                       │          ▲
                       │         TLS (internal URL)
                       │          │
                       └─TLS─▶ Orgkeep
```

The proxy serves Keycloak on two hostnames: the login hostname (`login.example.com`), open to every user, and the admin
hostname (`admin.example.com`) for the Keycloak console, reachable only from the internal network or a VPN.

Every arrow is TLS, and Keycloak and Orgkeep both listen on 8443. The reverse proxy decrypts what the browser sends, then
encrypts it again towards Keycloak or Orgkeep (a proxy that only passes the TLS through could not add the
`X-Forwarded-*` headers Orgkeep needs). PostgreSQL is Keycloak's database; Orgkeep has none of its own, everything it
needs is stored in Keycloak.

Why not stop TLS at the proxy: the hops behind it carry the passwords of the users, their session cookies and tokens,
the secret of the `orgkeep-admin` client (which administers the realm, impersonation aside) and the password of the database. Anyone who
can listen on the internal network would read them. The one reasonable exception is a deployment on a single machine
(see [the box at the end](#everything-on-a-single-machine)).

Two images, depending on what you deploy:

- `ghcr.io/orgkeep/orgkeep-core`: the REST API alone, for integrating Orgkeep through your own screens and tools.
- `ghcr.io/orgkeep/orgkeep`: the same API plus the dashboard (the web UI for the realm owner and the org admins), one
  process, one image.

## TLS on every hop

Every setting below was run for real: Orgkeep 0.4.0 and its Keycloak image (Keycloak 26.8.1), PostgreSQL 16, with Caddy 2.9
and with nginx as the proxy. A complete login to the dashboard and the creation of the realm worked, with the plain ports
closed.

### Certificates

You need an **internal CA**, and **one certificate per component** whose subject alternative name (SAN) is the internal
name the others use to reach it: `keycloak`, `orgkeep` and `postgres`. Every client of a component gets `ca.crt` to
verify it. The reverse proxy has its own certificate for the public names (`dashboard.example.com`,
`login.example.com`, `admin.example.com`), usually from a public CA, which Caddy gets and renews by itself. A hostname
reachable only from the internal network may need a DNS challenge, or an internal CA, to get its certificate.

A short example with `openssl` (a CA valid ten years, certificates valid one year):

```
openssl req -x509 -newkey rsa:4096 -nodes -days 3650 -subj "/CN=Internal CA" -keyout ca.key -out ca.crt

# once per component: keycloak, orgkeep, postgres
openssl req -newkey rsa:2048 -nodes -subj "/CN=keycloak" -keyout keycloak.key -out keycloak.csr
openssl x509 -req -in keycloak.csr -CA ca.crt -CAkey ca.key -CAcreateserial -days 365 \
  -extfile <(printf "subjectAltName=DNS:keycloak\nextendedKeyUsage=serverAuth") -out keycloak.crt
```

The `<(...)` needs bash. `openssl` makes the keys readable by their owner only (mode `0600`), and each container must
read its own key: Orgkeep runs as user 185 and Keycloak as user 1000, so `chown 185 orgkeep.key` and
`chown 1000 keycloak.key` (the mode stays `0600`). On Kubernetes, the files of a secret volume are readable by default;
if you restrict `defaultMode`, set `fsGroup` in the security context of the pod. In a shell, quote `KC_DB_URL`: the `&` of its value would end the command.

Keep `ca.key` offline once the certificates are made. On Kubernetes, let **cert-manager** do it: a `CA` issuer, and one
`Certificate` per component with its service name in `dnsNames`; it stores `tls.crt`, `tls.key` and `ca.crt` in a secret
and renews them.

Certificates expire, and a certificate that expired or a CA forgotten on one client is the main new way to break the
deployment: automate the renewal. After a renewal, restart the component to be sure it uses the new certificate
(whether Keycloak and Orgkeep pick it up without a restart was not tested).

### Keycloak

| Setting | Value |
|---|---|
| `KC_HTTP_ENABLED` | `false` |
| `KC_HTTPS_CERTIFICATE_FILE` | `/certs/keycloak.crt` |
| `KC_HTTPS_CERTIFICATE_KEY_FILE` | `/certs/keycloak.key` |

Everything else of [Keycloak side](#keycloak-side) stays the same (`KC_HOSTNAME`, `KC_HOSTNAME_ADMIN`,
`KC_PROXY_HEADERS`, `KC_HOSTNAME_BACKCHANNEL_DYNAMIC`). Keycloak now listens on **8443**. Its **management port 9000** becomes HTTPS too,
which breaks a probe in plain HTTP, such as the healthcheck of a compose file: probe it with the scheme HTTPS, or set
`KC_HTTP_MANAGEMENT_SCHEME=http` to keep that port in HTTP.

### Keycloak to PostgreSQL

On the PostgreSQL side, turn on `ssl=on` with `ssl_cert_file` and `ssl_key_file` (for instance
`-c ssl=on -c ssl_cert_file=/certs/postgres.crt -c ssl_key_file=/certs/postgres.key`). PostgreSQL refuses a key that is
readable by others: the key must be `0600` and owned by the `postgres` user, so a key mounted from a secret may need to
be copied first. On the Keycloak side:

```
KC_DB_URL=jdbc:postgresql://postgres:5432/keycloak?sslmode=verify-full&sslrootcert=/certs/ca.crt
```

`verify-full` also checks the name of the server against the certificate. This makes the connections use TLS; to make
PostgreSQL **refuse** the ones without it, use `hostssl` in `pg_hba.conf` (the TLS variant of the demo in
[orgkeep-examples](https://github.com/orgkeep/orgkeep-examples/tree/main/docker-compose) uses it).

### Orgkeep as a server

| Setting | Value |
|---|---|
| `QUARKUS_HTTP_SSL_CERTIFICATE_FILES` | `/certs/orgkeep.crt` |
| `QUARKUS_HTTP_SSL_CERTIFICATE_KEY_FILES` | `/certs/orgkeep.key` |
| `QUARKUS_HTTP_INSECURE_REQUESTS` | `disabled` |

Orgkeep then listens on **8443** (instead of 8282 or 8284) and refuses plain HTTP. Its **health port 9000 stays HTTP**,
so its probes do not change.

### Orgkeep as a client of Keycloak

| Setting | Value |
|---|---|
| `KEYCLOAK_URL` | `https://keycloak:8443` |
| `QUARKUS_TLS_KEYCLOAK_TRUST_STORE_PEM_CERTS` | `/certs/ca.crt` |
| `QUARKUS_KEYCLOAK_ADMIN_CLIENT_TLS_CONFIGURATION_NAME` | `keycloak` |
| `QUARKUS_OIDC_TLS_TLS_CONFIGURATION_NAME` | `keycloak` |
| `QUARKUS_OIDC_DASHBOARD_TLS_TLS_CONFIGURATION_NAME` | `keycloak` (image with the dashboard only) |

The first one defines a TLS configuration named `keycloak`, the other three plug it into the three clients of Keycloak:
the admin API, the validation of the tokens of the REST API, and the login of the dashboard. With a certificate signed
by a public CA, none of the four is needed.

If the trust store or the admin client setting is missing, Orgkeep keeps logging "Keycloak still not reachable" in a loop
at startup, and never says that the certificate is the cause. If the two `QUARKUS_OIDC_*` settings are missing, Orgkeep
starts, but `/q/health/ready` stays DOWN ("OIDC Provider Health Check"), the REST API answers `500` to a token, the
login of the dashboard fails, and the log says "OIDC Server is not available". With only one of them missing, only its part fails, and `/q/health/ready`
is UP. In both cases, check these settings and
that `ca.crt` is mounted.

### The APIs of the realm owner

Your own APIs call Keycloak too (the keys, the introspection), on the internal URL. They must **trust the same CA**:
add `ca.crt` to their trust store.

## Keycloak side

Keycloak needs to know its own public URL and that it is behind a proxy:

| Setting | Value | Why |
|---|---|---|
| `KC_HOSTNAME` | `https://login.example.com` | The public URL browsers and token issuers use; without it Keycloak would advertise its internal address |
| `KC_HOSTNAME_ADMIN` | `https://admin.example.com` | The Keycloak console on its own hostname, not on the login hostname every user of every organisation sees; the proxy then keeps that hostname off the internet |
| `KC_PROXY_HEADERS` | `xforwarded` | Trust `X-Forwarded-*` from the proxy to resolve the public scheme, host and port |
| `KC_HTTP_ENABLED` | `false` | Keycloak serves HTTPS only, on 8443, with its own certificate (see [TLS on every hop](#keycloak)) |
| `KC_HOSTNAME_BACKCHANNEL_DYNAMIC` | `true` | Orgkeep and the realm owner's APIs call Keycloak on its internal URL for token validation and the admin API; without this, Keycloak would only accept calls to `KC_HOSTNAME` |
| `KC_HEALTH_ENABLED` | `true` | Keycloak's own health probes, used by the orchestrator the same way as Orgkeep's |

The management port **9000** (Keycloak's health and metrics) is not proxied, for the same reason as Orgkeep's: it is
not meant to be reachable from the browser side.

Paths to proxy to Keycloak:

- On the **login hostname** (`login.example.com`): only `/realms/` and `/resources/`. Never `/admin/`: the console is not
  published there.
- On the **admin hostname** (`admin.example.com`): `/admin/` (the console and its admin API) and `/resources/`. The
  console signs in through the login hostname (Keycloak sends it to `KC_HOSTNAME`), which already serves `/realms/`.
  Proxying the whole admin hostname, as the snippets below do, is fine. Restrict it at the proxy to the internal
  network, a VPN or a list of allowed IPs.

Tested with Keycloak 26.8.1, Caddy 2.9 and nginx: `/admin/` answers 404 on the login hostname, the console works on the
admin hostname, and the admin hostname answers 403 outside the allow-list.

The realm owner uses the console in ON_PREM mode (confined to its own realm). The alternative is no admin hostname at all:
the console is then reached only on an internal port of Keycloak, and `ORGKEEP_KEYCLOAK_ADMIN_URL` points the realm
owner's link there.

## Orgkeep side

| Setting | Value | Why |
|---|---|---|
| `KEYCLOAK_URL` | the internal URL, e.g. `https://keycloak:8443` | How Orgkeep itself reaches Keycloak (admin API, token validation). Its CA must be trusted, see [TLS on every hop](#orgkeep-as-a-client-of-keycloak) |
| `ORGKEEP_KEYCLOAK_PUBLIC_URL` | `https://login.example.com` | Keycloak as browsers see it: the token issuer |
| `ORGKEEP_KEYCLOAK_ADMIN_URL` | `https://admin.example.com` | The Keycloak console as the realm owner's browser sees it: the console link of the dashboard. Without it, the link points to the public URL, where the console is not published |
| `ORGKEEP_DASHBOARD_URL` | `https://dashboard.example.com` | **Must equal the public origin exactly** (scheme, host, and port if not the default one). Orgkeep builds the dashboard client's redirect URI from it |

Orgkeep accepts forwarded headers out of the box in the image (no extra setting needed): it resolves the request's
scheme, host and port from `X-Forwarded-Proto`, `X-Forwarded-Host` and `X-Forwarded-Port` (or `Forwarded`), which fixes
the dashboard's `redirect_uri`, the `Secure` flag of its session cookie and the post-logout URI together. The proxy
must send `X-Forwarded-Proto` and `X-Forwarded-Host` on every request; `X-Forwarded-Port` is also needed whenever the
public port is not the default one for the scheme (`443` for `https`).

If a login request reaches Orgkeep with a resolved origin that does not match `ORGKEEP_DASHBOARD_URL`, Orgkeep logs a
rate-limited WARN naming both origins, for example:

```
Dashboard login reached as https://orgkeep:8443 but ORGKEEP_DASHBOARD_URL is https://dashboard.example.com: Keycloak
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
| `ORGKEEP_KEYCLOAK_CLIENT_SECRET` | The secret of the `orgkeep-admin` client Orgkeep calls the Keycloak admin API with. Keep it as a managed secret, not a plain environment variable in a compose file or manifest checked into a repository. Regenerating it in the Keycloak console stops Orgkeep until this variable is updated and Orgkeep restarted: to rotate it, regenerate, update, restart |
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

With TLS on the internal hop, a missing CA, trust store or admin client setting (see
[Orgkeep as a client of Keycloak](#orgkeep-as-a-client-of-keycloak)) looks like Keycloak not being reachable: Orgkeep
logs "Keycloak still not reachable" during the whole window, without naming the certificate. The `QUARKUS_OIDC_*`
settings are different: Orgkeep starts without them. `/q/health/ready` stays DOWN when both are missing, but is UP when
only one is: the REST API or the login of the dashboard then fails alone.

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
proxy Keycloak's own management port. Orgkeep's port 9000 stays plain HTTP even when its main port is HTTPS; the one of
Keycloak follows its main port (see [TLS on every hop](#keycloak)).

## Caddy snippet

Tested with Caddy 2.9. Caddy verifies the certificate of Orgkeep and of Keycloak against the internal CA:

```caddy
dashboard.example.com {
    reverse_proxy https://orgkeep:8443 {
        transport http {
            tls_trust_pool file /certs/ca.crt
        }
    }
}

login.example.com {
    # Only what the login needs: the console (/admin/) is not published on this hostname
    @login path /realms/* /resources/*
    handle @login {
        reverse_proxy https://keycloak:8443 {
            transport http {
                tls_trust_pool file /certs/ca.crt
            }
        }
    }
    respond 404
}

admin.example.com {
    # The Keycloak console, for the internal network and the VPN only
    @internal remote_ip 10.0.0.0/8 192.168.0.0/16
    handle @internal {
        reverse_proxy https://keycloak:8443 {
            transport http {
                tls_trust_pool file /certs/ca.crt
            }
        }
    }
    respond 403
}
```

Behind another proxy or a load balancer, `remote_ip` sees that proxy's address: see `trusted_proxies` in the Caddy
documentation.

Caddy sends `X-Forwarded-Proto`, `X-Forwarded-Host` and `X-Forwarded-For` by default, obtains and renews the certificate
of the public names automatically, and needs no extra configuration for the forwarded headers Orgkeep relies on (on a
public port other than 443, add `header_up X-Forwarded-Port <port>`).

## nginx snippet

```nginx
server {
    listen 443 ssl;
    server_name dashboard.example.com;

    # ... ssl_certificate, ssl_certificate_key ...

    # The dashboard's own session cookie coming back in on later requests needs room on the way in (this directive
    # is only allowed at the http or server level, not in a location).
    large_client_header_buffers 4 16k;

    location / {
        proxy_pass https://orgkeep:8443;
        # Verify the certificate of Orgkeep against the internal CA. Without proxy_ssl_verify on, nginx encrypts
        # but does not check who it talks to.
        proxy_ssl_trusted_certificate /certs/ca.crt;
        proxy_ssl_verify on;
        proxy_ssl_server_name on;
        proxy_ssl_name orgkeep;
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
    }
}
```

A matching `server` block, with `proxy_pass https://keycloak:8443;` and `proxy_ssl_name keycloak;`, proxies Keycloak on
its own hostname (`login.example.com`), with the same `proxy_ssl_*` and buffer lines, but only for the paths of the login:

```nginx
location /realms/ { ... }
location /resources/ { ... }
location / { return 404; }
```

(the same `proxy_*` lines in the first two, and nothing for `/admin/`, which answers 404 like on the Caddy side). The console gets a third `server` block, with
`server_name admin.example.com;`, the same `proxy_*` lines in a `location / { ... }`, and an allow-list inside it:

```nginx
    allow 10.0.0.0/8;
    allow 192.168.0.0/16;
    deny all;
```

Tested with the stable version of nginx: with these values, a complete login to the dashboard works. The size of the
buffers is still not measured: the values follow the sizing nginx's and Keycloak's own reverse-proxy documentation
recommend for large cookies, scaled up from nginx's default (4k or 8k depending on the platform) to a safe round number.
Treat them as a starting point, and raise them further if your proxy's own logs still show
"upstream sent too big header" for a particular deployment (extra claims, many organisations or roles on a token can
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
            - containerPort: 8443
            - containerPort: 9000
          envFrom:
            - configMapRef:
                name: orgkeep-config
            - secretRef:
                name: orgkeep-secrets
          volumeMounts:
            - name: tls
              mountPath: /certs
              readOnly: true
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
      volumes:
        - name: tls
          secret:
            secretName: orgkeep-tls # tls.crt, tls.key and ca.crt, for instance made by cert-manager
```

The settings of [TLS on every hop](#orgkeep-as-a-server) go in `orgkeep-config`, with the paths of the mounted files
(`/certs/tls.crt`, `/certs/tls.key`, `/certs/ca.crt`). The Service and the Ingress or the proxy point at port **8443**
and speak HTTPS to it. For Keycloak, give the Ingress the same split as the proxy snippets: one host for the login
(`/realms/` and `/resources/` only), and one for the console (`/admin/` and `/resources/`, or the whole host; the console
signs in through the login host) restricted to your internal network (for instance with the allow-list annotation of
your Ingress controller). The probes of Orgkeep stay in HTTP on 9000. For Keycloak, mount its own certificate the
same way, and give its probes on port 9000 `scheme: HTTPS` in `httpGet` (unless you keep that port in HTTP with
`KC_HTTP_MANAGEMENT_SCHEME=http`).

`strategy: Recreate` avoids a rolling update briefly running two instances at once; the probes above only make sense
with `replicas: 1`. `startupProbe` gates the other two probes until it succeeds, so `failureThreshold` needs enough
room for Keycloak's own startup retry window plus Orgkeep's first-time bootstrap (realm creation), not just a cold
start on an existing realm.

## Security

- Keep Orgkeep's port (8443, or 8282 / 8284 without TLS) and the management port (9000) off the public network; only the
  reverse proxy should be reachable from the browser side. The same goes for the ports of Keycloak (8443 and 9000).
- `QUARKUS_HTTP_PROXY_TRUSTED_PROXIES` is worth setting if Orgkeep's port could otherwise be reached directly: without
  it, anyone reaching that port can forge `X-Forwarded-*` headers. The impact of a forged header is limited (Keycloak
  still only accepts the dashboard's real redirect URI, the actual OIDC URLs Orgkeep's own code uses are unaffected),
  but a forged request still trips the login-origin WARN, which is rate-limited precisely because of this.
- Turn on two-factor authentication for the realm owner account (recommended): in the Keycloak console, add the
  required action "Configure OTP" to the user. The realm owner can do a lot in Keycloak (see
  [Privileges](../../concepts/architecture/#privileges)), and the requirements of the organisations do not cover this
  account. Orgkeep does not require it by default (it would get in the way of anyone trying Orgkeep), but logs a
  warning at each startup of an existing realm (not at the very first one, which creates it) when the realm owner
  has no authenticator and no enrolment pending, in a deployment that looks like production (`ORGKEEP_DASHBOARD_URL` is an `https` origin, demo mode off).
- There is no audit trail of administrative actions yet. Orgkeep writes to Keycloak as its service account
  `orgkeep-admin`, so the admin events of Keycloak (off by default) record that account, not the person who acted.
  The log of Orgkeep names the organisation and the realm of a change, and the person who acted only for the
  two-factor settings.

## Everything on a single machine

:::note
When Keycloak, Orgkeep, PostgreSQL and the proxy all run on **one machine**, and nothing else can listen on it, plain HTTP
between the components is acceptable: only the proxy has TLS, which is the simplest setup, with a single certificate.
Go back to HTTP like this:

- **Keycloak**: `KC_HTTP_ENABLED=true`, and no `KC_HTTPS_CERTIFICATE_FILE` nor `KC_HTTPS_CERTIFICATE_KEY_FILE`. Remove
  `sslmode` and `sslrootcert` from `KC_DB_URL`, and the `ssl` settings of PostgreSQL;
- **Orgkeep as a server**: remove **all** the settings of [Orgkeep as a server](#orgkeep-as-a-server), including
  `QUARKUS_HTTP_INSECURE_REQUESTS`. Orgkeep listens on **8284** (8282 for the image without the dashboard);
- **Orgkeep as a client**: `KEYCLOAK_URL=http://keycloak:8080`, and remove the four TLS settings of
  [Orgkeep as a client of Keycloak](#orgkeep-as-a-client-of-keycloak);
- **The proxy**: to Keycloak, `reverse_proxy keycloak:8080` or `proxy_pass http://keycloak:8080;`; to Orgkeep,
  `reverse_proxy orgkeep:8284` or `proxy_pass http://orgkeep:8284;`. Remove the `transport` block (Caddy) or the
  `proxy_ssl_*` lines (nginx).

The rest of this guide (forwarded headers, secrets, probes, the buffers of nginx) is the same.
:::
