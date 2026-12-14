---
title: Two-factor enrolment API
description: "Enrol a member's authenticator app from your own backend, without a Keycloak page: start, show the QR code, confirm."
sidebar:
  order: 11
---

A member who is **not forced** to use a second factor can set up an authenticator app on your own site. Your backend
calls Orgkeep to get a secret and an `otpauth` URI, your site shows the QR code, and your backend confirms with the
code the app displays. This API is for the realm owner's own sites: the dashboard does not use it.

:::caution[Voluntary enrolment only]
The API refuses (`409`) a member whose organisation requires a second factor, enrolled or not: such a member enrols on
Keycloak's own page, at login (see [Two-factor authentication](../../concepts/two-factor/)). It also refuses a member
who already has an authenticator (reset it first), and a realm whose one-time password policy is not **TOTP**.
:::

## Who calls it

Your backend, with a token of the `orgkeep-api` client (it needs the `realm-owner` role). The member's token is not
used: take the member's **user id from the `sub` claim** of their token (it is present in lightweight tokens too) and
put it in the path. A lightweight token as the caller is refused (`401`).

## 1. Start

```
POST /api/admin/members/{userId}/two-factor/totp
```

No body, and nothing is written. Answer `200`:

```json
{
  "secret": "k3JfP9aQ2xLmZ0TgBv7e",
  "otpauthUri": "otpauth://totp/Acme%20Cloud:claire%40acme.test?secret=NMZUUZSQHFQVCMTYJRWVUMCUM5BHMN3F&digits=6&algorithm=SHA1&issuer=Acme%20Cloud&period=30",
  "algorithm": "SHA1",
  "digits": 6,
  "period": 30
}
```

Render `otpauthUri` as a QR code on your site. The issuer shown in the app is the display name of your realm. Keep the
`secret` (Orgkeep does not): you send it back with the code. It is the same secret that is in the QR code, so the user
sees it anyway; never log it.

## 2. Confirm

```
PUT /api/admin/members/{userId}/two-factor/totp
{ "secret": "k3JfP9aQ2xLmZ0TgBv7e", "code": "123456", "label": "My phone" }
```

`label` is optional (255 characters at most) and names the device in the member's account; it defaults to
`Authenticator`. Orgkeep checks the code first, and stores the credential only if it is right. Answers:

| Status | Meaning |
|---|---|
| `204` | Stored. The member is asked for a code at their next login. |
| `400` | The body is invalid (secret: 20 letters or digits, code: 6 to 8 digits), or the code is wrong (`invalid code`). |
| `401` | Not authenticated, or a lightweight token. |
| `403` | The caller is not the realm owner. |
| `404` | Unknown user, a service account, or a user who belongs to no organisation. |
| `409` | The organisation requires a second factor, the member already has an authenticator, the realm policy is not TOTP, or a change is in progress (try again). |

The same `409` and `404` apply to the start call. If the member enrols on Keycloak's page while your call is running,
Orgkeep keeps their authenticator and answers `409`.

## Resetting

To replace an authenticator, an org admin or the realm owner first resets it
(`DELETE /api/organisations/{org}/members/{userId}/two-factor`, which also ends the member's sessions).
