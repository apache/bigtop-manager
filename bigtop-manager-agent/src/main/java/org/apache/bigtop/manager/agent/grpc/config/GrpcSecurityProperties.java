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
package org.apache.bigtop.manager.agent.grpc.config;

import org.apache.bigtop.manager.grpc.auth.BaseGrpcSecurityProperties;
import org.apache.bigtop.manager.grpc.auth.GrpcAuthConstants;

import org.springframework.boot.context.properties.ConfigurationProperties;

import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.ArrayList;
import java.util.List;

@Data
@EqualsAndHashCode(callSuper = true)
@ConfigurationProperties(prefix = "bigtop-manager.security.grpc")
public class GrpcSecurityProperties extends BaseGrpcSecurityProperties {

    private Jwt jwt = new Jwt();

    private Mtls mtls = new Mtls();

    private Tls tls = new Tls();

    public String resolveJwtPublicKeyPath() {
        return resolveCertFile(jwt != null ? jwt.getPublicKeyPath() : null, DEFAULT_JWT_PUBLIC_KEY_FILE);
    }

    public String resolveCertChainPath() {
        return resolveCertFile(tls != null ? tls.getCertChainPath() : null, DEFAULT_AGENT_CERT_FILE);
    }

    public String resolvePrivateKeyPath() {
        return resolveCertFile(tls != null ? tls.getPrivateKeyPath() : null, DEFAULT_AGENT_KEY_FILE);
    }

    public String resolveTrustCertCollectionPath() {
        return resolveCertFile(tls != null ? tls.getTrustCertCollectionPath() : null, DEFAULT_CA_CERT_FILE);
    }

    @Data
    public static class Jwt {
        /**
         * Optional override for PEM-encoded X.509 public key (defaults to {@code <certs-dir>/jwt-public.pem}).
         */
        private String publicKeyPath;

        private String issuer = GrpcAuthConstants.DEFAULT_ISSUER;

        /**
         * Optional expected audience claim (e.g. this agent's hostname).
         */
        private String audience;

        private long clockSkewSeconds = GrpcAuthConstants.DEFAULT_CLOCK_SKEW_SECONDS;
    }

    @Data
    public static class Mtls {
        /**
         * Optional allowlist of client certificate Common Names (CN) permitted in mTLS mode.
         */
        private List<String> allowedClientCns = new ArrayList<>();
    }

    @Data
    public static class Tls {
        /**
         * Optional override for agent server certificate chain (defaults to {@code <certs-dir>/agent.crt}).
         */
        private String certChainPath;

        /**
         * Optional override for PKCS#8 agent server private key (defaults to {@code <certs-dir>/agent.key}).
         */
        private String privateKeyPath;

        /**
         * Optional override for CA certificate collection (defaults to {@code <certs-dir>/ca.crt}).
         */
        private String trustCertCollectionPath;
    }
}
