package org.orgkeep.fixtures;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import org.eclipse.microprofile.config.ConfigProvider;
import org.keycloak.representations.idm.ClientRepresentation;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.UserRepresentation;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static io.restassured.RestAssured.given;

/**
 * Drives real browser-flow logins over HTTP against the Keycloak of the test realm, like a browser would: the login
 * client (code + PKCE), the pages' forms posted with a cookie jar. The pages are Keycloak's own, so what a test sees
 * is what a member sees. It knows the secret of the authenticator app of each user it enrolled, to answer the OTP
 * form later, as the app would.
 */
public class BrowserLogin {
    public static final String PASSWORD = "Password-42-test";
    private static final String REDIRECT_URI = "http://localhost/callback";
    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * What happened after the password.
     *
     * @param stage         NONE (no second factor step), ENROLLED (sent to the enrolment page and set up),
     *                      CHALLENGED (asked a code and gave it), or ERROR:... with the reason
     * @param location      the final redirect, holding the authorization code
     */
    public record Outcome(String stage, String location, String codeVerifier) {
    }

    private final String keycloakUrl = ConfigProvider.getConfig().getValue("quarkus.keycloak.admin-client.server-url", String.class);
    private final TestRealm realm;
    private final String clientId;
    private final Map<String, String> secrets = new HashMap<>();

    /** @param clientId the public login client of the realm (its clientId is the realm name) */
    public BrowserLogin(TestRealm realm, String clientId) {
        this.realm = realm;
        this.clientId = clientId;
    }

    /** The test redirect URI is not the one of a real client: loosens the redirect URIs of the login client. */
    public void allowRedirects() {
        var clients = realm.resource().clients();
        String uuid = clients.findByClientId(clientId).get(0).getId();
        ClientRepresentation client = clients.get(uuid).toRepresentation();
        client.setRedirectUris(List.of(REDIRECT_URI, "http://localhost/*"));
        clients.get(uuid).update(client);
    }

    /** A user who can log in with {@link #PASSWORD}, whose username is the email (what the login form asks). */
    public static UserRepresentation user(String email) {
        UserRepresentation user = new UserRepresentation();
        user.setUsername(email);
        user.setEmail(email);
        user.setEmailVerified(true);
        user.setFirstName(email.substring(0, email.indexOf('@')));
        user.setLastName("Test");
        user.setEnabled(true);
        CredentialRepresentation credential = new CredentialRepresentation();
        credential.setType(CredentialRepresentation.PASSWORD);
        credential.setValue(PASSWORD);
        credential.setTemporary(false);
        user.setCredentials(List.of(credential));
        return user;
    }

    /** The secret of the authenticator app set up for this user by an earlier ENROLLED login, if any. */
    public String secretOf(String username) {
        return secrets.get(username);
    }

    /** Declares that this user has an authenticator app with this secret (set up elsewhere). */
    public void knowSecret(String username, String secret) {
        secrets.put(username, secret);
    }

    public Outcome login(String username) throws Exception {
        String verifier = randomVerifier();
        Response usernameStep = given()
                .queryParam("response_type", "code")
                .queryParam("client_id", clientId)
                .queryParam("redirect_uri", REDIRECT_URI)
                .queryParam("scope", "openid")
                .queryParam("code_challenge", challenge(verifier))
                .queryParam("code_challenge_method", "S256")
                .get(keycloakUrl + "/realms/" + realm.name() + "/protocol/openid-connect/auth");
        Map<String, String> cookies = new HashMap<>(usernameStep.getCookies());
        if (usernameStep.statusCode() != 200) {
            return new Outcome("ERROR:auth-endpoint-" + usernameStep.statusCode(), null, verifier);
        }
        Response passwordStep = given().cookies(cookies).formParam("username", username)
                .post(formAction(usernameStep.asString(), "kc-form-login"));
        cookies.putAll(passwordStep.getCookies());
        String action;
        try {
            action = formAction(passwordStep.asString(), "kc-form-login");
        } catch (IllegalStateException e) {
            return new Outcome("ERROR:no-password-form-" + passwordStep.statusCode(), null, verifier);
        }
        Response afterPassword = given().cookies(cookies).formParam("username", username)
                .formParam("password", PASSWORD).post(action);
        cookies.putAll(afterPassword.getCookies());
        return afterPassword(afterPassword, cookies, username, verifier);
    }

    private Outcome afterPassword(Response response, Map<String, String> cookies, String username, String verifier) throws Exception {
        if (response.statusCode() == 302) {
            String location = response.getHeader("Location");
            if (location != null && location.contains("login-actions/required-action") && location.contains("CONFIGURE_TOTP")) {
                Response page = given().cookies(cookies).redirects().follow(false).get(location);
                cookies.putAll(page.getCookies());
                String html = page.asString();
                String secret = extract(html, "id=\"totpSecret\" name=\"totpSecret\" value=\"([^\"]*)\"");
                String action = formAction(html, "kc-totp-settings-form");
                secrets.put(username, secret);
                Response confirmed = submit(cookies, action, secret,
                        code -> given().cookies(cookies).formParam("totp", code).formParam("totpSecret", secret)
                                .formParam("userLabel", "test"));
                if (confirmed.statusCode() == 302) {
                    return new Outcome("ENROLLED", confirmed.getHeader("Location"), verifier);
                }
                return new Outcome("ERROR:enrolment-failed", null, verifier);
            }
            return new Outcome("NONE", location, verifier);
        }
        if (response.statusCode() == 200 && response.asString().contains("kc-otp-login-form")) {
            String secret = secrets.get(username);
            if (secret == null) {
                return new Outcome("ERROR:challenged-without-a-known-secret", null, verifier);
            }
            Response confirmed = submit(cookies, formAction(response.asString(), "kc-otp-login-form"), secret,
                    code -> given().cookies(cookies).formParam("otp", code));
            if (confirmed.statusCode() == 302) {
                return new Outcome("CHALLENGED", confirmed.getHeader("Location"), verifier);
            }
            return new Outcome("ERROR:otp-refused", null, verifier);
        }
        return new Outcome("ERROR:unexpected-" + response.statusCode(), null, verifier);
    }

