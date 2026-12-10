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

import lombok.Data;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Shared gRPC security configuration properties used by both Server and Agent.
 * Supports convention-over-configuration via {@code certsDir} with optional explicit file path overrides.
 */
@Data
public class BaseGrpcSecurityProperties {

    public static final String DEFAULT_JWT_PRIVATE_KEY_FILE = "jwt-private.pem";
    public static final String DEFAULT_JWT_PUBLIC_KEY_FILE = "jwt-public.pem";
    public static final String DEFAULT_CA_CERT_FILE = "ca.crt";
    public static final String DEFAULT_SERVER_CLIENT_CERT_FILE = "server-client.crt";
    public static final String DEFAULT_SERVER_CLIENT_KEY_FILE = "server-client.key";
    public static final String DEFAULT_AGENT_CERT_FILE = "agent.crt";
    public static final String DEFAULT_AGENT_KEY_FILE = "agent.key";

    /**
     * gRPC security mode:
     * <ul>
     *     <li>{@code jwt-notls}: asymmetric short-lived JWT without TLS (dev/isolated networks)</li>
     *     <li>{@code jwt}: asymmetric short-lived JWT with one-way TLS (recommended production default)</li>
     *     <li>{@code mtls}: mutual TLS with client certificate authentication</li>
     * </ul>
     */
    private String mode = GrpcAuthMode.JWT.getConfigValue();

    /**
     * Convention directory containing keys and certificates (e.g. /etc/bigtop-manager/certs).
     * Explicit file paths under {@code jwt.*} or {@code tls.*} take precedence when set.
     */
    private String certsDir;

    public GrpcAuthMode resolveMode() {
        return GrpcAuthMode.fromString(mode);
    }

    public boolean isTlsEnabled() {
        return resolveMode().isTlsEnabled();
    }

    /**
     * Resolves a credential file path: returns {@code explicitPath} if non-blank; otherwise checks
     * {@code <certsDir>/<defaultFilename>} when {@code certsDir} is configured and the file exists.
     */
    protected String resolveCertFile(String explicitPath, String defaultFilename) {
        if (explicitPath != null && !explicitPath.isBlank()) {
            return explicitPath.trim();
        }
        if (certsDir != null && !certsDir.isBlank()) {
            Path candidate = Path.of(certsDir.trim()).resolve(defaultFilename);
            if (Files.isRegularFile(candidate)) {
                return candidate.toAbsolutePath().normalize().toString();
            }
        }
        return null;
    }
}
