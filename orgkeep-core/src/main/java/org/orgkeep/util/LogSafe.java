package org.orgkeep.util;

/**
 * Makes a value safe to write to a log line.
 * <p>
 * Names of organisations, emails, product names... come from requests. A value holding a line break could forge
 * log lines (log injection), so every request-controlled value is passed through {@link #of(Object)} before it goes
 * to a log call.
 */
public final class LogSafe {

    private LogSafe() {
    }

    /**
     * Returns the text of the value with every line break and other control character replaced by an underscore
     * (CR, LF, NEL, line and paragraph separators, tabs and the remaining ISO control characters).
     *
     * @param value the value to log, may be null
     * @return the sanitized text, or {@code "null"} for a null value
     */
    public static String of(Object value) {
        String text = String.valueOf(value);
        return text.replace('\r', '_').replace('\n', '_')
                .replaceAll("[\\p{Cc}\\u2028\\u2029]", "_");
    }
}
