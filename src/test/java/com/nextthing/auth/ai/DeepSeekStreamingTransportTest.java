package com.nextthing.auth.ai;

import com.google.adk.models.LlmRequest;
import com.google.adk.models.LlmResponse;
import com.sun.net.httpserver.HttpServer;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class DeepSeekStreamingTransportTest {
    @Test
    void deliversFirstTextBeforeProviderCompletes() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        CountDownLatch receivedPartial = new CountDownLatch(1);
        AtomicBoolean partialArrivedBeforeEnd = new AtomicBoolean();
        server.createContext("/v1/chat/completions", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (var output = exchange.getResponseBody()) {
                output.write(("data: {\"choices\":[{\"delta\":{\"content\":\"你好\"},\"finish_reason\":null}]}\n\n")
                        .getBytes(StandardCharsets.UTF_8));
                output.flush();
                try {
                    partialArrivedBeforeEnd.set(receivedPartial.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                output.write(("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"
                        + "data: [DONE]\n\n").getBytes(StandardCharsets.UTF_8));
                output.flush();
            }
        });
        server.start();
        try {
            OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> chain.proceed(
                    chain.request().newBuilder().url("http://127.0.0.1:" + server.getAddress().getPort()
                            + "/v1/chat/completions").build())).build();
            DeepSeekLlmAdapter adapter = new DeepSeekLlmAdapter(
                    "test", "https://api.deepseek.com/", "test-key", client);
            var responses = new ArrayList<LlmResponse>();
            adapter.generateContent(LlmRequest.builder().build(), true).doOnNext(response -> {
                responses.add(response);
                if (response.partial().orElse(false)) receivedPartial.countDown();
            }).blockingSubscribe();
            assertTrue(partialArrivedBeforeEnd.get(), "First text must arrive while provider is still streaming");
            assertEquals(2, responses.size());
            assertTrue(responses.get(1).turnComplete().orElse(false));
        } finally {
            server.stop(0);
        }
    }
}
