package org.orgkeep.components.organisation.suspension;

import org.junit.jupiter.api.Test;
import org.orgkeep.api.model.OrgMember;
import org.orgkeep.api.model.OrgRole;
import org.orgkeep.api.model.ServiceAccount;
import org.orgkeep.api.model.Suspension;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Plain JUnit: forCaller is a pure function of its records, no Keycloak involved.
 */
class SuspensionViewsTest {

    @Test
    void realmOwnerKeepsEverythingOfAMember() {
        Suspension suspension = new Suspension("reason", Instant.now(), "boss-id");
        OrgMember member = new OrgMember("u1", "bob", "bob@acme.test", "Bob", "Test", true, OrgRole.ORG_USER,
                false, suspension, "C-42", true);

        assertSame(member, SuspensionViews.forCaller(member, true));
    }

    @Test
    void nonRealmOwnerLosesSuspendedByAndAccountIdOfAMember() {
        Suspension suspension = new Suspension("reason", Instant.now(), "boss-id");
        OrgMember member = new OrgMember("u1", "bob", "bob@acme.test", "Bob", "Test", true, OrgRole.ORG_USER,
                false, suspension, "C-42", true);

        OrgMember seen = SuspensionViews.forCaller(member, false);

        assertEquals("reason", seen.suspension().reason());
        assertEquals(suspension.suspendedAt(), seen.suspension().suspendedAt());
        assertNull(seen.suspension().suspendedBy());
        assertNull(seen.accountId());
        assertEquals(true, seen.twoFactor());
    }

    @Test
    void nonRealmOwnerLosesTheAccountIdOfAMemberWithNoSuspension() {
        OrgMember member = new OrgMember("u1", "bob", "bob@acme.test", "Bob", "Test", true, OrgRole.ORG_USER,
                false, null, "C-42", true);

        OrgMember seen = SuspensionViews.forCaller(member, false);

        assertNull(seen.suspension());
        assertNull(seen.accountId());
    }

    @Test
    void realmOwnerKeepsEverythingOfAServiceAccount() {
        Suspension suspension = new Suspension("reason", Instant.now(), "boss-id");
        ServiceAccount serviceAccount = new ServiceAccount("batch", "org-acme.batch", "u1", null, true,
                List.of(), List.of(), suspension, "C-42");

        assertSame(serviceAccount, SuspensionViews.forCaller(serviceAccount, true));
    }

    @Test
    void nonRealmOwnerLosesSuspendedByAndAccountIdOfAServiceAccount() {
        Suspension suspension = new Suspension("reason", Instant.now(), "boss-id");
        ServiceAccount serviceAccount = new ServiceAccount("batch", "org-acme.batch", "u1", null, true,
                List.of(), List.of(), suspension, "C-42");

        ServiceAccount seen = SuspensionViews.forCaller(serviceAccount, false);

        assertEquals("reason", seen.suspension().reason());
        assertNull(seen.suspension().suspendedBy());
        assertNull(seen.accountId());
    }

    @Test
    void nonRealmOwnerLosesTheAccountIdOfAServiceAccountWithNoSuspension() {
        ServiceAccount serviceAccount = new ServiceAccount("batch", "org-acme.batch", "u1", null, true,
                List.of(), List.of(), null, "C-42");

        ServiceAccount seen = SuspensionViews.forCaller(serviceAccount, false);

        assertNull(seen.suspension());
        assertNull(seen.accountId());
    }
}
