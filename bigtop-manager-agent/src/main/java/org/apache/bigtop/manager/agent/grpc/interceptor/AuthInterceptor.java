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
package org.apache.bigtop.manager.agent.grpc.interceptor;

import org.apache.bigtop.manager.agent.grpc.config.GrpcSecurityProperties;
import org.apache.bigtop.manager.grpc.auth.GrpcAuthConstants;
import org.apache.bigtop.manager.grpc.auth.GrpcAuthException;
import org.apache.bigtop.manager.grpc.auth.GrpcAuthMode;
import org.apache.bigtop.manager.grpc.auth.GrpcJwtTokenVerifier;

import io.grpc.Grpc;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import lombok.extern.slf4j.Slf4j;

import javax.naming.ldap.LdapName;
import javax.naming.ldap.Rdn;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.List;

@Slf4j
public class AuthInterceptor implements ServerInterceptor {

    private final GrpcSecurityProperties securityProperties;
    private final GrpcAuthMode authMode;
    private final GrpcJwtTokenVerifier jwtVerifier;

    public AuthInterceptor(GrpcSecurityProperties securityProperties) {
        this.securityProperties = securityProperties != null ? securityProperties : new GrpcSecurityProperties();
        this.authMode = this.securityProperties.resolveMode();

        if (authMode.isJwt()) {
            GrpcSecurityProperties.Jwt jwt = this.securityProperties.getJwt();
            String publicKeyPath = this.securityProperties.resolveJwtPublicKeyPath();
            if (publicKeyPath == null || publicKeyPath.isBlank()) {
                log.error(
                        "Agent gRPC JWT auth mode ({}) is enabled, but jwt-public.pem is not configured "
                                + "(set GRPC_CERTS_DIR or bigtop-manager.security.grpc.jwt.public-key-path). "
                                + "All incoming gRPC requests will be rejected.",
                        authMode.getConfigValue());
                this.jwtVerifier = null;
            } else {
                this.jwtVerifier = new GrpcJwtTokenVerifier(
                        publicKeyPath,
                        jwt != null ? jwt.getIssuer() : GrpcAuthConstants.DEFAULT_ISSUER,
                        jwt != null ? jwt.getAudience() : null,
                        jwt != null ? jwt.getClockSkewSeconds() : GrpcAuthConstants.DEFAULT_CLOCK_SKEW_SECONDS);
            }
        } else {
            this.jwtVerifier = null;
            log.info("Agent gRPC mTLS authentication mode is enabled; client certificates will be verified.");
        }
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
        if (authMode.isMtls()) {
            return authenticateMtls(call, headers, next);
        }
        return authenticateJwt(call, headers, next);
    }

    private <ReqT, RespT> ServerCall.Listener<ReqT> authenticateJwt(
            ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
        if (jwtVerifier == null) {
            log.warn(
                    "Rejecting gRPC call {}: JWT public key is not configured",
                    call.getMethodDescriptor().getFullMethodName());
            call.close(
                    Status.UNAUTHENTICATED.withDescription("Agent gRPC JWT authentication is not configured"),
                    new Metadata());
            return new ServerCall.Listener<>() {};
        }

        String authHeader = headers.get(GrpcAuthConstants.AUTHORIZATION_HEADER);
        if (authHeader == null || !authHeader.startsWith(GrpcAuthConstants.BEARER_PREFIX)) {
            log.warn(
                    "Rejecting unauthenticated gRPC call {}: missing or malformed authorization header",
                    call.getMethodDescriptor().getFullMethodName());
            call.close(
                    Status.UNAUTHENTICATED.withDescription("Missing or invalid authentication token"), new Metadata());
            return new ServerCall.Listener<>() {};
        }

        String token =
                authHeader.substring(GrpcAuthConstants.BEARER_PREFIX.length()).trim();
        try {
            jwtVerifier.verify(token);
        } catch (GrpcAuthException e) {
            log.warn("Rejecting gRPC call {}: {}", call.getMethodDescriptor().getFullMethodName(), e.getMessage());
            call.close(Status.UNAUTHENTICATED.withDescription("Invalid authentication token"), new Metadata());
            return new ServerCall.Listener<>() {};
        }

        return next.startCall(call, headers);
    }

    private <ReqT, RespT> ServerCall.Listener<ReqT> authenticateMtls(
            ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
        SSLSession sslSession = call.getAttributes().get(Grpc.TRANSPORT_ATTR_SSL_SESSION);
        if (sslSession == null) {
            log.warn(
                    "Rejecting gRPC call {}: mTLS mode requires TLS with a verified client certificate",
                    call.getMethodDescriptor().getFullMethodName());
            call.close(
                    Status.UNAUTHENTICATED.withDescription("mTLS authentication requires a TLS connection"),
                    new Metadata());
            return new ServerCall.Listener<>() {};
        }

        Certificate[] peerCertificates;
        try {
            peerCertificates = sslSession.getPeerCertificates();
        } catch (SSLPeerUnverifiedException e) {
            log.warn(
                    "Rejecting gRPC call {}: client certificate was not verified by TLS handshake",
                    call.getMethodDescriptor().getFullMethodName());
            call.close(
                    Status.UNAUTHENTICATED.withDescription("Client certificate is required for mTLS authentication"),
                    new Metadata());
            return new ServerCall.Listener<>() {};
        }

        if (peerCertificates == null
                || peerCertificates.length == 0
                || !(peerCertificates[0] instanceof X509Certificate)) {
            log.warn(
                    "Rejecting gRPC call {}: missing X.509 client certificate",
                    call.getMethodDescriptor().getFullMethodName());
            call.close(Status.UNAUTHENTICATED.withDescription("Missing X.509 client certificate"), new Metadata());
            return new ServerCall.Listener<>() {};
        }

        List<String> allowedCns = securityProperties.getMtls() != null
                ? securityProperties.getMtls().getAllowedClientCns()
                : List.of();
        if (allowedCns != null && !allowedCns.isEmpty()) {
            X509Certificate clientCert = (X509Certificate) peerCertificates[0];
            String clientCn = extractCommonName(clientCert);
            if (clientCn == null || !allowedCns.contains(clientCn)) {
                log.warn(
                        "Rejecting gRPC call {}: client certificate CN '{}' is not in allowed list",
                        call.getMethodDescriptor().getFullMethodName(),
                        clientCn);
                call.close(
                        Status.UNAUTHENTICATED.withDescription("Client certificate CN is not authorized"),
                        new Metadata());
                return new ServerCall.Listener<>() {};
            }
        }

        return next.startCall(call, headers);
    }

    static String extractCommonName(X509Certificate certificate) {
        try {
            String dn = certificate.getSubjectX500Principal().getName();
            LdapName ldapName = new LdapName(dn);
            for (Rdn rdn : ldapName.getRdns()) {
                if ("CN".equalsIgnoreCase(rdn.getType())) {
                    Object value = rdn.getValue();
                    return value != null ? value.toString() : null;
                }
            }
            return null;
        } catch (Exception e) {
            log.warn("Failed to parse client certificate subject DN", e);
            return null;
        }
    }
}
