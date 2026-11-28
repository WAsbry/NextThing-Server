package com.nextthing.auth.weather;

import java.io.IOException;
import java.net.URI;

@FunctionalInterface
public interface WeatherTransport {

    TransportResponse get(URI uri, String authorization) throws IOException, InterruptedException;

    record TransportResponse(int statusCode, String body) {
    }
}
