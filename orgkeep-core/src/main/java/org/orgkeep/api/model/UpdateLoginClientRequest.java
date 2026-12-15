package org.orgkeep.api.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import java.util.List;

/**
 * Replaces the redirect URIs and web origins of the login client: these lists are required, an empty list removes them all.
 * defaultCatalogs is optional: absent, the default catalogs do not change; given, it replaces them (an empty list
 * leaves the client without default catalog, the applications then ask for scope=&lt;catalog&gt;).
 * lightweightTokens is optional too: absent, the mode does not change (see {@link LightweightTokens}). Turned on, every
 * API of the realm owner receives lightweight tokens at once: each must introspect first.
 * homeUrl is optional too, same convention as defaultCatalogs: absent (null), unchanged; empty string, removed;
 * a value, replaces it. It becomes the client's baseUrl, where Keycloak's "Back to Application" link points to on
 * its last page after an invitation (see members.md).
 * <p>
 * Keycloak accepts much more (a lone "*", any scheme), which would let an attacker receive the authorization code
 * on a site of their own. Only safe values are accepted here:
 * <ul>
 *   <li>https, or http on localhost / 127.0.0.1 only (development);</li>
 *   <li>no user info ("user@host"), which can disguise the real host;</li>
 *   <li>a wildcard only as the last path segment ("https://app.example.com/*"): "https://app.example.com*" would also
 *       match "https://app.example.com.evil.com";</li>
 *   <li>or a private-use scheme of a native app in reverse domain notation (RFC 8252), lowercase with at least one
 *       dot ("com.example.app:/callback", "com.example.app://callback"): a single-label scheme ("javascript:",
 *       "data:", "myapp:") never passes. Safe because the login client is public with PKCE S256: an app that
 *       registers the same scheme gets the code but cannot redeem it without the verifier.</li>
 * </ul>
 * postLogoutRedirectUris follow the same rules, and also accept "+" (Keycloak: the same URIs as the redirect URIs),
 * which must then be the only element of the list. redirectUris never accept "+".
 * <p>
 * homeUrl never enters an OAuth flow (no redirect_uri is sent), but is validated the same way (https or local http,
 * no user info), without wildcard, query or fragment: it only ever becomes the href of a link.
 */
