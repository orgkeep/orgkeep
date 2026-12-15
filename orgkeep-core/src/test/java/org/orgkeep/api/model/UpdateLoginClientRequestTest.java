package org.orgkeep.api.model;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.orgkeep.api.model.UpdateLoginClientRequest.LOGIN_REDIRECT_URI;
import static org.orgkeep.api.model.UpdateLoginClientRequest.HOME_URL;
import static org.orgkeep.api.model.UpdateLoginClientRequest.REDIRECT_URI;
import static org.orgkeep.api.model.UpdateLoginClientRequest.POST_LOGOUT_REDIRECT_URI;
import static org.orgkeep.api.model.UpdateLoginClientRequest.WEB_ORIGIN;

/**
 * The redirect URI rule of the login client, checked on the patterns alone: many edge cases, no need to start
 * Quarkus or Keycloak. The resource tests check that the rule is wired on the right fields.
 */
class UpdateLoginClientRequestTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "com.example.app:/callback",
            "com.example.app:/oauth2redirect/example-provider",
            "com.example.app://callback",
            "com.example.app://callback/path?x=1",
            "com.example.app:/",
            "com.example.app:/*",
            "com.example.app://callback/*",
            "com.example.my-app:/callback", "com.ex-ample.app:/callback", "a.b:/cb", "a.b.c.d:/cb",
            "com.app:/cb..", "com.app://host/a..b",     // ".." after the scheme is fine: the lookahead stops at ':'
            "io.example2.app:/callback",
            // accepted before the app schemes
            "https://app.example.com/callback",
            "https://app.example.com/*",
            "https://app.example.com:8443/cb",
            "http://localhost:3000/callback",
            "http://127.0.0.1/cb",
            "https://app.example.com",
            // wildcard and path edge cases
            "https://app.example.com/a/b/*", "https://app.example.com//*", "https://app.example.com/a//b",
            "https://app.example.com/", "https://app.example.com:1/*", "http://localhost:3000/*",
            "http://127.0.0.1:80", "com.example.app://host", "com.example.app://host/*", "com.example.app:/a/b/*"})
    void accepted(String uri) {
        assertTrue(Pattern.matches(LOGIN_REDIRECT_URI, uri), uri);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "myapp://callback", "myapp:/callback",                              // no dot
            "javascript:alert(1)", "data:text/html,x", "file:///etc/passwd", "vbscript:msgbox(1)",
            "com.example.app:callback",                                         // opaque form
            "com.example.app:", "com.example.app",
            "Com.Example.App:/callback",                                        // uppercase
            "com..example:/cb", "com.example.:/cb", ".com.example:/cb", "1com.example:/cb",
            "com..app:/cb", "com.:/cb", "com.app.:/cb", "com.app..:/cb", "a..b:/cb", "a.b..:/cb", "-a.b:/cb",
            "com.example.app*:/cb", "com.example.app:*", "com.example.app:/cb*", "com.example.app://cb*",
            "com.example.app://user@host/cb", "com.example.app:/cb@evil",
            "com.example.app:/cb#frag",
            "com.example.app:/call back",
            "com.example.app://*", "com.example.app://", "com.example.app:///cb",  // empty authority
            "com.example.app:/cb\u0000", "com.example.app:/c\u0085b",            // control characters
            "com.example.app:/c\u00a0b", "com.example.app:/c\u2003b",            // Unicode separators
            "com.example.app://host/c\u2028b",
            "https://app.example.com/c\u0000b", "https://app.example.com/c\u0085b",
            "https://app.example.com/c\u00a0b", "https://app.example.com/c\u2003b",
            "https://app.exa\u00a0mple.com/cb",
            // refused before the app schemes
            "*", "/*", "http://app.example.com/callback", "http://localhost.evil.com/callback",
            "https://app.example.com*", "https://app.example.com/cb*", "https://app.example.com@evil.com/cb",
            "https://app.example.com/a*", "https://app.example.com/*/b", "https://app.example.com/**",
            "https://app.example.com:123456/cb", "https://app.example.com:/cb", "http://localhost:/cb",
            "https://user:pw@app.example.com/cb", "https://app.example.com/a/*/", "https://app.example.com/a/b*",
            "com.example.app://host/a*", "com.example.app://host//cb", "com.example.app://host/**"})
    void refused(String uri) {
        assertFalse(Pattern.matches(LOGIN_REDIRECT_URI, uri), uri);
    }

    // No repeated group in the scheme pattern: a very long scheme must not overflow the stack
    @Test
    void veryLongSchemeDoesNotOverflowTheStack() {
        String scheme = "a.".repeat(100_000) + "a";
        assertTrue(Pattern.matches(LOGIN_REDIRECT_URI, scheme + ":/cb"));
        assertFalse(Pattern.matches(LOGIN_REDIRECT_URI, scheme + "..a:/cb"));
        assertFalse(Pattern.matches(LOGIN_REDIRECT_URI, scheme + ".:/cb"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u0000", "\u0085", "\u00a0", "\u2003"})
    void webOriginsAndHomeUrlRefuseBlankCharacters(String blank) {
        assertFalse(Pattern.matches(WEB_ORIGIN, "https://app.example.com" + blank));
        assertFalse(Pattern.matches(WEB_ORIGIN, "https://app" + blank + ".example.com"));
        assertFalse(Pattern.matches(HOME_URL, "https://app.example.com/a" + blank + "b"));
    }

    // orgkeep-api keeps the web rule
    @Test
    void webRuleRefusesAppSchemes() {
        assertFalse(Pattern.matches(REDIRECT_URI, "com.example.app:/callback"));
        assertFalse(Pattern.matches(REDIRECT_URI, "com.example.app://callback"));
    }

    // "+" (Keycloak: the same URIs as the redirect URIs) is only for the post logout redirect URIs
    @Test
    void plusIsOnlyAcceptedAsPostLogoutRedirectUri() {
        assertTrue(Pattern.matches(POST_LOGOUT_REDIRECT_URI, "+"));
        assertTrue(Pattern.matches(POST_LOGOUT_REDIRECT_URI, "https://app.example.com/"));
        assertFalse(Pattern.matches(POST_LOGOUT_REDIRECT_URI, "++"));
        assertFalse(Pattern.matches(POST_LOGOUT_REDIRECT_URI, "+https://app.example.com/"));
        assertFalse(Pattern.matches(LOGIN_REDIRECT_URI, "+"));
    }

    @Test
    void plusMustBeAloneInPostLogoutRedirectUris() {
        assertTrue(violations(List.of(), List.of("+")).isEmpty());
        assertTrue(violations(List.of(), List.of("https://a.example.com/", "https://b.example.com/")).isEmpty());
        assertFalse(violations(List.of(), List.of("+", "https://a.example.com/")).isEmpty());
        assertFalse(violations(List.of(), List.of("https://a.example.com/", "+")).isEmpty());
        assertFalse(violations(List.of(), List.of("+", "+")).isEmpty());
    }

    @Test
    void plusIsRefusedInRedirectUris() {
        assertFalse(violations(List.of("+"), List.of()).isEmpty());
    }

    private static Set<?> violations(List<String> redirectUris, List<String> postLogoutRedirectUris) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            return validator.validate(new UpdateLoginClientRequest(redirectUris, postLogoutRedirectUris, List.of()));
        }
    }
}
