# Orgkeep dashboard

The web UI of [Orgkeep](../README.md), for the realm owner (organisations, catalogs,
products, login client, token previews) and the org admins (members and teams of their organisation).

The dashboard embeds the core: **one application**, the REST API of the core under `/api` plus the front (React,
served by Quarkus), so a single image to deploy, `ghcr.io/orgkeep/orgkeep`. The browser logs in through Keycloak and
keeps an encrypted session cookie: the front never sees a token. Applications keep calling the same API with bearer
tokens, as with the core alone.

To try it without building anything: the demo stack of
[orgkeep-examples](https://github.com/orgkeep/orgkeep-examples) (`docker compose up`, then http://localhost:8284).

> **Status: early preview (0.x).** Orgkeep is ready to be tried, including in production behind a reverse proxy
> (see the [production deployment guide](https://orgkeep.org/docs/latest/deploy/production/)). Feedback is welcome
> in the [issues](https://github.com/orgkeep/orgkeep/issues). No upgrade path between 0.x versions, and known
> limitations: see the [status](../README.md).

## Requirements

- Java 25, Maven 3.9, and Docker (Keycloak is started by Quarkus Dev Services in dev mode and in the tests);
- Node.js is downloaded by the build (Quinoa), nothing to install.

## Run it in dev mode

The dev mode starts from this directory, and Maven takes the core from the local Maven repository: install it first,
from the root of the repository (again after a change of its dependencies or of the parent pom):

```
mvn install -DskipTests -pl orgkeep-core -am
```

Then, from this directory:

```
mvn quarkus:dev
```

Open http://localhost:8284 and log in as `realm-owner` / `password` (or `org-owner`, `org-user`: see the demo
accounts in the [README of the core](../orgkeep-core/README.md)). The front has hot reload (the Vite dev server runs behind Quarkus), the Java
code live reload. Keycloak runs on http://localhost:8280 and Mailpit on http://localhost:8025, as with the core.

Tests: `mvn test`.

## The TypeScript types of the API

The types the front uses for the records of the core (`src/main/webui/src/api/schema.d.ts`) are generated from the
OpenAPI contract of the app (the core and the dashboard), and committed. After a change of a record or of an endpoint of the core, regenerate
them: build the dashboard (it writes the contract to `target/openapi`), then generate and commit the result:

```
mvn package -DskipTests -pl orgkeep-dashboard -am          # from the root of the repository
cd orgkeep-dashboard/src/main/webui
npm run api:generate
```

The CI builds the project, generates the file again and fails if it differs from the committed one.

## Run it with Docker

From the root of the repository, which builds the core first:

```
mvn package -Pdocker -pl orgkeep-dashboard -am        # ghcr.io/orgkeep/orgkeep:<version>
```

The application listens on port **8284** (`QUARKUS_HTTP_PORT` to change it): the dashboard on `/`, the API on
`/api`, Swagger UI on `/q/swagger-ui` when enabled, plus **9000** for the health probes (`/q/health/live`,
`/q/health/ready`, `/q/health/started`).

For a real deployment (reverse proxy, secrets, health probes, settings to never carry over from a demo), see
[Production deployment](https://orgkeep.org/docs/latest/deploy/production/).

## Configuration

Everything of the core (Keycloak, realm, owner, emails...), plus `ORGKEEP_DASHBOARD_URL`, the public URL of the
dashboard (required). Orgkeep creates the Keycloak client the browser logs in with from it, and keeps it up to date at
each startup: there is no secret to configure.
The complete reference, with every variable, is in the documentation:
https://orgkeep.org/docs/latest/reference/configuration/ (its source is [`documentation/`](../documentation)).

## Contributing

Contributions are welcome: see [CONTRIBUTING.md](../CONTRIBUTING.md). Commits are signed off (DCO), no contributor
license agreement.

## License

[Apache License 2.0](../LICENSE).
