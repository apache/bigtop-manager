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
import java.security.PublicKey;
import java.security.Signature;
import java.time.Clock;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

public class GrpcJwtTokenVerifier {

    private static final Base64.Decoder BASE64_URL_DECODER = Base64.getUrlDecoder();
    private static final int PRUNE_THRESHOLD = 1024;

    private final Supplier<PublicKey> publicKeySupplier;
    private final String expectedIssuer;
    private final String expectedAudience;
    private final long clockSkewSeconds;
    private final Clock clock;
    private final ConcurrentHashMap<String, Long> seenJtis = new ConcurrentHashMap<>();

    public GrpcJwtTokenVerifier(
            String publicKeyPath, String expectedIssuer, String expectedAudience, long clockSkewSeconds) {
        this(
                () -> PemKeyLoader.loadPublicKey(publicKeyPath),
                expectedIssuer,
                expectedAudience,
                clockSkewSeconds,
                Clock.systemUTC());
    }

    public GrpcJwtTokenVerifier(
            PublicKey publicKey, String expectedIssuer, String expectedAudience, long clockSkewSeconds, Clock clock) {
        this(() -> publicKey, expectedIssuer, expectedAudience, clockSkewSeconds, clock);
    }

    private GrpcJwtTokenVerifier(
            Supplier<PublicKey> publicKeySupplier,
            String expectedIssuer,
            String expectedAudience,
            long clockSkewSeconds,
            Clock clock) {
        if (expectedAudience == null || expectedAudience.isBlank()) {
            throw new IllegalArgumentException("Expected JWT audience must not be blank");
        }
        this.publicKeySupplier = publicKeySupplier;
        this.expectedIssuer = expectedIssuer == null ? null : expectedIssuer.trim();
        this.expectedAudience = expectedAudience.trim();
        this.clockSkewSeconds = Math.max(0L, clockSkewSeconds);
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public void verify(String token) {
        if (token == null || token.isBlank()) {
            throw new GrpcAuthException("Missing JWT token");
        }

        String[] parts = token.split("\\.", -1);
        if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty() || parts[2].isEmpty()) {
            throw new GrpcAuthException("Malformed JWT token");
        }

        PublicKey publicKey = publicKeySupplier.get();
        if (publicKey == null) {
            throw new GrpcAuthException("JWT public key is not configured");
        }

        String expectedAlg = PemKeyLoader.jwtAlgorithmForKey(publicKey);
        Map<String, Object> header = decodeJsonSegment(parts[0], "header");
        Object algObj = header.get("alg");
        if (!(algObj instanceof String alg) || !expectedAlg.equals(alg)) {
            throw new GrpcAuthException("Rejected JWT algorithm: " + algObj);
        }

        byte[] signatureBytes;
        try {
            signatureBytes = BASE64_URL_DECODER.decode(parts[2]);
        } catch (IllegalArgumentException e) {
            throw new GrpcAuthException("Invalid Base64URL signature in JWT", e);
        }

        String signingInput = parts[0] + "." + parts[1];
        verifySignature(publicKey, expectedAlg, signingInput, signatureBytes);

        Map<String, Object> claims = decodeJsonSegment(parts[1], "payload");
        validateClaims(claims);
    }

    private void verifySignature(PublicKey publicKey, String jwtAlg, String signingInput, byte[] signatureBytes) {
        try {
            Signature signature = Signature.getInstance(PemKeyLoader.jcaSignatureAlgorithm(jwtAlg));
            signature.initVerify(publicKey);
            signature.update(signingInput.getBytes(StandardCharsets.UTF_8));
            if (!signature.verify(signatureBytes)) {
                throw new GrpcAuthException("JWT signature verification failed");
            }
        } catch (GrpcAuthException e) {
            throw e;
        } catch (Exception e) {
            throw new GrpcAuthException("Failed to verify JWT signature", e);
        }
    }

    private void validateClaims(Map<String, Object> claims) {
        long now = clock.instant().getEpochSecond();

        Long exp = getLongClaim(claims, "exp");
        Long iat = getLongClaim(claims, "iat");
        if (exp == null || iat == null || exp <= iat) {
            throw new GrpcAuthException("JWT missing valid iat/exp claims");
        }
        if (now > exp + clockSkewSeconds) {
            throw new GrpcAuthException("JWT token has expired");
        }
        if (iat > now + clockSkewSeconds) {
            throw new GrpcAuthException("JWT token issued in the future");
        }

        if (expectedIssuer != null && !expectedIssuer.isEmpty()) {
            Object iss = claims.get("iss");
            if (!expectedIssuer.equals(iss)) {
                throw new GrpcAuthException("JWT issuer mismatch");
            }
        }

        if (!expectedAudience.equals(claims.get("aud"))) {
            throw new GrpcAuthException("JWT audience mismatch");
        }

        Object jtiObj = claims.get("jti");
        if (!(jtiObj instanceof String jti) || jti.isBlank()) {
            throw new GrpcAuthException("JWT missing jti claim");
        }

        pruneExpiredJtis(now);
        Long previous = seenJtis.putIfAbsent(jti, exp);
        if (previous != null) {
            throw new GrpcAuthException("JWT token replay detected");
        }
    }

    private void pruneExpiredJtis(long now) {
        if (seenJtis.size() >= PRUNE_THRESHOLD) {
            seenJtis.entrySet().removeIf(entry -> now > entry.getValue() + clockSkewSeconds);
        }
    }

    private Map<String, Object> decodeJsonSegment(String base64Url, String name) {
        try {
            String json = new String(BASE64_URL_DECODER.decode(base64Url), StandardCharsets.UTF_8);
            return GrpcJwtJson.parseFlatObject(json);
        } catch (GrpcAuthException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw new GrpcAuthException("Invalid Base64URL encoding in JWT " + name, e);
        }
    }

    private Long getLongClaim(Map<String, Object> claims, String key) {
        Object value = claims.get(key);
        if (value instanceof Long l) {
            return l;
        }
        return null;
    }
}
