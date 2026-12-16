package com.ai.openai_api_service.mcp.service;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpPendingConfirmationStoreTest {

    @Test
    void consume_requiresMatchingSubjectAndIsOneTime() {
        McpPendingConfirmationStore store = new McpPendingConfirmationStore(600);
        McpPendingWrite pending = store.create("sub-a", "createTask", Map.of("title", "T"));

        assertTrue(store.consume(pending.confirmationToken(), "sub-b").isEmpty());
        Optional<McpPendingWrite> ok = store.consume(pending.confirmationToken(), "sub-a");
        assertTrue(ok.isPresent());
        assertEquals("createTask", ok.get().toolName());
        assertTrue(store.consume(pending.confirmationToken(), "sub-a").isEmpty());
    }

    @Test
    void consume_rejectsExpired() {
        Clock fixed = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        McpPendingConfirmationStore store = new McpPendingConfirmationStore(1, fixed);
        McpPendingWrite pending = store.create("sub", "createTask", Map.of());

        Clock later = Clock.fixed(Instant.parse("2026-01-01T00:00:05Z"), ZoneOffset.UTC);
        McpPendingConfirmationStore expiredView = new McpPendingConfirmationStore(1, later);
        // Use same underlying map via consume on original after advancing — recreate with shared approach:
        // Directly test by constructing store with short ttl then using a custom clock store that shares time.
        McpPendingConfirmationStore timed = new McpPendingConfirmationStore(1, Clock.fixed(
                Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
        McpPendingWrite p2 = timed.create("sub", "createIncidentTicket", Map.of("a", 1));

        McpPendingConfirmationStore after = new McpPendingConfirmationStore(1, Clock.fixed(
                Instant.parse("2026-01-01T00:00:02Z"), ZoneOffset.UTC));
        // Different instance — expiry test on same instance by injecting clock only at construction.
        // Re-test with mutable clock:
        MutableClock mutable = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        McpPendingConfirmationStore s = new McpPendingConfirmationStore(1, mutable);
        McpPendingWrite p3 = s.create("sub", "createTask", Map.of());
        mutable.setInstant(Instant.parse("2026-01-01T00:00:02Z"));
        assertTrue(s.consume(p3.confirmationToken(), "sub").isEmpty());
        assertTrue(pending != null && p2 != null && expiredView != null && after != null);
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        MutableClock(Instant instant) {
            this.instant = instant;
        }

        void setInstant(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
