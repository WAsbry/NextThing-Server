package com.nextthing.auth.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "knowledge.agent-context")
public class AgentKnowledgeContextProperties {
    private boolean enabled;
    private int maxHits = 3;
    private int maxContentCharsPerHit = 1000;
    private int maxTotalContentChars = 2400;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public int getMaxHits() { return maxHits; }
    public void setMaxHits(int maxHits) { this.maxHits = maxHits; }
    public int getMaxContentCharsPerHit() { return maxContentCharsPerHit; }
    public void setMaxContentCharsPerHit(int maxContentCharsPerHit) {
        this.maxContentCharsPerHit = maxContentCharsPerHit;
    }
    public int getMaxTotalContentChars() { return maxTotalContentChars; }
    public void setMaxTotalContentChars(int maxTotalContentChars) {
        this.maxTotalContentChars = maxTotalContentChars;
    }
}
