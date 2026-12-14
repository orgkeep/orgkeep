---
title: Managing accounts
description: How the realm owner suspends accounts, limits the seats of an organisation, links its members to its own customers with attributes and account ids, and how an org admin unlocks a member.
sidebar:
  order: 9
---

The tools of the realm owner to manage the accounts of its customers, and one for the org admins. They are all in the
REST API; the dashboard has a screen for each, except the lockout. Who may call is said for each section: the realm owner
calls `/api/admin/...`, an org admin only reads or calls `/api/organisations/{org}/...` for its own organisation (any
other organisation gets `403`). The concepts behind are in [Organisations](../../concepts/organisations/).

![The members of an organisation, with the menu of each row](../images/organisation-members.png)

## Suspension

A **suspension** disables a member or a service account for a reason the customer cannot undo. Unlike disabling an
organisation or a member, it belongs to the account: it stays when the account leaves the organisation or joins another.

| Call | What |
|---|---|
| `PUT /api/admin/organisations/{org}/members/{userId}/suspension` | Suspend a member, with a body `{"reason": "..."}` (required, 500 characters at most) |
| `DELETE /api/admin/organisations/{org}/members/{userId}/suspension` | Lift it |
| `PUT` / `DELETE /api/admin/organisations/{org}/service-accounts/{sa}/suspension` | The same for a service account |

Realm owner only (`403` for anyone else). Suspending disables the account and ends its sessions. Owners can be suspended;
an account that manages the realm cannot (`409`). Suspending again only replaces the reason. Lifting is idempotent, and
enables the account again only if its organisation is enabled and nobody disabled it separately: otherwise it stays
disabled. A change in progress on the organisation answers `409` (try again later); an unknown organisation or account
`404`.

The org admins see the suspended accounts, with the date and the reason, and **cannot enable them** (`409`): they can
still disable them. In the dashboard, the menu of a row (the gear) has **Suspend**, **Edit reason** and **Lift
suspension**, and a suspended account shows the badge **Suspended by provider**.

## Seats

An organisation can have two limits: its **members** and its **service accounts**, counted apart. A member counts
whatever its state (enabled, disabled, suspended, invitation pending), owners included; only removing it frees a seat.
No limit is the default.

| Call | Who | What |
|---|---|---|
| `GET /api/organisations/{org}/seats` | the org admins of the organisation, the realm owner | `used` and `max` for `members` and for `serviceAccounts` (`max` is `null` without a limit) |
| `PUT /api/admin/organisations/{org}/seats` | the realm owner | Replaces both limits: `maxMembers` and `maxServiceAccounts`, a missing or `null` value removes the limit |

`0` freezes the organisation for that kind: nobody new. A negative number is `400`. **Lowering a limit never removes
anyone**: the additions are refused with `409` until the count is below the limit again. The dashboard shows `4 / 20` in
the **Seats** column of the list of organisations and in the **Seats** box of an organisation, where **Edit** opens the
limits.

## Attributes of an organisation

The realm owner can attach its own data to an organisation, to link it to its customer: a CRM id, a plan, a contract
reference. They are free key / value pairs, which only the realm owner reads and writes, unless it **exposes** a key.

| Call | What |
|---|---|
| `GET /api/admin/organisations/{org}/attributes` | The attributes, sorted by key, each with `exposed` |
| `PUT /api/admin/organisations/{org}/attributes/{key}` | Creates or replaces one, body `{"value": "..."}` |
| `DELETE /api/admin/organisations/{org}/attributes/{key}` | Removes one (idempotent) |
| `GET` / `PUT /api/admin/exposed-attributes` | The keys exposed in the tokens, for the whole realm (up to 10); `PUT` replaces the list |
| `GET /api/organisations/{org}/attributes` | The org admins read the **exposed** attributes of their organisation, never the others |

All `/api/admin/...` calls are for the realm owner only. A key is in snake_case (`customer_id`: lowercase letters, digits
and underscores, starting with a letter, 40 characters at most); a value has 1 to 255 characters, with no control
character and no double quote (`400` otherwise). An organisation has 20 attributes at most: the 21st is `409`, and so is a
change in progress or more than 10 exposed keys.

An exposed key appears as the claim `org.<key>` in the access token and the introspection of **every member and service
account** of an organisation that set it, owners included (see [The token](../../concepts/token/#attributes-of-the-organisation-and-account-id)):
your APIs get the customer reference without a call to Orgkeep. It is not in lightweight tokens. In the dashboard, the
keys are exposed on the **Configuration** page, **Tokens** tab (**Token attributes**), and the values are set on the
**Attributes** tab of an organisation. The list of organisations can be filtered by attribute: `attribute=key:value` in
the API (repeatable, all must match), **Attribute key** and **Attribute value** in the dashboard.

## Account ids

An **account id** links a member or a service account to the same person in your own system: a reference of your CRM or
your billing. The realm owner sets it, it is unique in the realm, and it comes out as the claim `account_id` of the
token, lightweight tokens included.

| Call | What |
|---|---|
| `PUT /api/admin/organisations/{org}/members/{userId}/account-id` | Sets or replaces it, body `{"accountId": "..."}` |
| `DELETE /api/admin/organisations/{org}/members/{userId}/account-id` | Removes it |
| `PUT` / `DELETE /api/admin/organisations/{org}/service-accounts/{sa}/account-id` | The same for a service account |
| `GET /api/admin/accounts/{accountId}` | Finds the holder: its `organisation`, `userId` and, for a service account, its name |

Realm owner only. A value has at most 255 characters, with no space, no `/`, no double quote and no
control character (`400`). A value already used is `409`, and the case is ignored: `crm-1` and `CRM-1` are the same
value, for the uniqueness and for the lookup. A lookup of an unknown id, or of a holder who left its organisation, is `404`: Orgkeep
clears the account id of an account that leaves its organisation. In the dashboard, the gear menu of a member has **Set
account id**, and **Find by account id** is on the list of organisations.

## Lockout after failed logins

After too many failed logins, Keycloak refuses the logins of a member for a while (see the settings
`ORGKEEP_LOGIN_BRUTE_FORCE_*` in the [configuration](../../reference/configuration/#login-security)). Org admins can see
it and lift it without waiting. This is **in the API only for now**, there is no screen yet.

| Call | What |
|---|---|
| `GET /api/organisations/{org}/members/{userId}/lockout` | `{"locked": true, "lastFailure": "..."}`: whether Keycloak refuses the member's logins now |
| `DELETE /api/organisations/{org}/members/{userId}/lockout` | Clears the failures, so that the member can try again at once (`204`, also when not locked; `409` while a change is in progress) |

For the org admins of the organisation and the realm owner. Unlocking only gives back the right to try a password: it
never enables a disabled or suspended account. The member can also unlock themselves with **Forgot password?** on the login
page. A service account, or a user of another organisation, is `404`.
