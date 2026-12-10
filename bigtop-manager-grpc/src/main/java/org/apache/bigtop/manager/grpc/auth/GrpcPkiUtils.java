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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Zero-dependency pure-JDK 17 PKI helper for generating Ed25519 JWT keypairs and X.509 v3
 * CA, Server client, and per-host Agent TLS certificates in PEM format (PKCS#8 private keys).
 */
public final class GrpcPkiUtils {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int RSA_KEY_SIZE = 2048;
    private static final int DEFAULT_VALIDITY_DAYS = 3650;

    // ASN.1 Object Identifiers
    private static final int[] OID_SHA256_WITH_RSA = {1, 2, 840, 113549, 1, 1, 11};
    private static final int[] OID_COMMON_NAME = {2, 5, 4, 3};
    private static final int[] OID_KEY_USAGE = {2, 5, 29, 15};
    private static final int[] OID_SUBJECT_ALT_NAME = {2, 5, 29, 17};
    private static final int[] OID_BASIC_CONSTRAINTS = {2, 5, 29, 19};
    private static final int[] OID_EXT_KEY_USAGE = {2, 5, 29, 37};
    private static final int[] OID_EKU_SERVER_AUTH = {1, 3, 6, 1, 5, 5, 7, 3, 1};
    private static final int[] OID_EKU_CLIENT_AUTH = {1, 3, 6, 1, 5, 5, 7, 3, 2};

    private static final DateTimeFormatter UTC_TIME_FMT =
            DateTimeFormatter.ofPattern("yyMMddHHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter GENERALIZED_TIME_FMT =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss'Z'").withZone(ZoneOffset.UTC);

    private GrpcPkiUtils() {}

    public record PemKeyPair(String privateKeyPem, String publicKeyPem) {}

    public record PemCertKeyPair(String certPem, String privateKeyPem) {}

    public static PemKeyPair generateEd25519JwtKeyPair() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("Ed25519");
            KeyPair kp = kpg.generateKeyPair();
            return new PemKeyPair(
                    toPem("PRIVATE KEY", kp.getPrivate().getEncoded()),
                    toPem("PUBLIC KEY", kp.getPublic().getEncoded()));
        } catch (GeneralSecurityException e) {
            throw new GrpcAuthException("Failed to generate Ed25519 JWT keypair", e);
        }
    }

    public static PemCertKeyPair generateSelfSignedCa(String commonName) {
        try {
            KeyPair caKeyPair = generateRsaKeyPair();
            byte[] certDer = buildSignedCertificate(
                    commonName,
                    commonName,
                    caKeyPair.getPublic(),
                    caKeyPair.getPrivate(),
                    true,
                    null,
                    List.of(),
                    DEFAULT_VALIDITY_DAYS);
            return new PemCertKeyPair(
                    toPem("CERTIFICATE", certDer),
                    toPem("PRIVATE KEY", caKeyPair.getPrivate().getEncoded()));
        } catch (GeneralSecurityException | IOException e) {
            throw new GrpcAuthException("Failed to generate self-signed CA certificate", e);
        }
    }

    public static PemCertKeyPair issueClientCertificate(String caCertPath, String caKeyPath, String commonName) {
        try {
            X509Certificate caCert = loadX509Certificate(caCertPath);
            PrivateKey caKey = PemKeyLoader.loadPrivateKey(caKeyPath);
            String issuerCn = extractCommonName(caCert);

            KeyPair keyPair = generateRsaKeyPair();
            byte[] certDer = buildSignedCertificate(
                    issuerCn,
                    commonName,
                    keyPair.getPublic(),
                    caKey,
                    false,
                    OID_EKU_CLIENT_AUTH,
                    List.of(),
                    DEFAULT_VALIDITY_DAYS);
            return new PemCertKeyPair(
                    toPem("CERTIFICATE", certDer),
                    toPem("PRIVATE KEY", keyPair.getPrivate().getEncoded()));
        } catch (GeneralSecurityException | IOException e) {
            throw new GrpcAuthException("Failed to issue client certificate for CN=" + commonName, e);
        }
    }

    public static PemCertKeyPair issueAgentCertificate(String caCertPath, String caKeyPath, String hostname) {
        if (hostname == null || hostname.isBlank()) {
            throw new GrpcAuthException("Agent hostname must not be blank when issuing TLS certificate");
        }
        String trimmedHost = hostname.trim();
        try {
            X509Certificate caCert = loadX509Certificate(caCertPath);
            PrivateKey caKey = PemKeyLoader.loadPrivateKey(caKeyPath);
            String issuerCn = extractCommonName(caCert);

            Set<String> sans = new LinkedHashSet<>();
            sans.add(trimmedHost);
            sans.add("localhost");
            sans.add("127.0.0.1");

            KeyPair keyPair = generateRsaKeyPair();
            byte[] certDer = buildSignedCertificate(
                    issuerCn,
                    trimmedHost,
                    keyPair.getPublic(),
                    caKey,
                    false,
                    OID_EKU_SERVER_AUTH,
                    new ArrayList<>(sans),
                    DEFAULT_VALIDITY_DAYS);
            return new PemCertKeyPair(
                    toPem("CERTIFICATE", certDer),
                    toPem("PRIVATE KEY", keyPair.getPrivate().getEncoded()));
        } catch (GeneralSecurityException | IOException e) {
            throw new GrpcAuthException("Failed to issue agent certificate for host=" + trimmedHost, e);
        }
    }

    public static void writePemFile(Path path, String content, boolean ownerOnly) throws IOException {
        Path parent = path.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(path, content, StandardCharsets.UTF_8);
        try {
            Set<PosixFilePermission> perms = ownerOnly
                    ? EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
                    : EnumSet.of(
                            PosixFilePermission.OWNER_READ,
                            PosixFilePermission.OWNER_WRITE,
                            PosixFilePermission.GROUP_READ,
                            PosixFilePermission.OTHERS_READ);
            Files.setPosixFilePermissions(path, perms);
        } catch (UnsupportedOperationException ignored) {
            // Non-POSIX filesystems (e.g. Windows)
        }
    }

    private static KeyPair generateRsaKeyPair() throws GeneralSecurityException {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(RSA_KEY_SIZE, SECURE_RANDOM);
        return kpg.generateKeyPair();
    }

    private static X509Certificate loadX509Certificate(String certPath) throws GeneralSecurityException, IOException {
        try (InputStream is = Files.newInputStream(Path.of(certPath))) {
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            return (X509Certificate) cf.generateCertificate(is);
        }
    }

    private static String extractCommonName(X509Certificate cert) {
        String dn = cert.getSubjectX500Principal().getName();
        for (String part : dn.split(",")) {
            String trimmed = part.trim();
            if (trimmed.regionMatches(true, 0, "CN=", 0, 3)) {
                return trimmed.substring(3).trim();
            }
        }
        return "bigtop-manager-ca";
    }

    private static byte[] buildSignedCertificate(
            String issuerCn,
            String subjectCn,
            PublicKey subjectPublicKey,
            PrivateKey signingKey,
            boolean isCa,
            int[] extKeyUsageOid,
            List<String> sanEntries,
            int validityDays)
            throws GeneralSecurityException, IOException {

        Instant now = Instant.now().minus(5, ChronoUnit.MINUTES);
        Instant notAfter = now.plus(validityDays, ChronoUnit.DAYS);
        BigInteger serial = new BigInteger(128, SECURE_RANDOM).abs();
        if (serial.equals(BigInteger.ZERO)) {
            serial = BigInteger.ONE;
        }

        byte[] algId = derSequence(derOid(OID_SHA256_WITH_RSA), derNull());

        ByteArrayOutputStream tbs = new ByteArrayOutputStream();
        // [0] EXPLICIT Version (v3 = 2)
        tbs.write(derExplicitTag(0, derInteger(BigInteger.TWO)));
        // SerialNumber
        tbs.write(derInteger(serial));
        // Signature AlgorithmIdentifier
        tbs.write(algId);
        // Issuer
        tbs.write(derName(issuerCn));
        // Validity
        tbs.write(derSequence(derTime(now), derTime(notAfter)));
        // Subject
        tbs.write(derName(subjectCn));
        // SubjectPublicKeyInfo (already DER-encoded by JDK)
        tbs.write(subjectPublicKey.getEncoded());

        // [3] EXPLICIT Extensions
        ByteArrayOutputStream exts = new ByteArrayOutputStream();
        // BasicConstraints (critical)
        byte[] bcValue = isCa ? derSequence(derBoolean(true)) : derSequence();
        exts.write(derExtension(OID_BASIC_CONSTRAINTS, true, bcValue));

        // KeyUsage (critical)
        byte[] kuValue = isCa ? derKeyUsage(0x06) : derKeyUsage(0xA0);
        exts.write(derExtension(OID_KEY_USAGE, true, kuValue));

        // ExtendedKeyUsage
        if (extKeyUsageOid != null) {
            exts.write(derExtension(OID_EXT_KEY_USAGE, false, derSequence(derOid(extKeyUsageOid))));
        }

        // SubjectAlternativeName
        if (sanEntries != null && !sanEntries.isEmpty()) {
            exts.write(derExtension(OID_SUBJECT_ALT_NAME, false, derSanSequence(sanEntries)));
        }

        tbs.write(derExplicitTag(3, derSequence(exts.toByteArray())));
        byte[] tbsBytes = derSequence(tbs.toByteArray());

        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(signingKey, SECURE_RANDOM);
        sig.update(tbsBytes);
        byte[] signatureBytes = sig.sign();

        return derSequence(tbsBytes, algId, derBitString(signatureBytes));
    }

    private static byte[] derExtension(int[] oid, boolean critical, byte[] extnValue) throws IOException {
        if (critical) {
            return derSequence(derOid(oid), derBoolean(true), derOctetString(extnValue));
        }
        return derSequence(derOid(oid), derOctetString(extnValue));
    }

    private static byte[] derKeyUsage(int bitsByte) throws IOException {
        // Count trailing unused bits in the single-byte KeyUsage bitstring
        int unused = 0;
        int v = bitsByte & 0xFF;
        if (v != 0) {
            while ((v & 1) == 0) {
                unused++;
                v >>= 1;
            }
        }
        return derTag(0x03, new byte[] {(byte) unused, (byte) bitsByte});
    }

    private static byte[] derSanSequence(List<String> sanEntries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (String entry : sanEntries) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            byte[] ipBytes = tryParseIpAddress(entry);
            if (ipBytes != null) {
                // [7] IMPLICIT OCTET STRING (iPAddress)
                out.write(derTag(0x87, ipBytes));
            } else {
                // [2] IMPLICIT IA5String (dNSName)
                out.write(derTag(0x82, entry.getBytes(StandardCharsets.US_ASCII)));
            }
        }
        return derSequence(out.toByteArray());
    }

    private static byte[] tryParseIpAddress(String value) {
        // Strict numeric IPv4 / IPv6 check without triggering DNS lookup
        if (value.matches("^\\d{1,3}(\\.\\d{1,3}){3}$") || value.contains(":")) {
            try {
                return InetAddress.getByName(value).getAddress();
            } catch (Exception ignored) {
                return null;
            }
        }
        return null;
    }

    private static byte[] derName(String commonName) throws IOException {
        byte[] atv = derSequence(derOid(OID_COMMON_NAME), derUtf8String(commonName));
        byte[] rdn = derTag(0x31, atv);
        return derSequence(rdn);
    }

    private static byte[] derTime(Instant instant) throws IOException {
        int year = instant.atZone(ZoneOffset.UTC).getYear();
        if (year >= 1950 && year <= 2049) {
            return derTag(0x17, UTC_TIME_FMT.format(instant).getBytes(StandardCharsets.US_ASCII));
        }
        return derTag(0x18, GENERALIZED_TIME_FMT.format(instant).getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] derUtf8String(String value) throws IOException {
        return derTag(0x0C, value.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] derBoolean(boolean value) throws IOException {
        return derTag(0x01, new byte[] {(byte) (value ? 0xFF : 0x00)});
    }

    private static byte[] derInteger(BigInteger value) throws IOException {
        return derTag(0x02, value.toByteArray());
    }

    private static byte[] derBitString(byte[] bytes) throws IOException {
        byte[] content = new byte[bytes.length + 1];
        content[0] = 0;
        System.arraycopy(bytes, 0, content, 1, bytes.length);
        return derTag(0x03, content);
    }

    private static byte[] derOctetString(byte[] bytes) throws IOException {
        return derTag(0x04, bytes);
    }

    private static byte[] derNull() {
        return new byte[] {0x05, 0x00};
    }

    private static byte[] derOid(int[] oid) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(oid[0] * 40 + oid[1]);
        for (int i = 2; i < oid.length; i++) {
            int val = oid[i];
            if (val < 128) {
                out.write(val);
            } else {
                byte[] buf = new byte[5];
                int idx = 4;
                buf[idx--] = (byte) (val & 0x7F);
                val >>>= 7;
                while (val > 0) {
                    buf[idx--] = (byte) ((val & 0x7F) | 0x80);
                    val >>>= 7;
                }
                out.write(buf, idx + 1, 4 - idx);
            }
        }
        return derTag(0x06, out.toByteArray());
    }

    private static byte[] derExplicitTag(int tagNumber, byte[] content) throws IOException {
        return derTag(0xA0 | tagNumber, content);
    }

    private static byte[] derSequence(byte[]... elements) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] el : elements) {
            out.write(el);
        }
        return derTag(0x30, out.toByteArray());
    }

    private static byte[] derTag(int tag, byte[] content) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        int len = content.length;
        if (len < 128) {
            out.write(len);
        } else if (len < 256) {
            out.write(0x81);
            out.write(len);
        } else if (len < 65536) {
            out.write(0x82);
            out.write((len >> 8) & 0xFF);
            out.write(len & 0xFF);
        } else {
            out.write(0x83);
            out.write((len >> 16) & 0xFF);
            out.write((len >> 8) & 0xFF);
            out.write(len & 0xFF);
        }
        out.write(content);
        return out.toByteArray();
    }

    private static String toPem(String type, byte[] der) {
        String base64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(der);
        return "-----BEGIN " + type + "-----\n" + base64 + "\n-----END " + type + "-----\n";
    }
}
