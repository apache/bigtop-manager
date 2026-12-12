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
package org.apache.bigtop.manager.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import lombok.Data;

@Data
@ConfigurationProperties(prefix = "bigtop-manager.security.jwt")
public class JwtProperties {

    /**
     * JWT signing secret.
     * <p>
     * Must be configured (e.g. via {@code BIGTOP_MANAGER_JWT_SECRET}) with at least 32 bytes (256 bits) for HS256.
     */
    private String secret;

    /** Issuer to embed and to require during verification. */
    private String issuer = "bigtop-manager";

    /** Audience to embed and to require during verification. */
    private String audience = "bigtop-manager";

    /** Token validity period in days. */
    private int expirationDays = 7;
}
