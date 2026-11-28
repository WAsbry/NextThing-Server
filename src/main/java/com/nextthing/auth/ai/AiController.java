package com.nextthing.auth.ai;

import com.google.adk.events.Event;
import com.google.adk.runner.InMemoryRunner;
import com.google.adk.runner.Runner;
import com.google.adk.sessions.Session;
import com.google.genai.types.Content;
import com.google.genai.types.Part;
import io.reactivex.rxjava3.core.Flowable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * AI 对话接口
 */
@RestController
@RequestMapping("/api/ai")
public class AiController {

    private static final Logger log = LoggerFactory.getLogger(AiController.class);
    private static final long REQUEST_TIMEOUT_SECONDS = 90;
    private static final long RATE_LIMIT_MS = 3000;

    private final Runner runner;
    private final InMemoryRunner textOnlyRunner;
    private final SessionManager sessionManager;
    private final AgentKnowledgeContextEnricher knowledgeContextEnricher;
    private final ConcurrentHashMap<RateLimitKey, Long> lastRequestTime = new ConcurrentHashMap<>();

    @Autowired
    public AiController(
            @Qualifier("runner") Runner runner,
            @Qualifier("textOnlyRunner") InMemoryRunner textOnlyRunner,
            SessionManager sessionManager,
            AgentKnowledgeContextEnricher knowledgeContextEnricher
    ) {
        this.runner = runner;
        this.textOnlyRunner = textOnlyRunner;
        this.sessionManager = sessionManager;
        this.knowledgeContextEnricher = knowledgeContextEnricher;
    }

    AiController(Runner runner, InMemoryRunner textOnlyRunner, SessionManager sessionManager) {
        this(runner, textOnlyRunner, sessionManager, null);
    }

    private Long getUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return (Long) auth.getPrincipal();
    }

    @PostMapping("/chat")
    public ResponseEntity<Map<String, Object>> chat(@RequestBody Map<String, Object> body) {
        String message = body.get("message") instanceof String s ? s : null;
        if (message == null || message.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "error", "message 不能为空"
            ));
        }
        if (message.length() > AiSafetyLimits.MAX_USER_MESSAGE_CHARS) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(Map.of(
                    "success", false,
                    "error", "message 不能超过 " + AiSafetyLimits.MAX_USER_MESSAGE_CHARS + " 个字符"
            ));
        }

        boolean textOnly = Boolean.TRUE.equals(body.get("textOnly"));
        Object rawSessionId = body.get("sessionId");
        if (rawSessionId != null && !(rawSessionId instanceof String)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "error", "sessionId 必须是字符串"
            ));
        }
        if (textOnly && rawSessionId != null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "error", "textOnly 请求是无状态的，不能指定 sessionId"
            ));
        }

        String clientSessionId;
        try {
            clientSessionId = textOnly
                    ? "stateless"
                    : SessionManager.normalizeClientSessionId((String) rawSessionId);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "error", e.getMessage()
            ));
        }

        Long userId = getUserId();

        long now = System.currentTimeMillis();
        RateLimitKey rateLimitKey = new RateLimitKey(userId, clientSessionId);
        if (isRateLimited(rateLimitKey, now)) {
            return ResponseEntity.status(429).body(Map.of(
                    "success", false,
                    "error", "请求过于频繁，请稍后再试"
            ));
        }

        Session session = null;
        SessionManager.SessionLease sessionLease = null;
        Runner activeRunner = textOnly ? textOnlyRunner : runner;

        try {
            if (textOnly) {
                session = activeRunner.sessionService()
                        .createSession(activeRunner.appName(), String.valueOf(userId))
                        .blockingGet();
            } else {
                sessionLease = sessionManager.acquireSession(userId, clientSessionId);
                session = sessionLease.session();
            }

            AgentKnowledgeContextEnricher.EnrichedMessage enriched =
                    !textOnly && knowledgeContextEnricher != null
                            ? knowledgeContextEnricher.enrich(userId, message)
                            : null;
            String effectiveMessage = enriched == null ? message : enriched.text();
            Content userMessage = Content.builder()
                    .role("user")
                    .parts(List.of(Part.fromText(effectiveMessage)))
                    .build();

            Flowable<Event> eventFlow = activeRunner.runAsync(
                    String.valueOf(userId),
                    session.id(),
                    userMessage
            );

            StringBuilder reply = new StringBuilder();
            eventFlow
                    .timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .blockingForEach(event ->
                            event.content().ifPresent(content ->
                                    content.parts().ifPresent(parts ->
                                            parts.forEach(part ->
                                                    part.text().ifPresent(text -> {
                                                        if (!text.isEmpty()) {
                                                            reply.append(text);
                                                        }
                                                    })
                                            )
                                    )
                            )
                    );

            String responseText = reply.toString().isEmpty()
                    ? "抱歉，我暂时无法处理你的请求。"
                    : AiSafetyLimits.limitReply(reply.toString());
            if (enriched != null) {
                responseText = AiSafetyLimits.redactBlockedFragments(
                        responseText, enriched.blockedOutputFragments());
            }

            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "reply", responseText,
                    "sessionId", clientSessionId
            ));

        } catch (SessionManager.SessionLimitExceededException e) {
            return ResponseEntity.status(429).body(Map.of(
                    "success", false,
                    "error", "活跃会话过多，请稍后重试"
            ));
        } catch (Exception e) {
            log.error("AI chat error for userId={}", userId, e);
            return ResponseEntity.internalServerError().body(Map.of(
                    "success", false,
                    "error", "AI 服务异常，请稍后重试"
            ));
        } finally {
            if (sessionLease != null) {
                sessionLease.close();
            }
            if (textOnly && session != null) {
                try {
                    activeRunner.sessionService()
                            .deleteSession(activeRunner.appName(),
                                    String.valueOf(userId), session.id())
                            .blockingAwait();
                } catch (Exception ignored) {
                }
            }
        }
    }

    @PostMapping("/reset")
    public ResponseEntity<Map<String, Object>> resetSession(
            @RequestBody(required = false) Map<String, Object> body
    ) {
        Object rawSessionId = body == null ? null : body.get("sessionId");
        if (rawSessionId != null && !(rawSessionId instanceof String)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "error", "sessionId 必须是字符串"
            ));
        }

        String clientSessionId;
        try {
            clientSessionId = SessionManager.normalizeClientSessionId((String) rawSessionId);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "error", e.getMessage()
            ));
        }

        Long userId = getUserId();
        try {
            sessionManager.resetSession(userId, clientSessionId);
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", "会话已重置",
                    "sessionId", clientSessionId
            ));
        } catch (SessionManager.SessionLimitExceededException e) {
            return ResponseEntity.status(429).body(Map.of(
                    "success", false,
                    "error", "活跃会话过多，请稍后重试"
            ));
        } catch (Exception e) {
            log.error("Reset session error for userId={}", userId, e);
            return ResponseEntity.internalServerError().body(Map.of(
                    "success", false,
                    "error", "重置失败"
            ));
        }
    }

    private boolean isRateLimited(RateLimitKey key, long now) {
        AtomicBoolean rateLimited = new AtomicBoolean(false);
        lastRequestTime.compute(key, (ignored, last) -> {
            if (last != null && now - last < RATE_LIMIT_MS) {
                rateLimited.set(true);
                return last;
            }
            return now;
        });
        return rateLimited.get();
    }

    private record RateLimitKey(long userId, String clientSessionId) {
    }
}