public record UpdateLoginClientRequest(
    @NotNull
    List<@NotNull @Pattern(regexp = LOGIN_REDIRECT_URI, message = LOGIN_REDIRECT_URI_MESSAGE) String> redirectUris,
    @NotNull
    List<@NotNull @Pattern(regexp = POST_LOGOUT_REDIRECT_URI, message = POST_LOGOUT_REDIRECT_URI_MESSAGE) String> postLogoutRedirectUris,
    @NotNull
    List<@NotNull @Pattern(regexp = WEB_ORIGIN, message = WEB_ORIGIN_MESSAGE) String> webOrigins,
    List<@NotBlank String> defaultCatalogs,
    Boolean lightweightTokens,
    @Pattern(regexp = HOME_URL, message = HOME_URL_MESSAGE) String homeUrl){

    /** Without defaultCatalogs, lightweightTokens nor homeUrl: none of them change. */
    public UpdateLoginClientRequest(List<String> redirectUris, List<String> postLogoutRedirectUris, List<String> webOrigins) {
        this(redirectUris, postLogoutRedirectUris, webOrigins, null, null, null);
    }

    /** Without lightweightTokens nor homeUrl: neither changes. */
    public UpdateLoginClientRequest(List<String> redirectUris, List<String> postLogoutRedirectUris, List<String> webOrigins,
                                    List<String> defaultCatalogs) {
        this(redirectUris, postLogoutRedirectUris, webOrigins, defaultCatalogs, null, null);
    }

    /** Without homeUrl: it does not change. */
    public UpdateLoginClientRequest(List<String> redirectUris, List<String> postLogoutRedirectUris, List<String> webOrigins,
                                    List<String> defaultCatalogs, Boolean lightweightTokens) {
        this(redirectUris, postLogoutRedirectUris, webOrigins, defaultCatalogs, lightweightTokens, null);
    }

    /**
     * Bean Validation reads this "is" method like a property (reported as postLogoutRedirectUrisPlusAlone): "+" (Keycloak:
     * the same URIs as the redirect URIs) must be the only element of postLogoutRedirectUris, mixed with other values
     * its meaning would be ambiguous. Hidden from JSON and from the OpenAPI schema.
     */
    @JsonIgnore
    @Schema(hidden = true)
    @AssertTrue(message = "\"+\" must be alone in postLogoutRedirectUris")
    public boolean isPostLogoutRedirectUrisPlusAlone() {
        return postLogoutRedirectUris == null || postLogoutRedirectUris.size() == 1
                || !postLogoutRedirectUris.contains("+");
    }

    /** Whitespace, control characters (ASCII and C1) and Unicode separators: never part of a URI. */
    private static final String BLANK = "\\s\\p{Cc}\\p{Z}";

    /** Scheme and host (and port): https anywhere, http on the local machine only. */
    public static final String ORIGIN = "(https://[^/?#@*" + BLANK + ":]++|http://(localhost|127\\.0\\.0\\.1))(:\\d{1,5}+)?+";

    /**
     * An origin, then an optional path without wildcard, or a path ending with "/*". Written as a path, then a
     * wildcard allowed only if the path so far ends with "/" (lookbehind): no alternatives overlapping on the same
     * characters, so no backtracking.
     */
    static final String REDIRECT_URI = ORIGIN + "(?:/[^*" + BLANK + "]*+(?:(?<=/)\\*)?)?+";
    static final String REDIRECT_URI_MESSAGE =
            "https URL (http on localhost only), a wildcard is only allowed as the last path segment (/*)";

    /**
     * A private-use URI scheme in reverse domain notation (RFC 8252, 7.1): lowercase, starts with a letter, at least
     * one dot, labels of [a-z0-9-], no empty label.
     * <p>
     * Written without a repeated group, i.e. not "[a-z][a-z0-9-]*(\\.[a-z0-9-]+)+": Java's regex engine recurses once
     * per iteration of a group, so a very long scheme would overflow the stack (Sonar S5998). Instead: the first
     * label, a negative lookahead refusing ".." anywhere in the rest, the first dot, then dots and label characters
     * ending with a label character (no trailing dot). The lookahead stops at the first character outside
     * [a-z0-9.-], so it never goes past the ':' that follows the scheme.
     */
    static final String PRIVATE_USE_SCHEME = "[a-z][a-z0-9-]*+(?![a-z0-9.-]*\\.\\.)\\.[a-z0-9.-]*+(?<=[a-z0-9-])";

    /** A path without wildcard, or ending with "/*". No user info ("@") nor fragment ("#"). */
    static final String PRIVATE_USE_PATH = "(?:/(?!/)[^*@#" + BLANK + "]*+(?:(?<=/)\\*)?)";

    /** "com.example.app:/callback" or "com.example.app://callback/...": a scheme, then ":/" or "://". */
    static final String PRIVATE_USE_REDIRECT_URI =
            PRIVATE_USE_SCHEME + ":(?://[^/?#@*" + BLANK + "]++" + PRIVATE_USE_PATH + "?+|" + PRIVATE_USE_PATH + ")";

    /** The redirect URIs of the login client: a web redirect URI, or one of a native app. */
    static final String LOGIN_REDIRECT_URI = "(" + REDIRECT_URI + ")|(" + PRIVATE_USE_REDIRECT_URI + ")";
    static final String LOGIN_REDIRECT_URI_MESSAGE =
            "https URL (http on localhost only) or app URI in reverse domain notation (com.example.app:/callback), "
                    + "a wildcard is only allowed as the last path segment (/*)";

    /** The post logout redirect URIs: a login redirect URI, or "+" alone (Keycloak: the same URIs as the redirect URIs). */
    static final String POST_LOGOUT_REDIRECT_URI = "\\+|" + LOGIN_REDIRECT_URI;
    static final String POST_LOGOUT_REDIRECT_URI_MESSAGE = LOGIN_REDIRECT_URI_MESSAGE + ", or + alone";

    /** An origin without path, or "+" (Keycloak: the origins of the redirect URIs). */
    static final String WEB_ORIGIN = "\\+|" + ORIGIN;
    static final String WEB_ORIGIN_MESSAGE = "https origin without path (http on localhost only), or +";

    /** Empty (removes the home URL), or an origin followed by an optional path, without wildcard, query or fragment. */
    static final String HOME_URL = "|" + ORIGIN + "(?:/[^*?#" + BLANK + "]*+)?+";
    static final String HOME_URL_MESSAGE =
            "empty string, or https URL (http on localhost only), without wildcard, query or fragment";
}
