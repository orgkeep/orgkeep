# Orgkeep

![Build](https://github.com/orgkeep/orgkeep/actions/workflows/build.yml/badge.svg)
![License](https://img.shields.io/badge/license-Apache%202.0-blue)
![Status](https://img.shields.io/badge/status-early%20preview-yellow)
![Java](https://img.shields.io/badge/Java-25-orange)

Orgkeep makes multi-tenant B2B on Keycloak simple. A *realm owner* (a B2B company) creates one **organisation** per
customer and names its **org admins**, who invite their users and give them access through **teams**. The realm owner
sells **products** from **catalogs**, with features and quotas, and the tokens of the users carry what their
organisation bought, in the standard `resource_access` claim plus a claim per catalog (quotas and parameters).

Orgkeep runs on top of Keycloak 26 (its native Organizations included). It owns the integrity of what it writes in
Keycloak and needs no database of its own: everything is stored in Keycloak.

To try it without building anything: the demo stack of
[orgkeep-examples](https://github.com/orgkeep/orgkeep-examples) (`docker compose up`, then http://localhost:8284), or the
[getting started guide](https://orgkeep.org/docs/latest/getting-started/).

> **Status: early preview (0.x).** Orgkeep is ready to be tried and evaluated, not yet for production: it will be
> production-ready with its 1.0 (see [Towards 1.0](#towards-10)). Feedback is welcome in the
> [issues](https://github.com/orgkeep/orgkeep/issues).
> - No upgrade path between 0.x versions: a change of format applies to new objects only, and a realm may have to
>   be created again.
> - Known limitation: one realm per Orgkeep instance.
> - Known limitation: one Orgkeep instance per realm, no high availability (the locks are in memory and the
>   bootstrap is single). While Orgkeep is down, Keycloak keeps issuing and validating tokens: only the
>   administration stops.
> - Known limitation: no audit trail of administrative actions yet.
> - Known limitation: two-factor authentication supports TOTP only.

## Towards 1.0

- 1.0 is the first production-ready version. From 1.0 on, each change of format comes with its migration, so that
  you can upgrade from one version to the next, unlike 0.x.
- Planned for 0.5: least privilege for the Keycloak rights of `orgkeep-admin` and of the realm owner
  ([#123](https://github.com/orgkeep/orgkeep/issues/123)), and two-factor authentication required for the realm owner
  by default ([#124](https://github.com/orgkeep/orgkeep/issues/124)).
- The rest is on the [roadmap](https://github.com/orgs/orgkeep/projects/3).

## What is in this repository

Three modules, released together with one version:

| Module | What | Image | Quality Gate |
|---|---|---|---|
| [`orgkeep-core`](orgkeep-core) | The REST API: integrate Orgkeep with your own screens and tools | `ghcr.io/orgkeep/orgkeep-core` | [![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=orgkeep-core&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=orgkeep-core) |
| [`orgkeep-dashboard`](orgkeep-dashboard) | The same API plus a web UI for the realm owner and the org admins: one application | `ghcr.io/orgkeep/orgkeep` | [![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=orgkeep-dashboard&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=orgkeep-dashboard) |
| [`orgkeep-theme`](orgkeep-theme) | A Keycloak theme in the look of Orgkeep (login page of the dashboard, emails, account console) | `ghcr.io/orgkeep/orgkeep-keycloak` (Keycloak with the theme) | [![Quality Gate Status](https://sonarcloud.io/api/project_badges/measure?project=orgkeep-theme&metric=alert_status)](https://sonarcloud.io/summary/new_code?id=orgkeep-theme) |

How to run each one is in its README. The documentation, with the configuration reference, is at
https://orgkeep.org/docs/latest/ (its source is [`documentation/`](documentation)). How the components fit together and
what each one can do is in [Architecture and security](https://orgkeep.org/docs/latest/concepts/architecture/).

## Build

Java 25, Maven 3.9, and Docker for the tests (Keycloak is started by Quarkus Dev Services). Node.js is downloaded by
the build of the dashboard, nothing to install.

```
mvn verify                       # every module, with the tests
mvn verify -pl orgkeep-core      # the core alone (no Node.js)
mvn package -Pdocker             # also the images of the core and of the dashboard
```

## Contributing

Contributions are welcome: see [CONTRIBUTING.md](CONTRIBUTING.md). Commits are signed off (DCO), no contributor
license agreement.

## License

[Apache License 2.0](LICENSE).
