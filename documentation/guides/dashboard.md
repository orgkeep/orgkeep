---
title: The dashboard
description: What the realm owner and the org admins see in the dashboard, the tabs of the Configuration page, the language selector and the dark mode.
sidebar:
  order: 8
---

The dashboard is the web UI of the image `ghcr.io/orgkeep/orgkeep` (see [Getting started](../../getting-started/) to try
it). It is only a front: it calls the REST API with the session of the user, so everything it does is also possible
through the API, and what a user may do is decided by the API, not by what the dashboard shows.

## What each role sees

The left menu depends on the roles of the user, and a user who has none of them only sees **Home**.

| Who | Menu | What for |
|---|---|---|
| Everyone | **Home** | The name, the realm roles and the organisations of the user. An org admin also sees the exposed attributes of its organisation (see [Managing accounts](../accounts/#attributes-of-an-organisation)) |
| The realm owner | **Organisations**, **Catalogs**, **Configuration** | The organisations (create, assign products, seats, attributes, owners, suspensions, disable), the catalogs and their products, and the settings of the realm |
| An org admin (and an owner) | One group per organisation it administers: **Members**, **Teams**, **Service accounts** | Invite and manage its members, its teams and its service accounts, turn the second factor on or off |
| A team manager (not an org admin) | **My teams**, under its organisation | The teams it manages: add people of the organisation to them and take them out |

The realm owner can open every organisation, with the tabs **Members**, **Products**, **Teams**, **Service accounts**
and **Attributes**. Its **Members** tab is not the member screen of an org admin: it manages the owners, the suspensions
and the account ids. Adding, disabling or removing a member is done on the screens of the org admins, or with the REST
API. The pages are described with the concepts: [Organisations](../../concepts/organisations/),
[Catalogs, products and features](../../concepts/catalogs/), [Teams](../../concepts/teams/) and the
[token preview](../../concepts/token/) (the **Members** tab of an organisation, or the page of a team).

## Team managers

On the page of a team, an org admin (or the realm owner) has a **Managers** section: the members of the organisation who
manage the team. **Name a manager** searches the members of the organisation, **Remove** takes the role back. The
predefined teams `admin` and `users` have no managers, so the section is not shown there. A manager need not be a member
of the team.

A manager sees **My teams** in the menu. Each team opens its own page: what the team gives (products, features, quotas
and catalog roles) is shown read only, the members can be removed (the manager too), and people are added by typing a
search: the page lists the members of the organisation who are not in the team and match it. A manager changes nothing
else: no service account, no product, no catalog role, no other team.

The menu follows the session: a newly named manager sees **My teams**, and a removed one loses it, after logging in again
or reloading the page (the dashboard then refreshes the session).

## Realigning the teams of an organisation

On the page of an organisation, the realm owner has a **Realign teams** button. The rights of a team are written by
Orgkeep on its groups; if someone changes them in the Keycloak console (a role added, an attribute removed), the tokens
no longer match what the teams say. The button opens a window that first shows, without changing anything, what a
realign would do group by group: roles to grant or remove, attribute names to write or remove (never their values).
**Apply** then sets back what Orgkeep wrote. Memberships are not touched, and a subgroup created under a team is only
reported as a warning. The button is greyed while another change of the organisation is in progress.

## The Configuration page

Realm owner only. It has five tabs, and the tab is in the address (`?tab=tokens`), so a link opens it.

![The Tokens tab of the Configuration page](../images/configuration.png)

### Applications

The client your applications log in with: the same one for the users of every organisation. The box **For your
developers** gives what an application needs: the client id, the issuer, the link to the OpenID configuration, and the
flow (a public client: authorization code with PKCE, no secret). Then **Your applications**:

- **Redirect URIs** and **Post logout redirect URIs**: where users come back after the login and the logout. `https`
  (`http` only on `localhost`), or the URI of a mobile app in reverse domain notation (`com.example.app:/callback`); a
  wildcard only at the end. The post logout redirect URIs also accept `+` alone, meaning the same URIs as the redirect
  URIs. Until there is one, nobody can log in through this client;
- **Web origins**: the origins allowed to call Keycloak from a browser (CORS);
- **Default catalogs**: the catalogs that are in every token of this client. The others are only there when the
  application asks for them (`scope=<catalog>`, see [The token](../../concepts/token/#which-catalogs-are-in-the-token));
- **Home URL**: the link shown to an invited member after choosing a password, on the last page of Keycloak
  (**Back to Application**). Empty: no link.

### Tokens

- **Lightweight tokens**: the tokens of the login client carry only who the user is, and your APIs read the rest by
  introspection (see [Lightweight tokens](../../concepts/token/#lightweight-tokens)). Turning it on asks for a
  confirmation: every API must introspect first.
- **Service accounts**: **Lightweight tokens for new service accounts**, the default for the service accounts created
  afterwards.
- **Token attributes**: the keys of the attributes of the organisations that are exposed as `org.<key>` claims, for every
  organisation (see [Managing accounts](../accounts/#attributes-of-an-organisation)).

### Login

- **Login theme**: the theme Keycloak shows on the login pages of every user, chosen among those installed in Keycloak.
- **Two-factor authentication**: **Impose two-factor authentication on all organisations**, for the present ones and the
  ones created later (see [Two-factor authentication](../../concepts/two-factor/)).

### Email server

The SMTP server through which Keycloak sends the invitations, the password resets and the email verifications: host,
port, from address and name, STARTTLS (on by default for a new server), SSL, username and password. **Remove the email server** stops all emails, and
invitations are not sent. When the server comes from `ORGKEEP_SMTP_HOST` (see the
[configuration](../../reference/configuration/#emails)), the fields are read-only: remove the `ORGKEEP_SMTP_*`
variables and restart Orgkeep to manage it here.

### Orgkeep API

The client your own admin screens log in with, if you build them on the REST API instead of using this dashboard: same
login page, no catalog in its tokens, never lightweight. You set the redirect URIs, post logout redirect URIs and web
origins of those screens here, with the same rules, except that mobile apps are not allowed.

## Language and dark mode

The **language selector** of the header switches between English and French at once, and the choice is remembered by the
browser. It is also passed to the login page, so that Keycloak shows its own page in the same language; without a
choice, Keycloak follows the browser. The language list of the other login pages is a setting of the realm (see
[Configuration](../../reference/configuration/#languages-of-the-login-pages)).

There is no switch for the **dark mode**: the dashboard follows the setting of the operating system, and changes with it
without a reload.
