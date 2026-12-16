package com.ai.openai_api_service.mcp.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory pending write confirmations (single-instance POC).
 * Not shared across replicas — document for multi-node deployments.
 */
@Service
public class McpPendingConfirmationStore {

    private static final Logger log = LoggerFactory.getLogger(McpPendingConfirmationStore.class);

    private final long ttlSeconds;
    private final Clock clock;
    private final ConcurrentHashMap<String, McpPendingWrite> byToken = new ConcurrentHashMap<>();

    @Autowired
    public McpPendingConfirmationStore(
            @Value("${mcp.confirmation.ttl-seconds:600}") long ttlSeconds
    ) {
        this(ttlSeconds, Clock.systemUTC());
    }

    /** Test-visible constructor with injectable clock. */
    McpPendingConfirmationStore(long ttlSeconds, Clock clock) {
        this.ttlSeconds = ttlSeconds > 0 ? ttlSeconds : 600;
        this.clock = clock;
    }

    public McpPendingWrite create(String subject, String toolName, Map<String, Object> arguments) {
        String token = UUID.randomUUID().toString();
        Instant expiresAt = clock.instant().plusSeconds(ttlSeconds);
        Map<String, Object> argsCopy = new LinkedHashMap<>();
        if (arguments != null) {
            for (Map.Entry<String, Object> e : arguments.entrySet()) {
                if (e.getKey() != null) {
                    argsCopy.put(e.getKey(), e.getValue());
                }
            }
        }
        McpPendingWrite pending = new McpPendingWrite(
                token,
                subject,
                toolName,
                Collections.unmodifiableMap(argsCopy),
                expiresAt,
                false
        );
        byToken.put(token, pending);
        log.info(
                "MCP pending write created tool={} subjectPresent={} ttlSeconds={}",
                toolName,
                subject != null && !subject.isBlank(),
                ttlSeconds
        );
        return pending;
    }

    /**
     * Consumes a one-time token for the given subject. Returns empty on mismatch/expiry/reuse.
     */
    public Optional<McpPendingWrite> consume(String confirmationToken, String subject) {
        if (confirmationToken == null || confirmationToken.isBlank()) {
            return Optional.empty();
        }
        McpPendingWrite pending = byToken.get(confirmationToken);
        if (pending == null) {
            return Optional.empty();
        }
        if (pending.used()) {
            byToken.remove(confirmationToken, pending);
            return Optional.empty();
        }
        if (pending.expiresAt().isBefore(clock.instant())) {
            byToken.remove(confirmationToken, pending);
            log.info("MCP pending write expired tool={}", pending.toolName());
            return Optional.empty();
        }
        if (subject == null || subject.isBlank() || !subject.equals(pending.subject())) {
            return Optional.empty();
        }
        McpPendingWrite used = pending.markUsed();
        if (!byToken.replace(confirmationToken, pending, used)) {
            return Optional.empty();
        }
        byToken.remove(confirmationToken);
        return Optional.of(used);
    }

    Optional<McpPendingWrite> peek(String confirmationToken) {
        return Optional.ofNullable(byToken.get(confirmationToken));
    }

    int size() {
        return byToken.size();
    }
}
