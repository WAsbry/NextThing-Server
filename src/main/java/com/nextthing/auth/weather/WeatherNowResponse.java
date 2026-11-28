package com.nextthing.auth.weather;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record WeatherNowResponse(
        String code,
        Now now,
        String updateTime
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Now(
            String obsTime,
            String temp,
            String feelsLike,
            String icon,
            String text,
            String wind360,
            String windDir,
            String windScale,
            String windSpeed,
            String humidity,
            String precip,
            String pressure,
            String vis,
            String cloud,
            String dew
    ) {
    }
}
