package org.orgkeep.components.organisation.twofactor;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.vertx.core.eventbus.EventBus;
import jakarta.enterprise.context.ApplicationScoped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.RealmRepresentation;
import org.orgkeep.api.TotpEnrolmentService;
import org.orgkeep.api.events.TwoFactorEnrolled;
import org.orgkeep.api.exceptions.InvalidRequestException;
import org.orgkeep.api.exceptions.OperationNotAllowedException;
import org.orgkeep.api.exceptions.UserNotFoundException;
import org.orgkeep.api.model.ConfirmTotpRequest;
import org.orgkeep.api.model.TotpEnrolment;
import org.orgkeep.api.model.TwoFactor;
import org.orgkeep.components.lock.HeldLocks;
import org.orgkeep.components.lock.LockMode;
import org.orgkeep.components.lock.LockRequest;
import org.orgkeep.components.lock.ResourceLocks;
import org.orgkeep.components.organisation.serviceaccount.ServiceAccounts;
import org.orgkeep.repository.keycloak.KeycloakOrgs;
import org.orgkeep.repository.keycloak.KeycloakRealms;
import org.orgkeep.repository.keycloak.KeycloakUsers;
import org.orgkeep.util.LogSafe;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Voluntary enrolment of a TOTP credential. Orgkeep keeps no state between start and confirm: the caller sends the
 * secret back (it is in the QR code the user sees anyway). The secret is never logged, stored or put in an event.
 * <p>
 * The credential is stored by embedding it in the user (KeycloakUsers.storeCredential); Keycloak neither refuses nor
 * replaces a second one, so "one TOTP per user" is kept here: a check under the USER lock, then a re-read after the
 * write to catch Keycloak's own enrolment page finishing in the window.
 */
@Slf4j
@ApplicationScoped
@RequiredArgsConstructor
public class TotpEnrolmentServiceImpl implements TotpEnrolmentService {
    static final String DEFAULT_LABEL = "Authenticator";
    private static final String PENDING_PREFIX = "pending-";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final KeycloakUsers users;
    private final KeycloakOrgs orgs;
    private final KeycloakRealms realms;
    private final ServiceAccounts serviceAccounts;
    private final ResourceLocks locks;
    private final Totp totp;
    private final EventBus eventBus;

    @Override
    public TotpEnrolment start(String realm, String userId) {
        RealmRepresentation realmRepresentation = realms.representation(realm);
        requireTotpPolicy(realmRepresentation);
        String username = requirePerson(realm, userId);
        requireVoluntary(realm, userId);
        requireNoAuthenticator(realm, userId);

        String secret = totp.newSecret();
        String issuer = hasText(realmRepresentation.getDisplayName())
                ? realmRepresentation.getDisplayName() : realmRepresentation.getRealm();
        int digits = realmRepresentation.getOtpPolicyDigits();
        int period = realmRepresentation.getOtpPolicyPeriod();
        String algorithm = shortAlgorithm(realmRepresentation.getOtpPolicyAlgorithm());
        return new TotpEnrolment(secret, otpauthUri(issuer, username, secret, algorithm, digits, period),
                algorithm, digits, period);
    }

    @Override
    public void confirm(String realm, String userId, ConfirmTotpRequest request, String callerId) {
        RealmRepresentation realmRepresentation = realms.representation(realm);
        requireTotpPolicy(realmRepresentation);
        requirePerson(realm, userId);
        requireVoluntary(realm, userId);

        try (HeldLocks ignored = locks.acquire(LockRequest.userById(realm, userId, LockMode.EXCLUSIVE))) {
            // what a concurrent change may have altered is read again
            requirePerson(realm, userId);
            requireVoluntary(realm, userId);
            requireNoAuthenticator(realm, userId);
            int digits = realmRepresentation.getOtpPolicyDigits();
            int period = realmRepresentation.getOtpPolicyPeriod();
            String macAlgorithm = realmRepresentation.getOtpPolicyAlgorithm();
            int window = realmRepresentation.getOtpPolicyLookAheadWindow() == null
                    ? 0 : realmRepresentation.getOtpPolicyLookAheadWindow();
            // the code is checked before anything is written
            if (!totp.matches(request.secret(), request.code(), macAlgorithm, digits, period, window)) {
                throw new InvalidRequestException("Invalid code");
            }

            String pendingLabel = PENDING_PREFIX + UUID.randomUUID();
            users.storeCredential(realm, userId, otpCredential(pendingLabel, request.secret(), macAlgorithm, digits, period));
            finishOrRollBack(realm, userId, pendingLabel,
                    hasText(request.label()) ? request.label() : DEFAULT_LABEL);
            eventBus.publish(TwoFactorEnrolled.ADDRESS, new TwoFactorEnrolled(realm, userId, callerId));
            log.info("Authenticator of user {} in realm '{}' enrolled", LogSafe.of(userId), LogSafe.of(realm));
        }
    }

