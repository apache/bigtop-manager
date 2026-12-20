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
package org.apache.bigtop.manager.server.utils;

import org.apache.bigtop.manager.server.config.JwtProperties;

import org.junit.jupiter.api.Test;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTDecodeException;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;

import java.util.Calendar;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class JWTUtilsTest {

    private static final String TEST_SECRET = "unit-test-jwt-secret-0123456789abcdef";

    private static JWTUtils newJwtUtilsWithSecret(String secret) {
        JwtProperties props = new JwtProperties();
        props.setSecret(secret);
        props.setIssuer("bigtop-manager");
        props.setAudience("bigtop-manager");
        props.setExpirationDays(7);
        return new JWTUtils(props);
    }

    private static JWTUtils newJwtUtilsWithConfiguredSecret() {
        return newJwtUtilsWithSecret(TEST_SECRET);
    }

    @Test
    public void testGenerateTokenNormal() {
        JWTUtils jwtUtils = newJwtUtilsWithConfiguredSecret();

        Long id = 1L;
        String username = "testUser";
        Integer tokenVersion = 1;
        String token = jwtUtils.generateToken(id, username, tokenVersion);
        assertNotNull(token);

        DecodedJWT decodedJWT = jwtUtils.resolveToken(token);
        assertEquals(id, decodedJWT.getClaim(JWTUtils.CLAIM_ID).asLong());
        assertEquals(username, decodedJWT.getClaim(JWTUtils.CLAIM_USERNAME).asString());
        assertEquals(
                tokenVersion, decodedJWT.getClaim(JWTUtils.CLAIM_TOKEN_VERSION).asInt());
    }

    @Test
    public void testResolveTokenExpired() {
        JWTUtils jwtUtils = newJwtUtilsWithConfiguredSecret();

        Long id = 2L;
        String username = "expiredUser";
        Calendar calendar = Calendar.getInstance();
        calendar.add(Calendar.HOUR_OF_DAY, -1);
        Date date = calendar.getTime();

        String token = JWT.create()
                .withIssuer("bigtop-manager")
                .withAudience("bigtop-manager")
                .withIssuedAt(new Date())
                .withClaim(JWTUtils.CLAIM_ID, id)
                .withClaim(JWTUtils.CLAIM_USERNAME, username)
                .withExpiresAt(date)
                .sign(Algorithm.HMAC256(TEST_SECRET));

        assertThrows(JWTVerificationException.class, () -> jwtUtils.resolveToken(token));
    }

    @Test
    public void testResolveTokenIllegal() {
        JWTUtils jwtUtils = newJwtUtilsWithConfiguredSecret();

        String illegalToken =
                "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIiwibmFtZSI6IkpvaG4gRG9lIiwiaWF0IjoxNTE2MjM5MDIyfQ.SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c";
        assertThrows(JWTVerificationException.class, () -> jwtUtils.resolveToken(illegalToken));
    }

    @Test
    public void testResolveTokenWrongFormat() {
        JWTUtils jwtUtils = newJwtUtilsWithConfiguredSecret();

        String wrongFormatToken = "wrong_format_token";
        assertThrows(JWTDecodeException.class, () -> jwtUtils.resolveToken(wrongFormatToken));
    }

    @Test
    public void testGenerateTokenUsernameEmpty() {
        JWTUtils jwtUtils = newJwtUtilsWithConfiguredSecret();

        String token = jwtUtils.generateToken(1L, "", 1);
        assertNotNull(token);

        DecodedJWT decodedJWT = jwtUtils.resolveToken(token);
        assertEquals("", decodedJWT.getClaim(JWTUtils.CLAIM_USERNAME).asString());
    }

    @Test
    public void testResolveTokenMissingIatRejected() {
        JWTUtils jwtUtils = newJwtUtilsWithConfiguredSecret();

        String token = JWT.create()
                .withIssuer("bigtop-manager")
                .withAudience("bigtop-manager")
                .withClaim(JWTUtils.CLAIM_ID, 1L)
                .withClaim(JWTUtils.CLAIM_TOKEN_VERSION, 1)
                .withExpiresAt(new Date(System.currentTimeMillis() + 60_000))
                // intentionally no iat
                .sign(Algorithm.HMAC256(TEST_SECRET));

        assertThrows(JWTVerificationException.class, () -> jwtUtils.resolveToken(token));
    }

    @Test
    public void testValidateConfigurationSucceedsWith32ByteSecret() {
        JWTUtils jwtUtils = newJwtUtilsWithSecret("a".repeat(JWTUtils.MIN_SECRET_BYTES));
        assertDoesNotThrow(jwtUtils::validateConfiguration);
    }

    @Test
    public void testValidateConfigurationFailsWhenSecretMissingOrBlank() {
        JWTUtils nullSecret = newJwtUtilsWithSecret(null);
        IllegalStateException nullEx = assertThrows(IllegalStateException.class, nullSecret::validateConfiguration);
        assertTrue(nullEx.getMessage().contains("BIGTOP_MANAGER_JWT_SECRET"));
        assertThrows(IllegalStateException.class, () -> nullSecret.generateToken(1L, "u", 1));

        JWTUtils blankSecret = newJwtUtilsWithSecret("   ");
        assertThrows(IllegalStateException.class, blankSecret::validateConfiguration);
    }

    @Test
    public void testValidateConfigurationFailsWhenSecretTooShort() {
        JWTUtils shortSecret = newJwtUtilsWithSecret("a".repeat(JWTUtils.MIN_SECRET_BYTES - 1));
        IllegalStateException ex = assertThrows(IllegalStateException.class, shortSecret::validateConfiguration);
        assertTrue(ex.getMessage().contains("32 bytes"));
        assertThrows(IllegalStateException.class, () -> shortSecret.generateToken(1L, "u", 1));

        JWTUtils legacySecret = newJwtUtilsWithSecret("r0PGVyvjKOxUBwGt");
        assertThrows(IllegalStateException.class, legacySecret::validateConfiguration);
    }

    @Test
    public void testLegacyHardcodedSecretRejected() {
        JWTUtils jwtUtils = newJwtUtilsWithConfiguredSecret();

        String forgedLegacyToken = JWT.create()
                .withIssuer("bigtop-manager")
                .withAudience("bigtop-manager")
                .withIssuedAt(new Date())
                .withClaim(JWTUtils.CLAIM_ID, 1L)
                .withClaim(JWTUtils.CLAIM_USERNAME, "admin")
                .withClaim(JWTUtils.CLAIM_TOKEN_VERSION, 1)
                .withExpiresAt(new Date(System.currentTimeMillis() + 60_000))
                .sign(Algorithm.HMAC256("r0PGVyvjKOxUBwGt"));
        assertThrows(JWTVerificationException.class, () -> jwtUtils.resolveToken(forgedLegacyToken));
    }
}
