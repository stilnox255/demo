package de.ingoschindler.demo.adapter.in.rest;

import de.ingoschindler.demo.adapter.in.rest.dto.DemoItemSummary;
import de.ingoschindler.demo.domain.DemoItemStatus;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * The summary {@code ETag} has to move exactly when the payload moves (ADR-41). A
 * validator that stays put for a changed payload answers 304 to a client that
 * needed the new body, and nothing in normal use shows it.
 */
class DemoItemSummariesCacheEtagTest {

    private static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Test
    void payloadsWithEqualHashCodesGetDifferentEtags() {
        List<DemoItemSummary> first = List.of(new DemoItemSummary(ID, "Aa", DemoItemStatus.DRAFT, false));
        List<DemoItemSummary> second = List.of(new DemoItemSummary(ID, "BB", DemoItemStatus.DRAFT, false));

        assertEquals(first.hashCode(), second.hashCode(),
                "precondition: \"Aa\" and \"BB\" share a String hash, so the two lists collide on hashCode()");
        assertNotEquals(DemoItemSummariesCache.etagOf(first), DemoItemSummariesCache.etagOf(second),
                "a hashCode collision must not become a false 304");
    }

    @Test
    void equalPayloadsGetEqualEtags() {
        List<DemoItemSummary> first = List.of(new DemoItemSummary(ID, "item", DemoItemStatus.DRAFT, true));
        List<DemoItemSummary> second = List.of(new DemoItemSummary(ID, "item", DemoItemStatus.DRAFT, true));

        assertEquals(DemoItemSummariesCache.etagOf(first), DemoItemSummariesCache.etagOf(second),
                "the validator depends on content only, so every instance computes the same one");
    }

    @Test
    void aNameCannotImitateAFieldBoundary() {
        UUID other = UUID.fromString("00000000-0000-0000-0000-000000000002");
        String status = DemoItemStatus.DRAFT.name();
        List<DemoItemSummary> one = List
                .of(new DemoItemSummary(ID, "a\n" + other + "|" + status + "|false|b", DemoItemStatus.DRAFT, false));
        List<DemoItemSummary> two = List.of(new DemoItemSummary(ID, "a", DemoItemStatus.DRAFT, false),
                new DemoItemSummary(other, "b", DemoItemStatus.DRAFT, false));

        assertNotEquals(DemoItemSummariesCache.etagOf(one), DemoItemSummariesCache.etagOf(two),
                "the name is length-prefixed, so one item cannot hash like two");
    }

    @Test
    void orderIsPartOfThePayload() {
        DemoItemSummary a = new DemoItemSummary(ID, "a", DemoItemStatus.DRAFT, false);
        DemoItemSummary b = new DemoItemSummary(UUID.randomUUID(), "b", DemoItemStatus.DRAFT, false);

        assertNotEquals(DemoItemSummariesCache.etagOf(List.of(a, b)), DemoItemSummariesCache.etagOf(List.of(b, a)),
                "the client renders the list in the order it receives it");
    }
}
