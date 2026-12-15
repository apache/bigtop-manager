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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class GrpcJwtAuthTest {

    @Test
    public void testEd25519SignAndVerify() throws Exception {
        KeyPair keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Clock clock = Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC);

        GrpcJwtTokenProvider provider =
                new GrpcJwtTokenProvider(keyPair.getPrivate(), GrpcAuthConstants.DEFAULT_ISSUER, 60, clock);
        GrpcJwtTokenVerifier verifier =
                new GrpcJwtTokenVerifier(keyPair.getPublic(), GrpcAuthConstants.DEFAULT_ISSUER, "agent-1", 30, clock);

        String token = provider.generateToken("agent-1");
        assertDoesNotThrow(() -> verifier.verify(token));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "agent-2")
    public void testRejectsMissingOrMismatchedAudience(String tokenAudience) throws Exception {
        KeyPair keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Clock clock = Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC);
        GrpcJwtTokenProvider provider =
                new GrpcJwtTokenProvider(keyPair.getPrivate(), GrpcAuthConstants.DEFAULT_ISSUER, 60, clock);
        GrpcJwtTokenVerifier verifier =
                new GrpcJwtTokenVerifier(keyPair.getPublic(), GrpcAuthConstants.DEFAULT_ISSUER, "agent-1", 30, clock);

        String token = provider.generateToken(tokenAudience);
        assertEquals(
                "JWT audience mismatch",
                assertThrows(GrpcAuthException.class, () -> verifier.verify(token))
                        .getMessage());
    }

    @Test
    public void testRsaSignAndVerify() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair keyPair = kpg.generateKeyPair();
        Clock clock = Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC);

        GrpcJwtTokenProvider provider =
                new GrpcJwtTokenProvider(keyPair.getPrivate(), GrpcAuthConstants.DEFAULT_ISSUER, 60, clock);
        GrpcJwtTokenVerifier verifier =
                new GrpcJwtTokenVerifier(keyPair.getPublic(), GrpcAuthConstants.DEFAULT_ISSUER, "agent-2", 30, clock);

        String token = provider.generateToken("agent-2");
        assertDoesNotThrow(() -> verifier.verify(token));
    }

    @Test
    public void testRejectsTamperedToken() throws Exception {
        KeyPair keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Clock clock = Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC);

        GrpcJwtTokenProvider provider =
                new GrpcJwtTokenProvider(keyPair.getPrivate(), GrpcAuthConstants.DEFAULT_ISSUER, 60, clock);
        GrpcJwtTokenVerifier verifier =
                new GrpcJwtTokenVerifier(keyPair.getPublic(), GrpcAuthConstants.DEFAULT_ISSUER, "agent-1", 30, clock);

        String token = provider.generateToken("agent-1");
        String[] parts = token.split("\\.");
        String tamperedPayload = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                        "{\"iss\":\"bigtop-manager-server\",\"aud\":\"agent-1\",\"iat\":1700000000,\"exp\":1700000060,\"jti\":\"x\"}"
                                .getBytes(StandardCharsets.UTF_8));
        String tampered = parts[0] + "." + tamperedPayload + "." + parts[2];

        assertThrows(GrpcAuthException.class, () -> verifier.verify(tampered));
    }

    @Test
    public void testRejectsExpiredToken() throws Exception {
        KeyPair keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Clock issueClock = Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC);
        Clock verifyClock = Clock.fixed(Instant.ofEpochSecond(1_700_000_100L), ZoneOffset.UTC);

        GrpcJwtTokenProvider provider =
                new GrpcJwtTokenProvider(keyPair.getPrivate(), GrpcAuthConstants.DEFAULT_ISSUER, 60, issueClock);
        GrpcJwtTokenVerifier verifier = new GrpcJwtTokenVerifier(
                keyPair.getPublic(), GrpcAuthConstants.DEFAULT_ISSUER, "agent-1", 30, verifyClock);

        String token = provider.generateToken("agent-1");
        assertThrows(GrpcAuthException.class, () -> verifier.verify(token));
    }

    @Test
    public void testRejectsAlgNoneAndAlgorithmMismatch() throws Exception {
        KeyPair edKeyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        KeyPairGenerator rsaGen = KeyPairGenerator.getInstance("RSA");
        rsaGen.initialize(2048);
        KeyPair rsaKeyPair = rsaGen.generateKeyPair();
        Clock clock = Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC);

        GrpcJwtTokenVerifier edVerifier =
                new GrpcJwtTokenVerifier(edKeyPair.getPublic(), GrpcAuthConstants.DEFAULT_ISSUER, "agent-1", 30, clock);

        String noneHeader = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                        "{\"iss\":\"bigtop-manager-server\",\"aud\":\"agent-1\",\"iat\":1700000000,\"exp\":1700000060,\"jti\":\"id1\"}"
                                .getBytes(StandardCharsets.UTF_8));
        assertThrows(GrpcAuthException.class, () -> edVerifier.verify(noneHeader + "." + payload + ".sig"));

        GrpcJwtTokenProvider rsaProvider =
                new GrpcJwtTokenProvider(rsaKeyPair.getPrivate(), GrpcAuthConstants.DEFAULT_ISSUER, 60, clock);
        String rsaToken = rsaProvider.generateToken("agent-1");
        assertThrows(GrpcAuthException.class, () -> edVerifier.verify(rsaToken));
    }

    @Test
    public void testRejectsReplayedJti() throws Exception {
        KeyPair keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Clock clock = Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC);

        GrpcJwtTokenProvider provider =
                new GrpcJwtTokenProvider(keyPair.getPrivate(), GrpcAuthConstants.DEFAULT_ISSUER, 60, clock);
        GrpcJwtTokenVerifier verifier =
                new GrpcJwtTokenVerifier(keyPair.getPublic(), GrpcAuthConstants.DEFAULT_ISSUER, "agent-1", 30, clock);

        String token = provider.generateToken("agent-1");
        assertDoesNotThrow(() -> verifier.verify(token));
        assertThrows(GrpcAuthException.class, () -> verifier.verify(token));
    }

    @Test
    public void testPemKeyLoaderReloadsWhenFileChanges(@TempDir Path tempDir) throws Exception {
        KeyPair kp1 = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        KeyPair kp2 = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();

        Path privFile = tempDir.resolve("jwt-private.pem");
        Path pubFile = tempDir.resolve("jwt-public.pem");
        Files.writeString(privFile, PemKeyLoader.encodePrivateKeyToPem(kp1.getPrivate()), StandardCharsets.UTF_8);
        Files.writeString(pubFile, PemKeyLoader.encodePublicKeyToPem(kp1.getPublic()), StandardCharsets.UTF_8);

        GrpcJwtTokenProvider provider =
                new GrpcJwtTokenProvider(privFile.toString(), GrpcAuthConstants.DEFAULT_ISSUER, 60);
        GrpcJwtTokenVerifier verifier =
                new GrpcJwtTokenVerifier(pubFile.toString(), GrpcAuthConstants.DEFAULT_ISSUER, "agent-1", 30);

        String token1 = provider.generateToken("agent-1");
        assertDoesNotThrow(() -> verifier.verify(token1));

        // Rotate keypair on disk and advance mtime
        Files.writeString(privFile, PemKeyLoader.encodePrivateKeyToPem(kp2.getPrivate()), StandardCharsets.UTF_8);
        Files.writeString(pubFile, PemKeyLoader.encodePublicKeyToPem(kp2.getPublic()), StandardCharsets.UTF_8);
        FileTime newer = FileTime.from(Instant.now().plusSeconds(5));
        Files.setLastModifiedTime(privFile, newer);
        Files.setLastModifiedTime(pubFile, newer);

        String token2 = provider.generateToken("agent-1");
        assertDoesNotThrow(() -> verifier.verify(token2));
    }

    @Test
    public void testResolvePublicKeyPemFromSiblingAndRsaPrivateKey(@TempDir Path tempDir) throws Exception {
        KeyPair edKeyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Path edPriv = tempDir.resolve("jwt-private.pem");
        Path edPub = tempDir.resolve("jwt-public.pem");
        Files.writeString(edPriv, PemKeyLoader.encodePrivateKeyToPem(edKeyPair.getPrivate()), StandardCharsets.UTF_8);
        Files.writeString(edPub, PemKeyLoader.encodePublicKeyToPem(edKeyPair.getPublic()), StandardCharsets.UTF_8);

        String resolvedSibling = PemKeyLoader.resolvePublicKeyPem(null, edPriv.toString());
        assertDoesNotThrow(() -> PemKeyLoader.parsePublicKeyPem(resolvedSibling));

        KeyPairGenerator rsaGen = KeyPairGenerator.getInstance("RSA");
        rsaGen.initialize(2048);
        KeyPair rsaKeyPair = rsaGen.generateKeyPair();
        Path rsaDir = Files.createDirectory(tempDir.resolve("rsa-only"));
        Path rsaPriv = rsaDir.resolve("jwt-private.pem");
        Files.writeString(rsaPriv, PemKeyLoader.encodePrivateKeyToPem(rsaKeyPair.getPrivate()), StandardCharsets.UTF_8);

        String derivedRsaPub = PemKeyLoader.resolvePublicKeyPem(null, rsaPriv.toString());
        assertDoesNotThrow(() -> PemKeyLoader.parsePublicKeyPem(derivedRsaPub));
    }
}
