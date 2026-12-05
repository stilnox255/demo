package de.ingoschindler.demo.adapter.in.rest;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

/**
 * {@code Content-Disposition: attachment} for a user-supplied file name, per RFC 6266.
 *
 * <p>The name comes from an upload, so it can contain anything: a quote ends the
 * quoted string early, CR/LF splits the header, and non-ASCII is not allowed in a
 * plain {@code filename} at all. The header therefore carries the name twice. A
 * {@code filename*} parameter in the RFC 8187 encoding holds the exact name, UTF-8
 * percent-encoded, and every current browser prefers it. A {@code filename} fallback
 * holds an ASCII-only copy for clients that do not understand {@code filename*}.</p>
 *
 * <p>Hand-written because nothing on the classpath builds this header: JAX-RS, Quarkus
 * REST and Vert.x leave it to the application, and {@link java.net.URLEncoder} does
 * form encoding (space as {@code +}), which is a different format.</p>
 */
final class AttachmentDisposition {

    private static final String FALLBACK_NAME = "download";
    private static final char REPLACEMENT = '_';
    private static final HexFormat HEX = HexFormat.of().withUpperCase();

    private AttachmentDisposition() {
    }

    static String of(String fileName) {
        String name = fileName == null || fileName.isBlank() ? FALLBACK_NAME : fileName;
        return "attachment; filename=\"" + asciiFallback(name) + "\"; filename*=UTF-8''" + rfc8187(name);
    }

    /**
     * Printable ASCII only, with the characters that would break or confuse the quoted
     * string replaced: {@code "} and {@code \} (RFC 6266 appendix D advises against
     * relying on quoted-pair escapes) and {@code %} (some clients percent-decode the
     * plain parameter).
     */
    private static String asciiFallback(String name) {
        StringBuilder out = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean printableAscii = c >= 0x20 && c < 0x7f;
            out.append(printableAscii && c != '"' && c != '\\' && c != '%' ? c : REPLACEMENT);
        }
        return out.toString();
    }

    /** RFC 8187 {@code value-chars}: {@code attr-char} as is, every other UTF-8 byte as {@code %XX}. */
    private static String rfc8187(String name) {
        StringBuilder out = new StringBuilder();
        for (byte b : name.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xff;
            if (isAttrChar(c)) {
                out.append((char) c);
            } else {
                out.append('%').append(HEX.toHexDigits(b));
            }
        }
        return out.toString();
    }

    private static boolean isAttrChar(int c) {
        return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || "!#$&+-.^_`|~".indexOf(c) >= 0;
    }
}
