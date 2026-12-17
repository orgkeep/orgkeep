---
title: Two-factor authentication
description: How an organisation requires a second factor of its members, who can lift it, what a member sees, and what Orgkeep assumes about your identity providers.
sidebar:
  order: 10
---

An organisation can require a **second factor** (an authenticator app, TOTP) of all its members. This is a classic
demand of a B2B customer to its provider: "all our employees must use two-factor authentication".

## Who decides

- The **org admins** of an organisation turn the requirement on or off for their organisation.
- The **realm owner** can do the same, and can also **impose** it. An imposed requirement cannot be lifted by the org
  admins. The realm owner can impose it on one organisation, or on **all organisations** at once: present ones, and
  those created later. While "all organisations" is on, the imposition of a single organisation cannot be lifted
  either. Turning it off lifts every imposition, including the ones set organisation by organisation before; the
  requirements set by org admins stay.

Turning a requirement on **ends the sessions** of all the members of the organisation (all organisations, for the
realm-wide setting): their refresh tokens stop working, and their next login goes through the requirement. Repeating
the call ends the sessions again.

## The realm owner

The requirements above are about the members of the organisations. The **realm owner** account is not covered by them,
and Orgkeep does not require a second factor of it by default: it would get in the way of anyone trying Orgkeep. It is
still **recommended** in production, since this account can do a lot in Keycloak. To turn it on, add the required
action "Configure OTP" to the user in the Keycloak console. When the deployment looks like production
(`ORGKEEP_DASHBOARD_URL` is an `https` origin, demo mode off) and the realm owner has no authenticator and no
enrolment pending, Orgkeep logs a warning at each startup of an existing realm (the very first start, which
creates the realm, does not check). The warning cannot be silenced: the fix is to turn the
second factor on.

## What a member sees

- A member who has no second factor yet is sent to **Keycloak's own enrolment page** (under the login theme of your
  realm) right after the password, the first time they log in once the requirement is on. Members added later are sent
  there too.
- A member who has one is asked for a code at each login, once.
- A member whose organisation does not require it, but who set one up on their own, is still asked for a code.
- Service accounts never go through this: they do not log in with a browser.
- The realm owner, who belongs to no organisation, is never forced.

If a member loses their phone, an org admin (or the realm owner) **resets** their second factor: the authenticator is
removed and the member's sessions end. Nobody can reset their own, and an org admin cannot reset an owner of the
organisation (the realm owner can). A member whose organisation requires a second factor enrols a new one at the next
login. The member list shows who has a second factor.

## What Orgkeep owns

- **The browser flow of the realm.** Orgkeep creates the flow `browser-org-otp` when it creates the realm and binds it
  as the realm's browser flow, for every client (the account console included). It reads two realm roles, `otp-required`
  and `otp-enforced`, mapped on the root group of the organisation. Do not rebind another browser flow in the Keycloak
  console: the requirement would silently stop working, and Orgkeep refuses to turn a requirement on in a realm whose
  flow was changed (`500`, with the reason). A realm created before this feature has no such flow and is not caught up.
- **TOTP only.** Passkeys / WebAuthn and recovery codes are not supported yet. A realm whose one-time password policy
  is HOTP can still enrol on Keycloak's page, but not through the [enrolment API](../../reference/two-factor-enrolment/).

## Identity providers

Members who log in through an **identity provider linked to their organisation** (single sign-on with the customer's
own directory) are **trusted**: Orgkeep adds no one-time password step after a brokered login. The second factor of
such a member is the one their own identity provider enforces. This is an assumption of Orgkeep, not something it
checks: if you need a second factor on top of an identity provider, configure it on the provider or in Keycloak.
