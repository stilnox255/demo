package de.ingoschindler.demo.adapter.in.rest;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The download header carries a name the uploader chose, so every character that
 * could end the quoted string or split the header has a case here (RFC 6266,
 * RFC 8187).
 */
class AttachmentDispositionTest {

    @Test
    void plainAsciiNameAppearsUnchangedInBothParameters() {
        assertEquals("attachment; filename=\"notes.txt\"; filename*=UTF-8''notes.txt",
                AttachmentDisposition.of("notes.txt"));
    }

    @Test
    void nonAsciiAndQuotesAreEncodedExactlyAndReplacedInTheFallback() {
        assertEquals(
                "attachment; filename=\"Bericht f_r M_ller _Q4_.pdf\";"
                        + " filename*=UTF-8''Bericht%20f%C3%BCr%20M%C3%BCller%20%22Q4%22.pdf",
                AttachmentDisposition.of("Bericht für Müller \"Q4\".pdf"));
    }

    @Test
    void aBackslashCannotEscapeTheClosingQuote() {
        assertEquals("attachment; filename=\"a_\"; filename*=UTF-8''a%5C", AttachmentDisposition.of("a\\"));
    }

    @Test
    void crLfCannotSplitTheHeader() {
        String header = AttachmentDisposition.of("evil.txt\r\nSet-Cookie: x=1");

        assertFalse(header.contains("\r") || header.contains("\n"),
                "a line break in a header value starts a new header");
        assertEquals("attachment; filename=\"evil.txt__Set-Cookie: x=1\";"
                + " filename*=UTF-8''evil.txt%0D%0ASet-Cookie%3A%20x%3D1", header);
    }

    @Test
    void percentIsNotLeftForAClientToDecodeInTheFallback() {
        assertEquals("attachment; filename=\"100_.txt\"; filename*=UTF-8''100%25.txt",
                AttachmentDisposition.of("100%.txt"));
    }

    @Test
    void aMissingNameStillProducesAValidHeader() {
        assertEquals("attachment; filename=\"download\"; filename*=UTF-8''download", AttachmentDisposition.of(" "));
        assertEquals("attachment; filename=\"download\"; filename*=UTF-8''download", AttachmentDisposition.of(null));
    }
}
