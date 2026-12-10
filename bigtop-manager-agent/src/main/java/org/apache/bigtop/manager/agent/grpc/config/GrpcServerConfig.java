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

import org.apache.bigtop.manager.agent.grpc.interceptor.AuthInterceptor;
import org.apache.bigtop.manager.agent.grpc.interceptor.TaskInterceptor;
import org.apache.bigtop.manager.grpc.auth.GrpcAuthMode;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.grpc.ServerBuilder;
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.netty.shaded.io.netty.handler.ssl.ClientAuth;
import io.grpc.netty.shaded.io.netty.handler.ssl.SslContext;
import io.grpc.netty.shaded.io.netty.handler.ssl.SslContextBuilder;
import lombok.extern.slf4j.Slf4j;
import net.devh.boot.grpc.server.serverfactory.GrpcServerConfigurer;

import javax.net.ssl.SSLException;
import java.io.File;

@Slf4j
@Configuration
@EnableConfigurationProperties(GrpcSecurityProperties.class)
public class GrpcServerConfig {

    @Bean
    public AuthInterceptor authInterceptor(GrpcSecurityProperties securityProperties) {
        return new AuthInterceptor(securityProperties);
    }

    @Bean
    public GrpcServerConfigurer configurer(AuthInterceptor authInterceptor, GrpcSecurityProperties securityProperties) {
        return serverBuilder -> {
            configureTls(serverBuilder, securityProperties);
            // In gRPC ServerBuilder, the last added interceptor runs outermost (first).
            serverBuilder.intercept(new TaskInterceptor()).intercept(authInterceptor);
        };
    }

    static void configureTls(ServerBuilder<?> serverBuilder, GrpcSecurityProperties securityProperties) {
        GrpcAuthMode authMode = securityProperties.resolveMode();
        boolean tlsEnabled = authMode.isTlsEnabled();
        String certChainPath = securityProperties.resolveCertChainPath();
        String privateKeyPath = securityProperties.resolvePrivateKeyPath();
        String trustCertCollectionPath = securityProperties.resolveTrustCertCollectionPath();

        if (!tlsEnabled) {
            log.warn("Agent gRPC mode is 'jwt-notls' (TLS disabled); use 'jwt' or 'mtls' in production.");
            return;
        }

        if (authMode.isMtls()
                && (isBlank(certChainPath) || isBlank(privateKeyPath) || isBlank(trustCertCollectionPath))) {
            throw new IllegalStateException("Agent gRPC 'mtls' mode requires agent.crt, agent.key, and ca.crt "
                    + "(under certs-dir or explicit tls.* paths)");
        }

        if (isBlank(certChainPath) || isBlank(privateKeyPath)) {
            throw new IllegalStateException("Agent gRPC '" + authMode.getConfigValue()
                    + "' mode requires agent.crt and agent.key (under certs-dir or explicit tls.* paths)");
        }

        if (!(serverBuilder instanceof NettyServerBuilder nettyServerBuilder)) {
            throw new IllegalStateException("Expected NettyServerBuilder for gRPC TLS configuration, got: "
                    + serverBuilder.getClass().getName());
        }

        try {
            SslContextBuilder sslBuilder = GrpcSslContexts.forServer(new File(certChainPath), new File(privateKeyPath));
            if (authMode.isMtls()) {
                sslBuilder.trustManager(new File(trustCertCollectionPath)).clientAuth(ClientAuth.REQUIRE);
            } else if (!isBlank(trustCertCollectionPath)) {
                sslBuilder.trustManager(new File(trustCertCollectionPath)).clientAuth(ClientAuth.NONE);
            } else {
                sslBuilder.clientAuth(ClientAuth.NONE);
            }
            SslContext sslContext = sslBuilder.build();
            nettyServerBuilder.sslContext(sslContext);
            log.info(
                    "Agent gRPC TLS enabled (mode={}, clientAuth={})",
                    authMode.getConfigValue(),
                    authMode.isMtls() ? ClientAuth.REQUIRE : ClientAuth.NONE);
        } catch (SSLException e) {
            throw new IllegalStateException("Failed to initialize agent gRPC TLS context", e);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
