/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *    https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.bigtop.manager.grpc.auth;

import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

public class GrpcJwtTokenProvider {

    private static final Base64.Encoder BASE64_URL_ENCODER =
            Base64.getUrlEncoder().withoutPadding();

    private final Supplier<PrivateKey> privateKeySupplier;
    private final String issuer;
    private final long ttlSeconds;
    private final Clock clock;

    public GrpcJwtTokenProvider(String privateKeyPath, String issuer, long ttlSeconds) {
        this(() -> PemKeyLoader.loadPrivateKey(privateKeyPath), issuer, ttlSeconds, Clock.systemUTC());
    }

    public GrpcJwtTokenProvider(PrivateKey privateKey, String issuer, long ttlSeconds, Clock clock) {
        this(() -> privateKey, issuer, ttlSeconds, clock);
    }

    private GrpcJwtTokenProvider(Supplier<PrivateKey> privateKeySupplier, String issuer, long ttlSeconds, Clock clock) {
        if (ttlSeconds <= 0) {
            throw new IllegalArgumentException("JWT ttlSeconds must be positive");
        }
        this.privateKeySupplier = privateKeySupplier;
        this.issuer = (issuer == null || issuer.isBlank()) ? GrpcAuthConstants.DEFAULT_ISSUER : issuer.trim();
        this.ttlSeconds = ttlSeconds;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public String generateToken(String audience) {
        PrivateKey privateKey = privateKeySupplier.get();
        if (privateKey == null) {
            throw new GrpcAuthException("JWT private key is not available");
        }

        String jwtAlg = PemKeyLoader.jwtAlgorithmForKey(privateKey);
        String jcaAlg = PemKeyLoader.jcaSignatureAlgorithm(jwtAlg);

        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", jwtAlg);
        header.put("typ", "JWT");

        long now = clock.instant().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", issuer);
        if (audience != null && !audience.isBlank()) {
            claims.put("aud", audience.trim());
        }
        claims.put("iat", now);
        claims.put("exp", now + ttlSeconds);
        claims.put("jti", UUID.randomUUID().toString());

        String headerPart =
                BASE64_URL_ENCODER.encodeToString(GrpcJwtJson.toJson(header).getBytes(StandardCharsets.UTF_8));
        String payloadPart =
                BASE64_URL_ENCODER.encodeToString(GrpcJwtJson.toJson(claims).getBytes(StandardCharsets.UTF_8));
        String signingInput = headerPart + "." + payloadPart;

        try {
            Signature signature = Signature.getInstance(jcaAlg);
            signature.initSign(privateKey);
            signature.update(signingInput.getBytes(StandardCharsets.UTF_8));
            String signaturePart = BASE64_URL_ENCODER.encodeToString(signature.sign());
            return signingInput + "." + signaturePart;
        } catch (Exception e) {
            throw new GrpcAuthException("Failed to sign gRPC JWT token", e);
        }
    }
}
