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

import io.grpc.Metadata;

public final class GrpcAuthConstants {

    public static final Metadata.Key<String> AUTHORIZATION_HEADER =
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    public static final String BEARER_PREFIX = "Bearer ";

    public static final String DEFAULT_ISSUER = "bigtop-manager-server";

    public static final long DEFAULT_TTL_SECONDS = 60L;

    public static final long DEFAULT_CLOCK_SKEW_SECONDS = 30L;

    public static final String ALG_EDDSA = "EdDSA";

    public static final String ALG_RS256 = "RS256";

    private GrpcAuthConstants() {}
}
