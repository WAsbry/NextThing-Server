package com.nextthing.auth.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(
    name = "synced_tasks",
    indexes = {
        @Index(columnList = "userId, updatedAt"),
        @Index(columnList = "userId, deleted")
    },
    uniqueConstraints = {
        @UniqueConstraint(
                name = "uk_synced_tasks_user_template_instance",
                columnNames = {"userId", "templateTaskId", "instanceDate"}
        )
    }
)
public class SyncedTask {

    @Id
    private String id;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    private String categoryId;
    private String status;
    private Long createdAt;
    @Column(nullable = false)
    private Long updatedAt;
    private Long dueDate;
    private Long completedAt;
    @Column(columnDefinition = "TEXT")
    private String tagsJson;
    private Boolean isUrgent;
    private Integer estimatedDuration;
    private Integer actualDuration;
    @Column(columnDefinition = "TEXT")
    private String subtasksJson;
    @Column(length = 500)
    private String imageUri;
    @Column(columnDefinition = "TEXT")
    private String repeatFrequencyJson;
    @Column(columnDefinition = "TEXT")
    private String locationInfoJson;
    @Column(columnDefinition = "TEXT")
    private String importanceUrgencyJson;
    private String notificationStrategyId;
    private Boolean isTemplate;
    private String templateTaskId;
    private Long instanceDate;
    @Column(nullable = false)
    private Boolean deleted = false;

    // JPA
    public SyncedTask() {}

    // Getters and Setters
    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getCategoryId() { return categoryId; }
    public void setCategoryId(String categoryId) { this.categoryId = categoryId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Long getCreatedAt() { return createdAt; }
    public void setCreatedAt(Long createdAt) { this.createdAt = createdAt; }
    public Long getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Long updatedAt) { this.updatedAt = updatedAt; }
    public Long getDueDate() { return dueDate; }
    public void setDueDate(Long dueDate) { this.dueDate = dueDate; }
    public Long getCompletedAt() { return completedAt; }
    public void setCompletedAt(Long completedAt) { this.completedAt = completedAt; }
    public String getTagsJson() { return tagsJson; }
    public void setTagsJson(String tagsJson) { this.tagsJson = tagsJson; }
    public Boolean getIsUrgent() { return isUrgent; }
    public void setIsUrgent(Boolean isUrgent) { this.isUrgent = isUrgent; }
    public Integer getEstimatedDuration() { return estimatedDuration; }
    public void setEstimatedDuration(Integer estimatedDuration) { this.estimatedDuration = estimatedDuration; }
    public Integer getActualDuration() { return actualDuration; }
    public void setActualDuration(Integer actualDuration) { this.actualDuration = actualDuration; }
    public String getSubtasksJson() { return subtasksJson; }
    public void setSubtasksJson(String subtasksJson) { this.subtasksJson = subtasksJson; }
    public String getImageUri() { return imageUri; }
    public void setImageUri(String imageUri) { this.imageUri = imageUri; }
    public String getRepeatFrequencyJson() { return repeatFrequencyJson; }
    public void setRepeatFrequencyJson(String repeatFrequencyJson) { this.repeatFrequencyJson = repeatFrequencyJson; }
    public String getLocationInfoJson() { return locationInfoJson; }
    public void setLocationInfoJson(String locationInfoJson) { this.locationInfoJson = locationInfoJson; }
    public String getImportanceUrgencyJson() { return importanceUrgencyJson; }
    public void setImportanceUrgencyJson(String importanceUrgencyJson) { this.importanceUrgencyJson = importanceUrgencyJson; }
    public String getNotificationStrategyId() { return notificationStrategyId; }
    public void setNotificationStrategyId(String notificationStrategyId) { this.notificationStrategyId = notificationStrategyId; }
    public Boolean getIsTemplate() { return isTemplate; }
    public void setIsTemplate(Boolean isTemplate) { this.isTemplate = isTemplate; }
    public String getTemplateTaskId() { return templateTaskId; }
    public void setTemplateTaskId(String templateTaskId) { this.templateTaskId = templateTaskId; }
    public Long getInstanceDate() { return instanceDate; }
    public void setInstanceDate(Long instanceDate) { this.instanceDate = instanceDate; }
    public Boolean getDeleted() { return deleted; }
    public void setDeleted(Boolean deleted) { this.deleted = deleted; }
}
