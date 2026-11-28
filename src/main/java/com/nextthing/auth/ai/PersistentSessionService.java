package com.nextthing.auth.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.google.adk.JsonBaseModel;
import com.google.adk.events.Event;
import com.google.adk.events.EventActions;
import com.google.adk.sessions.BaseSessionService;
import com.google.adk.sessions.GetSessionConfig;
import com.google.adk.sessions.ListEventsResponse;
import com.google.adk.sessions.ListSessionsResponse;
import com.google.adk.sessions.Session;
import com.google.adk.sessions.State;
import com.nextthing.auth.entity.AiSessionEventRecord;
import com.nextthing.auth.entity.AiSessionRecord;
import com.nextthing.auth.repository.AiSessionEventRecordRepository;
import com.nextthing.auth.repository.AiSessionRecordRepository;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Maybe;
import io.reactivex.rxjava3.core.Single;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * MySQL-backed ADK session and append-only event store.
 */
@Service
public class PersistentSessionService implements BaseSessionService {

    private static final TypeReference<Map<String, Object>> STATE_TYPE = new TypeReference<>() { };

    private final AiSessionRecordRepository sessionRepository;
    private final AiSessionEventRecordRepository eventRepository;
    private final int maxSessionEvents;

    public PersistentSessionService(
            AiSessionRecordRepository sessionRepository,
            AiSessionEventRecordRepository eventRepository,
            @Value("${ai.agent.max-session-events:80}") int maxSessionEvents
    ) {
        this.sessionRepository = sessionRepository;
        this.eventRepository = eventRepository;
        if (maxSessionEvents < 2) {
            throw new IllegalArgumentException("maxSessionEvents must be at least 2");
        }
        this.maxSessionEvents = maxSessionEvents;
    }

    @Override
    @Transactional
    public Single<Session> createSession(
            String appName,
            String userId,
            ConcurrentMap<String, Object> state,
            String sessionId
    ) {
        requireScope(appName, userId);
        String resolvedSessionId = sessionId == null || sessionId.isBlank()
                ? UUID.randomUUID().toString()
                : sessionId.trim();

        Optional<AiSessionRecord> existing = sessionRepository
                .findByAppNameAndUserIdAndSessionId(appName, userId, resolvedSessionId);
        if (existing.isPresent()) {
            return Single.just(toSession(existing.get(), Optional.empty()));
        }

        long now = System.currentTimeMillis();
        AiSessionRecord record = new AiSessionRecord();
        record.setId(UUID.randomUUID().toString());
        record.setAppName(appName);
        record.setUserId(userId);
        record.setSessionId(resolvedSessionId);
        record.setStateJson(writeState(state));
        record.setCreatedAt(now);
        record.setUpdatedAt(now);
        sessionRepository.saveAndFlush(record);
        return Single.just(toSession(record, Optional.empty()));
    }

    @Override
    @Transactional(readOnly = true)
    public Maybe<Session> getSession(
            String appName,
            String userId,
            String sessionId,
            Optional<GetSessionConfig> config
    ) {
        requireScope(appName, userId);
        Objects.requireNonNull(sessionId, "sessionId cannot be null");
        Objects.requireNonNull(config, "config cannot be null");
        return sessionRepository.findByAppNameAndUserIdAndSessionId(appName, userId, sessionId)
                .map(record -> Maybe.just(toSession(record, config)))
                .orElseGet(Maybe::empty);
    }

    @Override
    @Transactional(readOnly = true)
    public Single<ListSessionsResponse> listSessions(String appName, String userId) {
        requireScope(appName, userId);
        List<Session> sessions = sessionRepository
                .findByAppNameAndUserIdOrderByUpdatedAtDesc(appName, userId)
                .stream()
                .map(record -> Session.builder(record.getSessionId())
                        .appName(record.getAppName())
                        .userId(record.getUserId())
                        .state(new ConcurrentHashMap<>())
                        .events(new ArrayList<>())
                        .lastUpdateTime(Instant.ofEpochMilli(record.getUpdatedAt()))
                        .build())
                .toList();
        return Single.just(ListSessionsResponse.builder().sessions(sessions).build());
    }

    @Override
    @Transactional
    public Completable deleteSession(String appName, String userId, String sessionId) {
        requireScope(appName, userId);
        Objects.requireNonNull(sessionId, "sessionId cannot be null");
        sessionRepository.findForUpdate(appName, userId, sessionId).ifPresent(record -> {
            eventRepository.deleteBySession_Id(record.getId());
            sessionRepository.delete(record);
        });
        return Completable.complete();
    }

    @Override
    @Transactional(readOnly = true)
    public Single<ListEventsResponse> listEvents(String appName, String userId, String sessionId) {
        requireScope(appName, userId);
        Objects.requireNonNull(sessionId, "sessionId cannot be null");
        List<Event> events = sessionRepository
                .findByAppNameAndUserIdAndSessionId(appName, userId, sessionId)
                .map(record -> readEvents(record.getId()))
                .orElseGet(List::of);
        return Single.just(ListEventsResponse.builder().events(events).build());
    }

