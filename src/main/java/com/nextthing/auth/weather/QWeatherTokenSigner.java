package com.nextthing.auth.weather;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class QWeatherTokenSigner {

    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public QWeatherTokenSigner(ObjectMapper objectMapper) {
        this(objectMapper, Clock.systemUTC());
    }

    QWeatherTokenSigner(ObjectMapper objectMapper, Clock clock) {
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public String createToken(QWeatherProperties properties) {
        try {
            long now = clock.instant().getEpochSecond();
            Map<String, Object> header = new LinkedHashMap<>();
            header.put("alg", "EdDSA");
            header.put("kid", properties.getKeyId());

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("sub", properties.getProjectId());
            payload.put("iat", now - 30);
            payload.put("exp", now + 900);

            String signingInput = encodeJson(header) + "." + encodeJson(payload);
            Signature signature = Signature.getInstance("Ed25519");
            signature.initSign(readPrivateKey(properties.getPrivateKeyBase64()));
            signature.update(signingInput.getBytes(StandardCharsets.UTF_8));
            return signingInput + "." + BASE64_URL.encodeToString(signature.sign());
        } catch (Exception e) {
            throw new WeatherConfigurationException("天气服务签名配置无效", e);
        }
    }

    private String encodeJson(Map<String, Object> value) throws JsonProcessingException {
        return BASE64_URL.encodeToString(objectMapper.writeValueAsBytes(value));
    }

    private PrivateKey readPrivateKey(String encodedKey) throws Exception {
        String normalized = encodedKey
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        byte[] keyBytes = Base64.getDecoder().decode(normalized);
        return KeyFactory.getInstance("Ed25519")
                .generatePrivate(new PKCS8EncodedKeySpec(keyBytes));
    }
}
