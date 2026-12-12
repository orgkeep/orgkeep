package org.orgkeep.fixtures;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds links in the HTML pages and emails of Keycloak, as the tests follow them. */
public final class HtmlLinks {
    // each href once, with a possessive quantifier: filtering on the content is done in Java, not in the regex
    private static final Pattern HREF = Pattern.compile("href=\"([^\"]++)\"");

    private HtmlLinks() {
    }

    /** The first href of the page that contains the fragment, as written in the page (HTML-escaped). */
    public static Optional<String> firstHrefContaining(String html, String fragment) {
        Matcher href = HREF.matcher(html);
        while (href.find()) {
            if (href.group(1).contains(fragment)) {
                return Optional.of(href.group(1));
            }
        }
        return Optional.empty();
    }
}