    @Override
    @Transactional
    public Single<Event> appendEvent(Session session, Event event) {
        Objects.requireNonNull(session, "session cannot be null");
        Objects.requireNonNull(event, "event cannot be null");
        requireScope(session.appName(), session.userId());
        Objects.requireNonNull(session.id(), "session.id cannot be null");

        if (event.partial().orElse(false)) {
            return Single.just(event);
        }
        if (event.id() == null || event.id().isBlank()) {
            event.setId(Event.generateEventId());
        }

        AiSessionRecord record = sessionRepository
                .findForUpdate(session.appName(), session.userId(), session.id())
                .orElseThrow(() -> new IllegalArgumentException("Session not found: " + session.id()));

        Optional<AiSessionEventRecord> duplicate = eventRepository
                .findBySession_IdAndEventId(record.getId(), event.id());
        if (duplicate.isPresent()) {
            return Single.just(Event.fromJson(duplicate.get().getEventJson()));
        }

        Map<String, Object> persistedState = readState(record.getStateJson());
        applyStateDelta(persistedState, event.actions());
        long eventTimestamp = event.timestamp() > 0 ? event.timestamp() : System.currentTimeMillis();

        AiSessionEventRecord eventRecord = new AiSessionEventRecord();
        eventRecord.setId(UUID.randomUUID().toString());
        eventRecord.setSession(record);
        eventRecord.setEventSequence(nextSequence(record.getId()));
        eventRecord.setEventId(event.id());
        eventRecord.setEventTimestamp(eventTimestamp);
        eventRecord.setEventJson(event.toJson());
        eventRecord.setCreatedAt(System.currentTimeMillis());
        eventRepository.save(eventRecord);
        List<String> prunedEventIds = pruneOldInvocations(record.getId());

        record.setStateJson(writeState(persistedState));
        record.setUpdatedAt(eventTimestamp);
        sessionRepository.save(record);

        session.state().clear();
        session.state().putAll(persistedState);
        if (session.events().stream().noneMatch(existing -> event.id().equals(existing.id()))) {
            session.events().add(event);
        }
        if (!prunedEventIds.isEmpty()) {
            session.events().removeIf(existing -> prunedEventIds.contains(existing.id()));
        }
        session.lastUpdateTime(Instant.ofEpochMilli(eventTimestamp));
        return Single.just(event);
    }

    private Session toSession(AiSessionRecord record, Optional<GetSessionConfig> config) {
        List<Event> events = new ArrayList<>(readEvents(record.getId()));
        GetSessionConfig resolved = config.orElseGet(() -> GetSessionConfig.builder().build());
        if (resolved.numRecentEvents().isPresent()) {
            int count = Math.max(0, resolved.numRecentEvents().get());
            if (count < events.size()) {
                events = new ArrayList<>(events.subList(events.size() - count, events.size()));
            }
        } else if (resolved.afterTimestamp().isPresent()) {
            long threshold = resolved.afterTimestamp().get().toEpochMilli();
            events.removeIf(event -> event.timestamp() < threshold);
        }

        return Session.builder(record.getSessionId())
                .appName(record.getAppName())
                .userId(record.getUserId())
                .state(new ConcurrentHashMap<>(readState(record.getStateJson())))
                .events(Collections.synchronizedList(events))
                .lastUpdateTime(Instant.ofEpochMilli(record.getUpdatedAt()))
                .build();
    }

    private List<Event> readEvents(String sessionRowId) {
        return eventRepository.findBySession_IdOrderByEventSequenceAsc(sessionRowId)
                .stream()
                .map(record -> Event.fromJson(record.getEventJson()))
                .toList();
    }

    private long nextSequence(String sessionRowId) {
        return eventRepository.findTopBySession_IdOrderByEventSequenceDesc(sessionRowId)
                .map(record -> record.getEventSequence() + 1L)
                .orElse(0L);
    }

    private List<String> pruneOldInvocations(String sessionRowId) {
        List<AiSessionEventRecord> events = eventRepository
                .findBySession_IdOrderByEventSequenceAsc(sessionRowId);
        if (events.size() <= maxSessionEvents) {
            return List.of();
        }

        int removeCount = 0;
        while (events.size() - removeCount > maxSessionEvents) {
            String invocationKey = invocationKey(events.get(removeCount));
            do {
                removeCount++;
            } while (removeCount < events.size()
                    && invocationKey.equals(invocationKey(events.get(removeCount))));
        }

        List<AiSessionEventRecord> pruned = new ArrayList<>(events.subList(0, removeCount));
        eventRepository.deleteAllInBatch(pruned);
        return pruned.stream().map(AiSessionEventRecord::getEventId).toList();
    }

    private String invocationKey(AiSessionEventRecord record) {
        Event event = Event.fromJson(record.getEventJson());
        String invocationId = event.invocationId();
        return invocationId == null || invocationId.isBlank()
                ? "event:" + record.getEventId()
                : "invocation:" + invocationId;
    }

    private void applyStateDelta(Map<String, Object> state, EventActions actions) {
        if (actions == null || actions.stateDelta() == null) {
            return;
        }
        actions.stateDelta().forEach((key, value) -> {
            if (key.startsWith(State.TEMP_PREFIX)) {
                return;
            }
            if (value == State.REMOVED) {
                state.remove(key);
            } else if (value != null) {
                state.put(key, value);
            }
        });
    }

    private Map<String, Object> readState(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            Map<String, Object> parsed = JsonBaseModel.getMapper().readValue(json, STATE_TYPE);
            Map<String, Object> result = new LinkedHashMap<>();
            parsed.forEach((key, value) -> {
                if (value != null) {
                    result.put(key, value);
                }
            });
            return result;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to read persisted AI session state", e);
        }
    }

    private String writeState(Map<String, Object> state) {
        try {
            return JsonBaseModel.getMapper().writeValueAsString(state == null ? Map.of() : state);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unable to persist AI session state", e);
        }
    }

    private void requireScope(String appName, String userId) {
        Objects.requireNonNull(appName, "appName cannot be null");
        Objects.requireNonNull(userId, "userId cannot be null");
    }
}
