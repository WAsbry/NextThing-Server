package com.nextthing.auth.weather;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URISyntaxException;

@Service
public class WeatherProxyService {

    private final QWeatherProperties properties;
    private final QWeatherTokenSigner tokenSigner;
    private final WeatherTransport transport;
    private final ObjectMapper objectMapper;

    public WeatherProxyService(
            QWeatherProperties properties,
            QWeatherTokenSigner tokenSigner,
            WeatherTransport transport,
            ObjectMapper objectMapper
    ) {
        this.properties = properties;
        this.tokenSigner = tokenSigner;
        this.transport = transport;
        this.objectMapper = objectMapper;
    }

    public WeatherNowResponse getCurrentWeather(double longitude, double latitude) {
        validateCoordinates(longitude, latitude);
        if (!properties.isConfigured()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "天气服务暂不可用"
            );
        }

        try {
            String token = tokenSigner.createToken(properties);
            WeatherTransport.TransportResponse upstream = transport.get(
                    buildRequestUri(longitude, latitude),
                    "Bearer " + token
            );
            if (upstream.statusCode() < 200 || upstream.statusCode() >= 300) {
                throw upstreamFailure();
            }

            WeatherNowResponse response = objectMapper.readValue(
                    upstream.body(),
                    WeatherNowResponse.class
            );
            if (!"200".equals(response.code()) || response.now() == null) {
                throw upstreamFailure();
            }
            return response;
        } catch (WeatherConfigurationException e) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "天气服务暂不可用"
            );
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "天气服务请求已中断"
            );
        } catch (IOException | URISyntaxException e) {
            throw upstreamFailure();
        }
    }

    private URI buildRequestUri(double longitude, double latitude) throws URISyntaxException {
        URI host = new URI(properties.getApiHost());
        if (!"https".equalsIgnoreCase(host.getScheme())
                || host.getHost() == null
                || host.getUserInfo() != null
                || host.getQuery() != null
                || host.getFragment() != null) {
            throw new WeatherConfigurationException(
                    "天气 API Host 必须是 HTTPS 主机",
                    new IllegalArgumentException("invalid api host")
            );
        }

        String pathPrefix = host.getPath() == null ? "" : host.getPath().replaceAll("/+$", "");
        String location = coordinate(longitude) + "," + coordinate(latitude);
        return new URI(
                host.getScheme(),
                null,
                host.getHost(),
                host.getPort(),
                pathPrefix + "/v7/weather/now",
                "location=" + location + "&lang=zh",
                null
        );
    }

    private String coordinate(double value) {
        return BigDecimal.valueOf(value)
                .setScale(2, RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString();
    }

    private void validateCoordinates(double longitude, double latitude) {
        if (!Double.isFinite(longitude)
                || !Double.isFinite(latitude)
                || longitude < -180
                || longitude > 180
                || latitude < -90
                || latitude > 90) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "经纬度参数无效");
        }
    }

    private ResponseStatusException upstreamFailure() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "天气上游服务异常");
    }
}
