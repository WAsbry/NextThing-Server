package com.nextthing.auth.weather;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeatherProxyServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void invalidCoordinatesAreRejectedBeforeCallingUpstream() {
        WeatherProxyService service = service(
                configuredProperties(),
                (uri, authorization) -> {
                    throw new AssertionError("upstream must not be called");
                }
        );

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.getCurrentWeather(181, 30)
        );

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
    }

    @Test
    void disabledConfigurationReturnsServiceUnavailable() {
        QWeatherProperties properties = configuredProperties();
        properties.setEnabled(false);
        WeatherProxyService service = service(
                properties,
                (uri, authorization) -> {
                    throw new AssertionError("upstream must not be called");
                }
        );

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.getCurrentWeather(120, 30)
        );

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatusCode());
    }

    @Test
    void successfulRequestRoundsCoordinatesAndForwardsBearerToken() {
        AtomicReference<URI> requestedUri = new AtomicReference<>();
        AtomicReference<String> requestedAuthorization = new AtomicReference<>();
        WeatherProxyService service = service(
                configuredProperties(),
                (uri, authorization) -> {
                    requestedUri.set(uri);
                    requestedAuthorization.set(authorization);
                    return new WeatherTransport.TransportResponse(
                            200,
                            """
                            {
                              "code":"200",
                              "updateTime":"2026-07-28T12:00+08:00",
                              "now":{
                                "obsTime":"2026-07-28T11:55+08:00",
                                "temp":"31",
                                "feelsLike":"34",
                                "icon":"100",
                                "text":"晴",
                                "wind360":"180",
                                "windDir":"南风",
                                "windScale":"2",
                                "windSpeed":"8",
                                "humidity":"62",
                                "precip":"0.0",
                                "pressure":"1002",
                                "vis":"18"
                              }
                            }
                            """
                    );
                }
        );

        WeatherNowResponse response = service.getCurrentWeather(120.1234, 30.5678);

        assertEquals("31", response.now().temp());
        assertEquals(
                "location=120.12,30.57&lang=zh",
                requestedUri.get().getQuery()
        );
        assertTrue(requestedAuthorization.get().startsWith("Bearer "));
        assertEquals(3, requestedAuthorization.get().substring(7).split("\\.").length);
    }

    @Test
    void unsuccessfulProviderCodeIsMappedToBadGateway() {
        WeatherProxyService service = service(
                configuredProperties(),
                (uri, authorization) -> new WeatherTransport.TransportResponse(
                        200,
                        "{\"code\":\"401\"}"
                )
        );

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.getCurrentWeather(120, 30)
        );

        assertEquals(HttpStatus.BAD_GATEWAY, error.getStatusCode());
    }

    private WeatherProxyService service(
            QWeatherProperties properties,
            WeatherTransport transport
    ) {
        QWeatherTokenSigner signer = new QWeatherTokenSigner(objectMapper);
        return new WeatherProxyService(properties, signer, transport, objectMapper);
    }

    private QWeatherProperties configuredProperties() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
            KeyPair keyPair = generator.generateKeyPair();
            QWeatherProperties properties = new QWeatherProperties();
            properties.setEnabled(true);
            properties.setApiHost("https://example.qweather.test");
            properties.setKeyId("test-key");
            properties.setProjectId("test-project");
            properties.setPrivateKeyBase64(
                    Base64.getEncoder().encodeToString(keyPair.getPrivate().getEncoded())
            );
            assertNotNull(properties.getPrivateKeyBase64());
            return properties;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
