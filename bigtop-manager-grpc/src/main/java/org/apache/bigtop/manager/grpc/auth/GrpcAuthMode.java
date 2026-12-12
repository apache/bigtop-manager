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

import java.util.Locale;

public enum GrpcAuthMode {
    JWT("jwt"),
    MTLS("mtls");

    private final String configValue;

    GrpcAuthMode(String configValue) {
        this.configValue = configValue;
    }

    public String getConfigValue() {
        return configValue;
    }

    public boolean isJwt() {
        return this == JWT;
    }

    public boolean isMtls() {
        return this == MTLS;
    }

    public static GrpcAuthMode fromString(String value) {
        if (value == null || value.isBlank()) {
            return JWT;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        for (GrpcAuthMode mode : values()) {
            if (mode.configValue.equals(normalized)) {
                return mode;
            }
        }
        throw new IllegalArgumentException(
                "Unsupported gRPC auth mode: '" + value + "'. Supported modes are: jwt, mtls");
    }
}
