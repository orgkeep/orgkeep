---
title: Architecture and security
description: The components of Orgkeep and how they talk to each other, what is stored where, what is not on the token path, the privileges of each account in Keycloak, and the limits of the current version.
sidebar:
  order: 4
---

This page is for whoever has to decide whether Orgkeep can be deployed: what it is made of, what flows where, what it
can do in Keycloak, and what it does not do yet. Orgkeep is an early preview (0.x): see
[Towards 1.0](https://github.com/orgkeep/orgkeep#towards-10).

![Keycloak at the centre. Orgkeep configures it through its admin REST API. Users and applications log in to Keycloak. The APIs of the realm owner validate its tokens and do not know Orgkeep. PostgreSQL holds everything Keycloak stores.](../images/architecture.svg)

## Components

- **Keycloak 26 and its PostgreSQL.** Keycloak is the identity provider: it authenticates the users, issues the tokens
  and holds all the data, in its database.
- **Orgkeep.** The core, a REST API, and optionally the dashboard in the same application (the image
  `ghcr.io/orgkeep/orgkeep`; `ghcr.io/orgkeep/orgkeep-core` is the API alone). It has **no database of its own**: it
  configures Keycloak through the admin API and reads from it.
- **The theme.** Templates and static resources (login page, emails, account console) loaded by Keycloak: no Java code,
  and it calls nothing.
- **Your APIs.** The APIs of the realm owner. They are not part of Orgkeep.

## Data flows

- **Login and tokens.** The users and the applications talk to Keycloak only (OpenID Connect). Orgkeep is not involved.
- **Your APIs.** An API validates a token with the public keys of Keycloak (JWKS) or by introspection, optionally with
  the Java library [orgkeep-token](https://github.com/orgkeep/orgkeep-token), which reads the token. See
  [Integrating your applications and APIs](../../guides/integrators/). The APIs do not call Orgkeep and do not need to
  know it exists.
- **Administration.** The realm owner and the members of an organisation, according to their roles, call Orgkeep
  through its REST API or the dashboard. Orgkeep checks their roles, then calls the Keycloak admin API as the service account `orgkeep-admin`.

### Orgkeep is not on the token path

Orgkeep installs nothing in Keycloak, apart from the optional theme (templates and static resources, no Java code): no
extension, no provider. Everything that reaches the tokens (roles, group
attributes, mappers) is written as ordinary Keycloak objects and read by Keycloak's own mappers. So **while Orgkeep is
down, logins, token issuance and token validation keep working**; only the administration stops (and the dashboard,
which is part of Orgkeep).

## What is stored where

Everything is in Keycloak's database: organisations, groups, roles, attributes, users, catalogs and products. Orgkeep
keeps only in-memory state: the locks that serialise the changes of an organisation, caches of Keycloak ids, and the
secret of the dashboard client read from Keycloak. A background operation (enabling or disabling an organisation) is
marked on the organisation in Keycloak and resumed at the next startup. The locks being in memory is one of the reasons
why there is a single instance per realm.

## Backups

Back up Keycloak's PostgreSQL. Orgkeep has nothing to back up besides its configuration and its secrets (see
[Secrets](../../deploy/production/#secrets)).

## Personal data and logs

The personal data (names, emails, passwords, the secrets of the authenticator apps) lives in Keycloak. Orgkeep does not
store it, but its logs name some of it: **emails and usernames** appear in some INFO and WARN lines (members added or
refused, members left enabled in a disabled organisation, changes of the realm owner, the creation of a realm with its
owner). Treat the logs of Orgkeep as personal data too.

## Security model

- **Authentication** is Keycloak's (OpenID Connect). Orgkeep trusts only tokens of its realm.
- **Roles.** The realm owner (`realm-owner`) administers the realm. In each organisation, `org-owner` includes
  `org-admin`, which includes `org-user`: client roles of the client `org-<org>`. An org admin can only reach their own
  organisation, whatever the request. See [Organisations](../organisations/).
- **Tokens.** What a token contains is in [The token](../token/).
- **The Keycloak console** is on its own admin hostname (`KC_HOSTNAME_ADMIN`), which the production guide keeps
  unreachable from the internet: see [Production deployment](../../deploy/production/#keycloak-side).
- **TLS** on every hop, with the settings it needs: [Production deployment](../../deploy/production/#tls-on-every-hop).
- **Two-factor authentication.** An organisation can require it of its members, see
  [Two-factor authentication](../two-factor/). It is not required of the realm owner yet: see
  [Privileges](#privileges).
- **Login security.** A minimum password length (12 by default) and a temporary lockout after failed logins are set in
  every realm Orgkeep creates, see [Login security](../../reference/configuration/#login-security) and
  [Lockout after failed logins](../../guides/accounts/#lockout-after-failed-logins).
- **The dashboard** keeps the tokens in an encrypted, `HttpOnly` session cookie: the JavaScript of the front never sees a
  token. A request that uses the cookie must carry the header `X-Requested-With: JavaScript` (protection against
  cross-site requests), and the responses of the front and of the API carry a `Content-Security-Policy` that restricts
  what a page can load.

## Privileges

What each account can do in Keycloak, exactly:

- **`orgkeep-admin`.** The service account of this client holds 18 roles of `realm-management` in its own realm (the
  list is in the [configuration reference](../../reference/configuration/)): everything `realm-admin` includes except
  impersonation and the authorization roles. The client has *Full scope allowed*. It can manage users, clients and their
  secrets, roles, groups, authentication flows, organisations, realm settings and events in that realm, and nothing in
  other realms or in `master`. It cannot impersonate a user, nor give itself that right.
- **The realm owner**, in `on-prem` mode (`ORGKEEP_MODE`, the default). The realm role `realm-owner` includes the same
  18 roles, which give access to the Keycloak console, confined to the realm. The two accounts hold the same set on
  purpose: the realm owner can read or regenerate the secret of `orgkeep-admin`, and the service account can give the
  realm owner's role to a user, so each reaches the other's rights. The realm owner cannot impersonate the users of the
  realm. In `saas` mode the role does not include them.
- A realm created by an earlier version, where both accounts hold `realm-admin`, is narrowed at the first startup.
- **Org owners, org admins and org users** have no administration role in Keycloak: their rights are checked by
  Orgkeep, from their client roles of `org-<org>`.
- **Two-factor authentication of the realm owner** is not required by default. Turn it on for this account (in the
  Keycloak console, add the required action "Configure OTP" to the user): Orgkeep logs a warning at startup on a
  production-like deployment where the realm owner has no second factor.

## Availability and scale

One Orgkeep instance per realm: the locks are in memory and the startup configuration of the realm runs on one instance, so there is **no high availability
yet**. Keycloak keeps working while Orgkeep is down (see above). The load limits of Orgkeep have not been measured yet.

## Upgrades

There is no upgrade path between 0.x versions: a change of format applies to new objects only, and a realm may have to
be created again. From 1.0 on, each change of format comes with its migration. See
[Towards 1.0](https://github.com/orgkeep/orgkeep#towards-10).

## Audit

There is no audit trail of administrative actions yet. What is available, and what the logs say, is in the
[Security section of the production guide](../../deploy/production/#security).
