---
title: Teams
description: How an org admin gives products, features and catalog roles to its users with teams, and how those rights reach the tokens.
sidebar:
  order: 7
---

The realm owner decides what an organisation **bought**; the org admin decides **who gets what** among that, with
**teams**. A team is a group of the organisation that gives products and catalog roles to all its members.

![The team sales of acme](../images/team.png)

## Teams of an organisation

The teams are the groups under `/<org>/user-groups`, in a flat list. A user can be in several teams. Two are
predefined and cannot be deleted:

- `admin`: its members are org admins (role `org-admin`, see [Organisations](../organisations/));
- `users`: every member of the organisation is in it, and cannot be taken out (role `org-user`), **except the
  owners**: the realm owner takes a member out of `users` when it makes it an owner, and puts it back when it revokes
  the ownership (see [Owners](../organisations/#owners)).

The org admin creates the others: `sales`, `accounting`, one per application, whatever fits the organisation. Deleting
a team removes what it gave from its members.

To give something to **every** member, configure the team `users`: there is no separate notion of default role. In the
demo, `users` gives `products/billing`, which is why `org-user` gets it. Remember that the owners are not in `users`: to
give something to them too, put them in a team that gives it as well.

## Team managers

In an organisation with hundreds of people, one org admin managing every team is a bottleneck. An org admin (or an
owner, or the realm owner) can name **managers** of a team. A manager adds members of the organisation to the team and
removes them, **without being an org admin**. A manager never changes what the team gives (products, features, quotas,
catalog roles), never names other managers, and never sees another team: the other teams stay hidden, their names too.

- Only an org admin names managers: `PUT /api/organisations/{org}/user-groups/{team}/managers/{userId}` and the same
  with `DELETE`, both idempotent. The user must be a person who is a member of the organisation (not a service
  account), and does not have to be in the team. The predefined teams `admin` and `users` have no manager (`409`): a
  manager of `admin` would be an org admin.
- On the teams they manage, a manager reads the team (with what it gives, read-only), lists its members, searches the
  members of the organisation who are not in it (`GET .../candidates?search=`, the search is required) and adds or
  removes a member, themselves included. The other endpoints of a team stay for the org admins and answer `403` to a
  manager.
- `GET /api/organisations/{org}/managed-teams` returns the names of the teams the caller manages.
- The team's `managerIds` (in `GET .../user-groups` and `GET .../user-groups/{team}`) lists the managers.

The mark is a client role per team on the organisation client, `team-manager:<team>` (for example `org-acme` /
`team-manager:ops`), given directly to the user. It is part of the format frozen for 1.0. It is in the tokens of
`orgkeep-api` (the client that calls Orgkeep's own API), and **never in the tokens of the login client**: your
applications see the three roles `org-owner`, `org-admin` and `org-user` of an organisation, nothing else.

Removing a member from the organisation removes their manager roles, and deleting a team deletes its role. Like
`org-admin`, a revoked manager keeps their rights until their access token expires.

## What a team gives

An org admin gives a team two kinds of things.

### Products

A team gives a product that the organisation has bought, with:

- **its features**: by default all the features the organisation bought, including those it buys later. The org admin
  can list fewer; the list is then fixed, and always intersected with what the organisation bought. A feature that
  was not bought never reaches the token, whatever a team asks for;
- **a quota of team** (optional, see below).

How this works depends on the kind of product:

| | Simple product | Metered product |
|---|---|---|
| Features | any, **or none**: the user then has the product, and its catalog roles decide what it can do | **at least one** |
| Access role `billing` in the token | yes | no, only the features |
| Quota of team | one, optional, with its own cycle (by default the one of the organisation) | none for the product, but **one optional quota per metered feature given**, each with its own cycle (by default the one of the organisation for this feature) |

In the demo, the team `sales` of `acme` gives:

- in `prod`: `shop` with the features `write` and `search`, and `billing` with `stats` and `search`, with a team quota
  of 50 / daily on `search` of `billing`;
- in `sandbox`: the same, without a team quota.

The team `accounting` gives every feature of `billing`, which is `read`, `write`, `stats`, `search` and `dig` in both
catalogs.

A team can only give a product that the organisation has bought, and a quota of team can only be set on a feature that
the team gives and that is metered. Giving the product again replaces everything that was set for it on the team.

### Catalog roles

A team also gives **catalog roles** that the realm owner made grantable (`searcher`...), in a catalog where the
organisation has at least one product. They are independent of the products. A role reserved to the realm owner cannot
be given by a team.

## The quota of a team

Without a quota of team, a member of the team consumes the pool of the organisation, like everyone. With one, the team
gets **its own pool**: a budget shared by all its members, in addition to the pool of the organisation. Both pools
apply to each call. The pool of a team is always hard, even if the one of the organisation is soft. The size of the team quota is up to the org admin, and the sum of the quotas of the teams may
exceed the quota of the organisation: the pool of the organisation remains the real ceiling.

A quota of team is a ceiling for the team, not a reservation: it does not guarantee that the team can consume it if the
organisation has no room left. The pools and how an API counts them are in [Quotas and pools](../quotas/).

## Teams with service accounts

An org admin can put the [service accounts](../organisations/#service-accounts) of the organisation in teams, from the
page of the team. A service account in a team gets exactly the rights of a person of this team. It cannot be put in
`admin` nor in `users`: a service account never has a role of the organisation.

A team may mix people and service accounts, but **the pools of a team are shared by all its members**: if people use up
the quota of the team, the application stops. The advice is:

- **one team per application**, so that an application is not blocked by the people;
- **a quota of team on the teams of people**, to keep room for the applications.

For example, an organisation with a quota of 1000, a team of people capped at 700 and a team of the application with no
team quota: the application always keeps at least 300, since people cannot use more than 700 of the pool of the
organisation. The dashboard shows a warning on a mixed team, without blocking it.

## How the rights reach the token

Orgkeep calculates nothing when a token is issued, and writes nothing on the users for the teams (the exceptions are the catalog roles the realm owner grants directly to a
user, and the role `org-owner`). The rights are **written in advance
on the group of the team**, and the **native mappers of Keycloak** put them in the token:

- the **roles** (the product, its features, the catalog roles) are client role mappings of the team group, and come
  out in `resource_access`;
- the **quotas** and **parameters** are attributes of the team group, read by native attribute mappers into claims.

No Keycloak extension is needed, so Orgkeep works with any Keycloak 26, including one that you do not control. Every
change keeps the groups right at once:

- a team is updated when it changes;
- when the realm owner renegotiates an assignment (quotas, bought features, parameters), the teams of the organisation
  that give this product are updated;
- when a product is unassigned, a feature is deleted or no longer bought, or a catalog role is deleted or no longer
  grantable, it is removed from the teams.

A user in several teams receives the union of what they give: the roles of all its teams, and the pools of all its
teams (see [Quotas and pools](../quotas/#several-teams)). What a user gets is what is in the token, and the realm owner
can see it for any member with the **Token preview** of the dashboard (see [The token](../token/)).

:::caution
Because the rights are written on the groups, a change made by hand in the Keycloak console on a team of an
organisation is not seen by Orgkeep. Change teams through Orgkeep only.

If it happens anyway, the realm owner can repair an organisation with
`POST /api/admin/organisations/{org}/realign`. It brings the teams of the organisation, and the groups above them, back
to what Orgkeep writes: roles and attributes added by hand are removed, those removed by hand are written again. Add
`?dryRun=true` to see the changes first without writing anything. Memberships are not touched, and a group created
under a team is only reported, never deleted. In the dashboard, the same is done with the **Realign teams** button of the
page of the organisation (see [The dashboard](../../guides/dashboard/#realigning-the-teams-of-an-organisation)).
:::
