---
title: Orgkeep documentation
description: What Orgkeep is, and where to start.
sidebar:
  order: 1
---

Orgkeep makes multi-tenant B2B on Keycloak simple. A *realm owner* (a B2B company) creates one **organisation** per
customer and names its **org admins**, who invite their users and give them access through **teams**. The realm owner
sells **products** from **catalogs**, with features and quotas, and the tokens of the users carry what their
organisation bought, in the standard `resource_access` claim plus a claim per catalog (quotas and parameters).

Orgkeep runs on top of Keycloak 26 (its native Organizations included). It owns the integrity of what it writes in
Keycloak and needs no database of its own: everything is stored in Keycloak.

There are two ways to use it:

- **Core alone** (image `ghcr.io/orgkeep/orgkeep-core`): integrate Orgkeep through its REST API, with your own screens
  and tools.
- **Core + dashboard** (image `ghcr.io/orgkeep/orgkeep`): the same API, plus a web UI for the realm owner and the org
  admins.

:::note[Early preview (0.x)]
Orgkeep is ready to be tried. There is no upgrade path between 0.x versions: a change of format applies to new
objects only, and a realm may have to be created again. Feedback is welcome in the
[issues](https://github.com/orgkeep/orgkeep/issues).
:::

## Where to start

- [Getting started](getting-started/): run the demo stack and look around, in a few minutes.
- [Configuration](reference/configuration/): every setting of the core and of the dashboard.
- [Two-factor enrolment API](reference/two-factor-enrolment/): enrol a member's authenticator app from your own backend.
- [Production deployment](deploy/production/): behind a reverse proxy, with health probes.

## Concepts

The model behind Orgkeep, in the order it is easiest to read:

- [Organisations](concepts/organisations/): the realm owner, the organisations, their roles, members, service accounts
  and how an organisation is laid out in Keycloak.
- [Catalogs, products and features](concepts/catalogs/): what the realm owner sells, simple and metered products,
  parameters, catalog roles, and what an organisation bought.
- [Teams](concepts/teams/): how an org admin gives products, features and catalog roles to its users.
- [Quotas and pools](concepts/quotas/): what a pool is, and how an API counts against the pools of a token.
- [Two-factor authentication](concepts/two-factor/): how an organisation requires a second factor of its members, who can lift it, and what Orgkeep assumes about identity providers.
- [The token](concepts/token/): the claims of an access token with concrete examples, the rules on which catalogs are
  in it, and lightweight tokens.

## Guides

- [Integrating your applications and APIs](guides/integrators/): how an application gets its tokens, and how an API
  verifies them, checks a feature, counts against the pools and reads the parameters, with the Java library
  [orgkeep-token](https://github.com/orgkeep/orgkeep-token) for Spring Boot, Quarkus and plain Java.

More is coming: guides for the realm owner and the org admins.

## Links

- Source code and issues: [github.com/orgkeep/orgkeep](https://github.com/orgkeep/orgkeep)
- The roadmap: [Orgkeep roadmap](https://github.com/orgs/orgkeep/projects/3)