    /**
     * Posts the code of this step, and of the adjacent 30 second windows if Keycloak refuses it: a small clock
     * difference between this JVM and the Keycloak container is not what a test is about. A refusal comes back as a
     * 302 to a login-actions page (fetched again for a fresh form) or as a 200 with the form.
     */
    private Response submit(Map<String, String> cookies, String formAction, String secret,
                            Function<String, RequestSpecification> request) throws Exception {
        Response last = null;
        String action = formAction;
        for (int offset : new int[]{0, -1, 1, -2, 2}) {
            last = request.apply(totp(secret, offset)).post(action);
            cookies.putAll(last.getCookies());
            if (last.statusCode() == 302) {
                String location = last.getHeader("Location");
                if (location == null || !location.contains("/login-actions/")) {
                    return last;
                }
                Response reloaded = given().cookies(cookies).redirects().follow(false).get(location);
                cookies.putAll(reloaded.getCookies());
                String html = reloaded.asString();
                try {
                    action = formAction(html, html.contains("kc-totp-settings-form") ? "kc-totp-settings-form" : "kc-otp-login-form");
                } catch (IllegalStateException e) {
                    return reloaded;
                }
            }
        }
        return last;
    }

    /** The tokens of the code the login ended with (an ENROLLED, CHALLENGED or NONE outcome). */
    public JsonNode tokens(Outcome outcome) throws Exception {
        Map<String, String> form = new HashMap<>();
        form.put("grant_type", "authorization_code");
        form.put("client_id", clientId);
        form.put("code", extract(outcome.location(), "code=([^&]+)"));
        form.put("redirect_uri", REDIRECT_URI);
        form.put("code_verifier", outcome.codeVerifier());
        return JSON.readTree(post(form, null).body());
    }

    /** The answer of the token endpoint to a refresh token: 200 while the session lives. */
    public int refreshStatus(String refreshToken) throws Exception {
        Map<String, String> form = new HashMap<>();
        form.put("grant_type", "refresh_token");
        form.put("client_id", clientId);
        form.put("refresh_token", refreshToken);
        return post(form, null).statusCode();
    }

    public HttpResponse<String> clientCredentials(String serviceAccountClientId, String secret) throws Exception {
        String basic = Base64.getEncoder().encodeToString((serviceAccountClientId + ":" + secret).getBytes(StandardCharsets.UTF_8));
        return post(Map.of("grant_type", "client_credentials"), "Basic " + basic);
    }

    public static JsonNode claims(String jwt) throws Exception {
        return JSON.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
    }

    private HttpResponse<String> post(Map<String, String> form, String authorization) throws Exception {
        String body = form.entrySet().stream()
                .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(
                        keycloakUrl + "/realms/" + realm.name() + "/protocol/openid-connect/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private static String extract(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        if (!m.find()) {
            throw new IllegalStateException("Pattern not found: " + regex);
        }
        return m.group(1);
    }

    private static String formAction(String html, String formId) {
        Matcher tags = Pattern.compile("<form\\b[^>]*>").matcher(html);
        while (tags.find()) {
            String tag = tags.group();
            if (tag.contains("id=\"" + formId + "\"")) {
                Matcher action = Pattern.compile("action=\"([^\"]*)\"").matcher(tag);
                if (action.find()) {
                    return action.group(1).replace("&amp;", "&");
                }
            }
        }
        throw new IllegalStateException("No form '" + formId + "' in the page");
    }

    private static String randomVerifier() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String challenge(String verifier) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.UTF_8));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
    }

    /** RFC 6238, 30 s, 6 digits, SHA-1; Keycloak's secret string is the HMAC key as is (its UTF-8 bytes). */
    private static String totp(String secret, int stepOffset) throws Exception {
        long counter = System.currentTimeMillis() / 1000 / 30 + stepOffset;
        byte[] data = new byte[8];
        for (int i = 7; i >= 0; i--) {
            data[i] = (byte) (counter & 0xff);
            counter >>= 8;
        }
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        byte[] hash = mac.doFinal(data);
        int offset = hash[hash.length - 1] & 0xf;
        int binary = ((hash[offset] & 0x7f) << 24) | ((hash[offset + 1] & 0xff) << 16)
                | ((hash[offset + 2] & 0xff) << 8) | (hash[offset + 3] & 0xff);
        return String.format("%06d", binary % 1_000_000);
    }
}
