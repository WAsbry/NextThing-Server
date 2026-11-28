package com.nextthing.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(
        name = "ai_session_events",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_ai_event_sequence",
                        columnNames = {"session_row_id", "event_sequence"}
                ),
                @UniqueConstraint(
                        name = "uk_ai_event_id",
                        columnNames = {"session_row_id", "event_id"}
                )
        },
        indexes = {
                @Index(name = "idx_ai_event_session_time", columnList = "session_row_id,event_timestamp")
        }
)
public class AiSessionEventRecord {

    @Id
    @Column(length = 36)
    private String id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "session_row_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_ai_event_session")
    )
    private AiSessionRecord session;

    @Column(name = "event_sequence", nullable = false)
    private Long eventSequence;

    @Column(name = "event_id", nullable = false, length = 100)
    private String eventId;

    @Column(name = "event_timestamp", nullable = false)
    private Long eventTimestamp;

    @Column(name = "event_json", nullable = false, columnDefinition = "TEXT")
    private String eventJson;

    @Column(name = "created_at", nullable = false)
    private Long createdAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public AiSessionRecord getSession() { return session; }
    public void setSession(AiSessionRecord session) { this.session = session; }
    public Long getEventSequence() { return eventSequence; }
    public void setEventSequence(Long eventSequence) { this.eventSequence = eventSequence; }
    public String getEventId() { return eventId; }
    public void setEventId(String eventId) { this.eventId = eventId; }
    public Long getEventTimestamp() { return eventTimestamp; }
    public void setEventTimestamp(Long eventTimestamp) { this.eventTimestamp = eventTimestamp; }
    public String getEventJson() { return eventJson; }
    public void setEventJson(String eventJson) { this.eventJson = eventJson; }
    public Long getCreatedAt() { return createdAt; }
    public void setCreatedAt(Long createdAt) { this.createdAt = createdAt; }
}
