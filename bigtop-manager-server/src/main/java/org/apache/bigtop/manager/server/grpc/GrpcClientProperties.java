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
import org.apache.bigtop.manager.grpc.auth.GrpcAuthConstants;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@Component
@ConfigurationProperties(prefix = "bigtop-manager.security.grpc")
public class GrpcClientProperties extends BaseGrpcSecurityProperties {

    /**
     * Automatically generate missing gRPC keys and self-signed CA/client certificates in {@code certs-dir}
     * on Server startup. Existing files are never overwritten. Set to {@code false} to require externally
     * provisioned PKI files.
     */
    private boolean autoGenerateCerts = true;

    private Jwt jwt = new Jwt();

    private Tls tls = new Tls();

    public String resolveJwtPrivateKeyPath() {
        return resolveCertFile(jwt != null ? jwt.getPrivateKeyPath() : null, DEFAULT_JWT_PRIVATE_KEY_FILE);
    }

    public String resolveJwtPublicKeyPath() {
        return resolveCertFile(jwt != null ? jwt.getPublicKeyPath() : null, DEFAULT_JWT_PUBLIC_KEY_FILE);
    }

    public String resolveTrustCertCollectionPath() {
        return resolveCertFile(tls != null ? tls.getTrustCertCollectionPath() : null, DEFAULT_CA_CERT_FILE);
    }

    public String resolveCaPrivateKeyPath() {
        return resolveCertFile(tls != null ? tls.getCaPrivateKeyPath() : null, DEFAULT_CA_KEY_FILE);
    }

    public String resolveClientCertChainPath() {
        return resolveCertFile(tls != null ? tls.getClientCertChainPath() : null, DEFAULT_SERVER_CLIENT_CERT_FILE);
    }

    public String resolveClientPrivateKeyPath() {
        return resolveCertFile(tls != null ? tls.getClientPrivateKeyPath() : null, DEFAULT_SERVER_CLIENT_KEY_FILE);
    }

    @Data
    public static class Jwt {
        /**
         * Optional override for PEM-encoded PKCS#8 private key (defaults to {@code <certs-dir>/jwt-private.pem}).
         */
        private String privateKeyPath;

        /**
         * Optional override for PEM-encoded X.509 public key distributed to agents during SSH provisioning
         * (defaults to {@code <certs-dir>/jwt-public.pem}, sibling of {@code privateKeyPath}, or derived for RSA).
         */
        private String publicKeyPath;

        private String issuer = GrpcAuthConstants.DEFAULT_ISSUER;

        private long ttlSeconds = GrpcAuthConstants.DEFAULT_TTL_SECONDS;
    }

    @Data
    public static class Tls {
        /**
         * Optional override for CA certificate collection (defaults to {@code <certs-dir>/ca.crt}).
         */
        private String trustCertCollectionPath;

        /**
         * Optional override for CA private key used to auto-issue per-host agent certificates during SSH
         * provisioning (defaults to {@code <certs-dir>/ca.key}). Leave absent when using an external CA.
         */
        private String caPrivateKeyPath;

        /**
         * Optional override for client certificate chain (defaults to {@code <certs-dir>/server-client.crt}).
         */
        private String clientCertChainPath;

        /**
         * Optional override for PKCS#8 client private key (defaults to {@code <certs-dir>/server-client.key}).
         */
        private String clientPrivateKeyPath;

        /**
         * Optional TLS authority override when agent certificates use a shared CN/SAN.
         */
        private String authorityOverride;
    }
}
