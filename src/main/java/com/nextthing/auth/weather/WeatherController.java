package com.nextthing.auth.weather;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/weather")
public class WeatherController {

    private final WeatherProxyService weatherProxyService;

    public WeatherController(WeatherProxyService weatherProxyService) {
        this.weatherProxyService = weatherProxyService;
    }

    @GetMapping("/now")
    public ResponseEntity<WeatherNowResponse> getCurrentWeather(
            @RequestParam double longitude,
            @RequestParam double latitude
    ) {
        return ResponseEntity.ok(
                weatherProxyService.getCurrentWeather(longitude, latitude)
        );
    }
}
