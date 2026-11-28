package com.nextthing.auth.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AiUsageCostServiceTest {
    @Test
    void estimatesMicroUsdFromVersionedDeepSeekRates() {
        AiUsageCostService.CostEstimate estimate = new AiUsageCostService(new AiProperties())
                .estimate(1_000, 2_000, 500);

        assertEquals(423, estimate.estimatedCostMicrosUsd());
        assertEquals("deepseek-v4-2026-07-17", estimate.pricingVersion());
    }
}
