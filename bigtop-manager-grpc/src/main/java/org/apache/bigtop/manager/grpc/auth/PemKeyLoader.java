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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.Key;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.EdECKey;
import java.security.interfaces.RSAKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class PemKeyLoader {

    private static final String PRIVATE_KEY_HEADER = "-----BEGIN PRIVATE KEY-----";
    private static final String PRIVATE_KEY_FOOTER = "-----END PRIVATE KEY-----";
    private static final String PUBLIC_KEY_HEADER = "-----BEGIN PUBLIC KEY-----";
    private static final String PUBLIC_KEY_FOOTER = "-----END PUBLIC KEY-----";

    private static final Map<Path, CachedKey<PrivateKey>> PRIVATE_KEY_CACHE = new ConcurrentHashMap<>();
    private static final Map<Path, CachedKey<PublicKey>> PUBLIC_KEY_CACHE = new ConcurrentHashMap<>();

    private PemKeyLoader() {}

    public static PrivateKey loadPrivateKey(String filePath) {
        if (filePath == null || filePath.isBlank()) {
            throw new GrpcAuthException("JWT private key path is not configured");
        }
        Path path = Path.of(filePath.trim()).toAbsolutePath().normalize();
        try {
            FileTime lastModified = Files.getLastModifiedTime(path);
            CachedKey<PrivateKey> cached = PRIVATE_KEY_CACHE.get(path);
            if (cached != null && cached.lastModified.equals(lastModified)) {
                return cached.key;
            }
            String pem = Files.readString(path, StandardCharsets.UTF_8);
            PrivateKey key = parsePrivateKeyPem(pem);
            PRIVATE_KEY_CACHE.put(path, new CachedKey<>(lastModified, key));
            return key;
        } catch (IOException e) {
            throw new GrpcAuthException("Failed to read JWT private key file: " + filePath, e);
        }
    }

    public static PublicKey loadPublicKey(String filePath) {
        if (filePath == null || filePath.isBlank()) {
            throw new GrpcAuthException("JWT public key path is not configured");
        }
        Path path = Path.of(filePath.trim()).toAbsolutePath().normalize();
        try {
            FileTime lastModified = Files.getLastModifiedTime(path);
            CachedKey<PublicKey> cached = PUBLIC_KEY_CACHE.get(path);
            if (cached != null && cached.lastModified.equals(lastModified)) {
                return cached.key;
            }
            String pem = Files.readString(path, StandardCharsets.UTF_8);
            PublicKey key = parsePublicKeyPem(pem);
            PUBLIC_KEY_CACHE.put(path, new CachedKey<>(lastModified, key));
            return key;
        } catch (IOException e) {
            throw new GrpcAuthException("Failed to read JWT public key file: " + filePath, e);
        }
    }

    public static PrivateKey parsePrivateKeyPem(String pem) {
        byte[] der = decodePemBlock(pem, PRIVATE_KEY_HEADER, PRIVATE_KEY_FOOTER, "PKCS#8 private key");
        PKCS8EncodedKeySpec spec = new PKCS8EncodedKeySpec(der);
        for (String alg : new String[] {"Ed25519", "RSA"}) {
            try {
                return KeyFactory.getInstance(alg).generatePrivate(spec);
            } catch (InvalidKeySpecException ignored) {
                // Try next supported algorithm
            } catch (Exception e) {
                throw new GrpcAuthException("Failed to parse private key", e);
            }
        }
        throw new GrpcAuthException("Unsupported private key algorithm (expected Ed25519 or RSA in PKCS#8 PEM format)");
    }

    public static PublicKey parsePublicKeyPem(String pem) {
        byte[] der = decodePemBlock(pem, PUBLIC_KEY_HEADER, PUBLIC_KEY_FOOTER, "X.509 public key");
        X509EncodedKeySpec spec = new X509EncodedKeySpec(der);
        for (String alg : new String[] {"Ed25519", "RSA"}) {
            try {
                return KeyFactory.getInstance(alg).generatePublic(spec);
            } catch (InvalidKeySpecException ignored) {
                // Try next supported algorithm
            } catch (Exception e) {
                throw new GrpcAuthException("Failed to parse public key", e);
            }
        }
        throw new GrpcAuthException("Unsupported public key algorithm (expected Ed25519 or RSA in X.509 PEM format)");
    }

    public static String jwtAlgorithmForKey(Key key) {
        if (key instanceof EdECKey
                || "EdDSA".equalsIgnoreCase(key.getAlgorithm())
                || "Ed25519".equalsIgnoreCase(key.getAlgorithm())) {
            return GrpcAuthConstants.ALG_EDDSA;
        }
        if (key instanceof RSAKey || "RSA".equalsIgnoreCase(key.getAlgorithm())) {
            return GrpcAuthConstants.ALG_RS256;
        }
        throw new GrpcAuthException("Unsupported JWT key algorithm: " + key.getAlgorithm());
    }

    public static String jcaSignatureAlgorithm(String jwtAlgorithm) {
        if (GrpcAuthConstants.ALG_EDDSA.equals(jwtAlgorithm)) {
            return "Ed25519";
        }
        if (GrpcAuthConstants.ALG_RS256.equals(jwtAlgorithm)) {
            return "SHA256withRSA";
        }
        throw new GrpcAuthException("Unsupported JWT algorithm: " + jwtAlgorithm);
    }

    public static String encodePrivateKeyToPem(PrivateKey key) {
        return encodePemBlock(PRIVATE_KEY_HEADER, PRIVATE_KEY_FOOTER, key.getEncoded());
    }

    public static String encodePublicKeyToPem(PublicKey key) {
        return encodePemBlock(PUBLIC_KEY_HEADER, PUBLIC_KEY_FOOTER, key.getEncoded());
    }

    public static PublicKey derivePublicKey(PrivateKey privateKey) {
        if (privateKey instanceof RSAPrivateCrtKey rsaPrivateKey) {
            try {
                RSAPublicKeySpec spec =
                        new RSAPublicKeySpec(rsaPrivateKey.getModulus(), rsaPrivateKey.getPublicExponent());
                return KeyFactory.getInstance("RSA").generatePublic(spec);
            } catch (Exception e) {
                throw new GrpcAuthException("Failed to derive RSA public key from private key", e);
            }
        }
        return null;
    }

    /**
     * Resolves a validated X.509 PEM public key for distribution to agents.
     * Checks explicit {@code publicKeyPath}, then a sibling {@code jwt-public.pem} next to {@code privateKeyPath},
     * and finally derives the public key from an RSA private key if available.
     */
    public static String resolvePublicKeyPem(String publicKeyPath, String privateKeyPath) {
        if (publicKeyPath != null && !publicKeyPath.isBlank()) {
            return encodePublicKeyToPem(loadPublicKey(publicKeyPath));
        }
        if (privateKeyPath == null || privateKeyPath.isBlank()) {
            return null;
        }
        Path privPath = Path.of(privateKeyPath.trim()).toAbsolutePath().normalize();
        Path parent = privPath.getParent();
        if (parent != null) {
            Path siblingPub = parent.resolve("jwt-public.pem");
            if (Files.isRegularFile(siblingPub)) {
                return encodePublicKeyToPem(loadPublicKey(siblingPub.toString()));
            }
        }
        PrivateKey privateKey = loadPrivateKey(privateKeyPath);
        PublicKey derived = derivePublicKey(privateKey);
        return derived != null ? encodePublicKeyToPem(derived) : null;
    }

    private static byte[] decodePemBlock(String pem, String header, String footer, String label) {
        if (pem == null) {
            throw new GrpcAuthException("Empty PEM content for " + label);
        }
        int start = pem.indexOf(header);
        int end = pem.indexOf(footer);
        if (start < 0 || end < 0 || end <= start) {
            throw new GrpcAuthException("Invalid PEM format for " + label);
        }
        String base64 = pem.substring(start + header.length(), end).replaceAll("\\s+", "");
        try {
            return Base64.getDecoder().decode(base64);
        } catch (IllegalArgumentException e) {
            throw new GrpcAuthException("Invalid Base64 content in " + label, e);
        }
    }

    private static String encodePemBlock(String header, String footer, byte[] der) {
        String encoded = Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(der);
        return header + "\n" + encoded + "\n" + footer + "\n";
    }

    private record CachedKey<T>(FileTime lastModified, T key) {}
}
