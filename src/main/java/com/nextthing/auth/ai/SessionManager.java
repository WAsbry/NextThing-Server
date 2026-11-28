package com.nextthing.auth.ai;

import com.google.adk.runner.Runner;
import com.google.adk.sessions.BaseSessionService;
import com.google.adk.sessions.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * Owns the mapping between a user-scoped logical session and the backing ADK session.
 */
@Component
public class SessionManager {

    static final String DEFAULT_CLIENT_SESSION_ID = "default";
    static final int MAX_ACTIVE_SESSIONS_PER_USER = 16;
    private static final int MAX_CLIENT_SESSION_ID_CHARS = 64;
    private static final Pattern CLIENT_SESSION_ID_PATTERN =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}");

    private static final Logger log = LoggerFactory.getLogger(SessionManager.class);

    private final BaseSessionService sessionService;
    private final String appName;
    private final AiProperties props;
    private final LongSupplier nowMillis;
    private final ConcurrentHashMap<SessionKey, SessionSlot> activeSessions = new ConcurrentHashMap<>();

    @Autowired
    public SessionManager(@Qualifier("runner") Runner runner, AiProperties props) {
        this(runner.sessionService(), runner.appName(), props, System::currentTimeMillis);
    }

    SessionManager(
            BaseSessionService sessionService,
            String appName,
            AiProperties props,
            LongSupplier nowMillis
    ) {
        this.sessionService = sessionService;
        this.appName = appName;
        this.props = props;
        this.nowMillis = nowMillis;
    }

    /**
     * Acquires exclusive access to one logical conversation for the full Agent turn.
     */
    public SessionLease acquireSession(long userId, String requestedClientSessionId) {
        String clientSessionId = normalizeClientSessionId(requestedClientSessionId);
        SessionKey key = new SessionKey(userId, clientSessionId);
        cleanupExpired();

        while (true) {
            SessionSlot slot = getOrCreateSlot(key);
            slot.lock.lock();

            if (activeSessions.get(key) != slot) {
                slot.lock.unlock();
                continue;
            }

            try {
                Session session = getOrCreateBackedSession(key, slot);
                slot.lastAccessTime = nowMillis.getAsLong();
                return new SessionLease(this, key, slot, session);
            } catch (RuntimeException e) {
                if (slot.sessionId == null) {
                    activeSessions.remove(key, slot);
                }
                slot.lock.unlock();
                throw e;
            }
        }
    }

    public Session resetSession(long userId) {
        return resetSession(userId, null);
    }

    public Session resetSession(long userId, String requestedClientSessionId) {
        String clientSessionId = normalizeClientSessionId(requestedClientSessionId);
        SessionKey key = new SessionKey(userId, clientSessionId);
        cleanupExpired();

        while (true) {
            SessionSlot slot = getOrCreateSlot(key);
            slot.lock.lock();
            if (activeSessions.get(key) != slot) {
                slot.lock.unlock();
                continue;
            }

            try {
                deleteBackedSession(key, slot);
                Session replacement = createBackedSession(key, slot);
                slot.lastAccessTime = nowMillis.getAsLong();
                return replacement;
            } finally {
                slot.lock.unlock();
            }
        }
    }

    public void deleteSession(long userId, String requestedClientSessionId) {
        String clientSessionId = normalizeClientSessionId(requestedClientSessionId);
        SessionKey key = new SessionKey(userId, clientSessionId);
        SessionSlot slot = activeSessions.get(key);
        if (slot == null) return;
        slot.lock.lock();
        try {
            if (activeSessions.get(key) != slot) return;
            deleteBackedSession(key, slot);
            activeSessions.remove(key, slot);
        } finally {
            slot.lock.unlock();
        }
    }

    static String normalizeClientSessionId(String requestedClientSessionId) {
        if (requestedClientSessionId == null) {
            return DEFAULT_CLIENT_SESSION_ID;
        }
        if (requestedClientSessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId must not be blank");
        }
        if (requestedClientSessionId.length() > MAX_CLIENT_SESSION_ID_CHARS
                || !CLIENT_SESSION_ID_PATTERN.matcher(requestedClientSessionId).matches()) {
            throw new IllegalArgumentException(
                    "sessionId must be 1-64 ASCII letters, digits, '.', '_', ':' or '-'"
            );
        }
        return requestedClientSessionId;
    }

    @Scheduled(fixedDelayString = "${ai.agent.session-cleanup-interval-ms:60000}")
    public void cleanupExpired() {
        long timeoutMillis = Math.max(1L, props.getAgent().getSessionTimeoutMinutes()) * 60_000L;
        long now = nowMillis.getAsLong();

        for (var entry : activeSessions.entrySet()) {
            SessionKey key = entry.getKey();
            SessionSlot slot = entry.getValue();
            if (now - slot.lastAccessTime <= timeoutMillis || !slot.lock.tryLock()) {
                continue;
            }

            try {
                if (activeSessions.get(key) != slot
                        || now - slot.lastAccessTime <= timeoutMillis) {
                    continue;
                }
                activeSessions.remove(key, slot);
                log.debug("Evicted idle AI session lease for userId={}, clientSessionId={}",
                        key.userId(), key.clientSessionId());
            } catch (RuntimeException e) {
                log.warn("Failed to delete expired AI session for userId={}, clientSessionId={}",
                        key.userId(), key.clientSessionId(), e);
            } finally {
                slot.lock.unlock();
            }
        }
    }

    int activeSessionCount(long userId) {
        return (int) activeSessions.keySet().stream()
                .filter(key -> key.userId() == userId)
                .count();
    }

    private SessionSlot getOrCreateSlot(SessionKey key) {
        SessionSlot existing = activeSessions.get(key);
        if (existing != null) {
            return existing;
        }

        synchronized (activeSessions) {
            existing = activeSessions.get(key);
            if (existing != null) {
                return existing;
            }
            if (activeSessionCount(key.userId()) >= MAX_ACTIVE_SESSIONS_PER_USER) {
                throw new SessionLimitExceededException(
                        "Too many active AI sessions for this user"
                );
            }
            SessionSlot created = new SessionSlot(nowMillis.getAsLong());
            activeSessions.put(key, created);
            return created;
        }
    }

    private Session getOrCreateBackedSession(SessionKey key, SessionSlot slot) {
        if (slot.sessionId != null) {
            Session existing = sessionService.getSession(
                            appName,
                            String.valueOf(key.userId()),
                            slot.sessionId,
                            Optional.empty()
                    )
                    .blockingGet();
            if (existing != null) {
                return existing;
            }
            slot.sessionId = null;
        }
        return createBackedSession(key, slot);
    }

    private Session createBackedSession(SessionKey key, SessionSlot slot) {
        String persistentSessionId = key.clientSessionId();
        Session session = sessionService.getSession(
                        appName,
                        String.valueOf(key.userId()),
                        persistentSessionId,
                        Optional.empty()
                )
                .switchIfEmpty(sessionService.createSession(
                        appName,
                        String.valueOf(key.userId()),
                        null,
                        persistentSessionId
                ))
                .blockingGet();
        slot.sessionId = session.id();
        log.debug("Created AI session for userId={}, clientSessionId={}, sessionId={}",
                key.userId(), key.clientSessionId(), session.id());
        return session;
    }

    private void deleteBackedSession(SessionKey key, SessionSlot slot) {
        String persistentSessionId = slot.sessionId != null
                ? slot.sessionId
                : key.clientSessionId();
        sessionService.deleteSession(
                        appName,
                        String.valueOf(key.userId()),
                        persistentSessionId
                )
                .blockingAwait();
        slot.sessionId = null;
    }

    private record SessionKey(long userId, String clientSessionId) {
    }

    private static final class SessionSlot {
        private final ReentrantLock lock = new ReentrantLock(true);
        private volatile String sessionId;
        private volatile long lastAccessTime;

        private SessionSlot(long lastAccessTime) {
            this.lastAccessTime = lastAccessTime;
        }
    }

    public static final class SessionLease implements AutoCloseable {
        private final SessionManager owner;
        private final SessionKey key;
        private final SessionSlot slot;
        private final Session session;
        private boolean closed;

        private SessionLease(
                SessionManager owner,
                SessionKey key,
                SessionSlot slot,
                Session session
        ) {
            this.owner = owner;
            this.key = key;
            this.slot = slot;
            this.session = session;
        }

        public Session session() {
            return session;
        }

        public String clientSessionId() {
            return key.clientSessionId();
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            slot.lastAccessTime = owner.nowMillis.getAsLong();
            slot.lock.unlock();
        }
    }

    public static final class SessionLimitExceededException extends RuntimeException {
        SessionLimitExceededException(String message) {
            super(message);
        }
    }
}
