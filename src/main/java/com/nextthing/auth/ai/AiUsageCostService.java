package com.nextthing.auth.ai;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Service
public class AiUsageCostService {

    private final AiProperties.Pricing pricing;

    public AiUsageCostService(AiProperties properties) {
        this.pricing = properties.getPricing();
    }

    public CostEstimate estimate(int cacheHitTokens, int cacheMissTokens, int outputTokens) {
        BigDecimal microUsd = BigDecimal.valueOf(cacheHitTokens)
                .multiply(BigDecimal.valueOf(pricing.getInputCacheHitUsdPerMillion()))
                .add(BigDecimal.valueOf(cacheMissTokens)
                        .multiply(BigDecimal.valueOf(pricing.getInputCacheMissUsdPerMillion())))
                .add(BigDecimal.valueOf(outputTokens)
                        .multiply(BigDecimal.valueOf(pricing.getOutputUsdPerMillion())));
        return new CostEstimate(
                Math.max(0, microUsd.setScale(0, RoundingMode.HALF_UP).longValue()),
                pricing.getVersion()
        );
    }

    public record CostEstimate(long estimatedCostMicrosUsd, String pricingVersion) { }
}