    /**
     * Race guard. A second {@code otp} credential means Keycloak's own enrolment page finished while this call was
     * writing: the one just stored is deleted and the call is refused. Otherwise it gets its real label. A failure
     * before the rename leaves one credential labelled "pending-...": it works at login, a repeated confirm answers
     * 409 and a reset clears it.
     */
    private void finishOrRollBack(String realm, String userId, String pendingLabel, String label) {
        List<CredentialRepresentation> otps = users.credentials(realm, userId).stream()
                .filter(credential -> TwoFactor.OTP_CREDENTIAL.equals(credential.getType()))
                .toList();
        CredentialRepresentation ours = otps.stream()
                .filter(credential -> pendingLabel.equals(credential.getUserLabel()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "The authenticator of user %s was stored but cannot be found again".formatted(userId)));
        if (otps.size() > 1) {
            users.deleteCredential(realm, userId, ours.getId());
            throw new OperationNotAllowedException(ALREADY_SET_UP);
        }
        users.setCredentialLabel(realm, userId, ours.getId(), label);
    }

    private static final String ALREADY_SET_UP = "A second factor is already set up; reset it first";

    private void requireTotpPolicy(RealmRepresentation realm) {
        if (!"totp".equalsIgnoreCase(realm.getOtpPolicyType())) {
            throw new OperationNotAllowedException("The realm's one-time password policy is not time-based (TOTP)");
        }
    }

    /** @return the username of the user, who is a person member of an organisation */
    private String requirePerson(String realm, String userId) {
        var user = users.find(realm, userId).orElseThrow(() -> new UserNotFoundException(realm, userId));
        boolean person = orgs.organisationsOf(realm, userId).stream()
                .anyMatch(org -> !serviceAccounts.isServiceAccountUser(realm, org, userId));
        if (!person) {
            throw new UserNotFoundException(realm, userId);
        }
        return user.getUsername();
    }

    /** The effective roles follow the groups, their parents and the composites: otp-enforced counts too. */
    private void requireVoluntary(String realm, String userId) {
        if (users.effectiveRealmRoles(realm, userId).contains(TwoFactor.REQUIRED_ROLE)) {
            throw new OperationNotAllowedException(
                    "Your organisation requires a second factor: it is set up at login");
        }
    }

    private void requireNoAuthenticator(String realm, String userId) {
        boolean has = users.credentials(realm, userId).stream()
                .anyMatch(credential -> TwoFactor.OTP_CREDENTIAL.equals(credential.getType()));
        if (has) {
            throw new OperationNotAllowedException(ALREADY_SET_UP);
        }
    }

    static CredentialRepresentation otpCredential(String label, String secret, String macAlgorithm,
                                                          int digits, int period) {
        CredentialRepresentation credential = new CredentialRepresentation();
        credential.setType(TwoFactor.OTP_CREDENTIAL);
        credential.setUserLabel(label);
        try {
            credential.setSecretData(JSON.writeValueAsString(Map.of("value", secret)));
            credential.setCredentialData(JSON.writeValueAsString(Map.of(
                    "subType", "totp", "digits", digits, "counter", 0, "period", period, "algorithm", macAlgorithm)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        return credential;
    }

    /** HmacSHA256 to SHA256, the name an otpauth URI uses. */
    static String shortAlgorithm(String macAlgorithm) {
        return macAlgorithm.startsWith("Hmac") ? macAlgorithm.substring("Hmac".length()) : macAlgorithm;
    }

    /**
     * The URI of the QR code. The secret goes as the Base32 of its UTF-8 bytes (see Totp). Each part is
     * URL-encoded; the issuer is the realm's display name or name, never Orgkeep.
     */
    static String otpauthUri(String issuer, String account, String secret, String algorithm, int digits, int period) {
        return "otpauth://totp/" + encode(issuer) + ":" + encode(account)
                + "?secret=" + Totp.base32(secret)
                + "&digits=" + digits
                + "&algorithm=" + encode(algorithm)
                + "&issuer=" + encode(issuer)
                + "&period=" + period;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
