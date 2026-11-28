package com.nextthing.auth.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * AI 相关配置属性，映射 application.yml 中 ai.* 前缀
 */
@Component
@ConfigurationProperties(prefix = "ai")
public class AiProperties {

    private Deepseek deepseek = new Deepseek();
    private Models models = new Models();
    private Agent agent = new Agent();
    private Pricing pricing = new Pricing();

    public Deepseek getDeepseek() {
        return deepseek;
    }

    public void setDeepseek(Deepseek deepseek) {
        this.deepseek = deepseek;
    }

    public Models getModels() {
        return models;
    }

    public void setModels(Models models) {
        this.models = models;
    }

    public Agent getAgent() {
        return agent;
    }

    public void setAgent(Agent agent) {
        this.agent = agent;
    }

    public Pricing getPricing() { return pricing; }
    public void setPricing(Pricing pricing) { this.pricing = pricing; }

    public static class Deepseek {
        private String apiKey;
        private String baseUrl = "https://api.deepseek.com/";
        private String model = "deepseek-v4-flash";

        public String getApiKey() { return apiKey; }
        public void setApiKey(String apiKey) { this.apiKey = apiKey; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
    }

    public static class Models {
        private String text;
        private String structuredOutput;
        private String toolCalling;
        private String reasoning;

        public String getText() { return text; }
        public void setText(String text) { this.text = text; }
        public String getStructuredOutput() { return structuredOutput; }
        public void setStructuredOutput(String structuredOutput) { this.structuredOutput = structuredOutput; }
        public String getToolCalling() { return toolCalling; }
        public void setToolCalling(String toolCalling) { this.toolCalling = toolCalling; }
        public String getReasoning() { return reasoning; }
        public void setReasoning(String reasoning) { this.reasoning = reasoning; }
    }

    public static class Agent {
        private String name = "nextthing-assistant";
        private int sessionTimeoutMinutes = 30;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public int getSessionTimeoutMinutes() { return sessionTimeoutMinutes; }
        public void setSessionTimeoutMinutes(int sessionTimeoutMinutes) { this.sessionTimeoutMinutes = sessionTimeoutMinutes; }
    }

    public static class Pricing {
        private String version = "deepseek-v4-2026-07-17";
        private double inputCacheHitUsdPerMillion = 0.0028;
        private double inputCacheMissUsdPerMillion = 0.14;
        private double outputUsdPerMillion = 0.28;

        public String getVersion() { return version; }
        public void setVersion(String version) { this.version = version; }
        public double getInputCacheHitUsdPerMillion() { return inputCacheHitUsdPerMillion; }
        public void setInputCacheHitUsdPerMillion(double value) { this.inputCacheHitUsdPerMillion = value; }
        public double getInputCacheMissUsdPerMillion() { return inputCacheMissUsdPerMillion; }
        public void setInputCacheMissUsdPerMillion(double value) { this.inputCacheMissUsdPerMillion = value; }
        public double getOutputUsdPerMillion() { return outputUsdPerMillion; }
        public void setOutputUsdPerMillion(double value) { this.outputUsdPerMillion = value; }
    }
}
