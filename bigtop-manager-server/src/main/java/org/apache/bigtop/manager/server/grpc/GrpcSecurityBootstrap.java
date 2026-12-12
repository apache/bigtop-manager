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
package org.apache.bigtop.manager.server.grpc;

import org.apache.bigtop.manager.grpc.auth.BaseGrpcSecurityProperties;
import org.apache.bigtop.manager.grpc.auth.GrpcAuthException;
import org.apache.bigtop.manager.grpc.auth.GrpcAuthMode;
import org.apache.bigtop.manager.grpc.auth.GrpcPkiUtils;

import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Bootstraps missing Server gRPC security credentials in {@code certs-dir} on startup when
 * {@code bigtop-manager.security.grpc.auto-generate-certs} is enabled (default {@code true}).
 * Existing files are never overwritten, preserving externally managed PKI setups.
 */
@Slf4j
@Component
public class GrpcSecurityBootstrap {

    private static final String DEFAULT_CA_CN = "bigtop-manager-ca";
    private static final String DEFAULT_SERVER_CLIENT_CN = "bigtop-manager-server";

    private final GrpcClientProperties properties;

    public GrpcSecurityBootstrap(GrpcClientProperties properties) {
        this.properties = properties;
    }

    @PostConstruct
    public void ensureCredentials() {
        ensureCredentials(properties);
    }

    public static void ensureCredentials(GrpcClientProperties properties) {
        if (properties == null || !properties.isAutoGenerateCerts()) {
            return;
        }
        String certsDirStr = properties.getCertsDir();
        if (certsDirStr == null || certsDirStr.isBlank()) {
            return;
        }

        GrpcAuthMode mode = properties.resolveMode();
        Path certsDir = Path.of(certsDirStr.trim()).toAbsolutePath().normalize();

        try {
            Files.createDirectories(certsDir);

            if (mode.isJwt() && properties.resolveJwtPrivateKeyPath() == null) {
                Path privPath = certsDir.resolve(BaseGrpcSecurityProperties.DEFAULT_JWT_PRIVATE_KEY_FILE);
                Path pubPath = certsDir.resolve(BaseGrpcSecurityProperties.DEFAULT_JWT_PUBLIC_KEY_FILE);
                GrpcPkiUtils.PemKeyPair kp = GrpcPkiUtils.generateEd25519JwtKeyPair();
                GrpcPkiUtils.writePemFile(privPath, kp.privateKeyPem(), true);
                GrpcPkiUtils.writePemFile(pubPath, kp.publicKeyPem(), false);
                log.info("Auto-generated Ed25519 gRPC JWT keypair in {}", certsDir);
            }

            if (properties.resolveTrustCertCollectionPath() == null) {
                Path caCertPath = certsDir.resolve(BaseGrpcSecurityProperties.DEFAULT_CA_CERT_FILE);
                Path caKeyPath = certsDir.resolve(BaseGrpcSecurityProperties.DEFAULT_CA_KEY_FILE);
                GrpcPkiUtils.PemCertKeyPair ca = GrpcPkiUtils.generateSelfSignedCa(DEFAULT_CA_CN);
                GrpcPkiUtils.writePemFile(caCertPath, ca.certPem(), false);
                GrpcPkiUtils.writePemFile(caKeyPath, ca.privateKeyPem(), true);
                log.info("Auto-generated self-signed gRPC CA certificate in {}", certsDir);
            }

            if (mode == GrpcAuthMode.MTLS
                    && properties.resolveClientCertChainPath() == null
                    && properties.resolveClientPrivateKeyPath() == null) {
                String caCertPath = properties.resolveTrustCertCollectionPath();
                String caKeyPath = properties.resolveCaPrivateKeyPath();
                if (caCertPath != null && caKeyPath != null) {
                    Path clientCertPath = certsDir.resolve(BaseGrpcSecurityProperties.DEFAULT_SERVER_CLIENT_CERT_FILE);
                    Path clientKeyPath = certsDir.resolve(BaseGrpcSecurityProperties.DEFAULT_SERVER_CLIENT_KEY_FILE);
                    GrpcPkiUtils.PemCertKeyPair clientCert =
                            GrpcPkiUtils.issueClientCertificate(caCertPath, caKeyPath, DEFAULT_SERVER_CLIENT_CN);
                    GrpcPkiUtils.writePemFile(clientCertPath, clientCert.certPem(), false);
                    GrpcPkiUtils.writePemFile(clientKeyPath, clientCert.privateKeyPem(), true);
                    log.info("Auto-generated gRPC mTLS server-client certificate in {}", certsDir);
                }
            }
        } catch (IOException e) {
            throw new GrpcAuthException("Failed to auto-generate gRPC security credentials in " + certsDir, e);
        }
    }
}
