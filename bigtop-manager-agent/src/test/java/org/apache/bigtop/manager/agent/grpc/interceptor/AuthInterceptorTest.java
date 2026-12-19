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

import org.apache.bigtop.manager.agent.grpc.config.GrpcAuthProperties;
import org.apache.bigtop.manager.grpc.auth.GrpcAuthConstants;
import org.apache.bigtop.manager.grpc.auth.GrpcJwtTokenProvider;
import org.apache.bigtop.manager.grpc.auth.PemKeyLoader;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import io.grpc.Attributes;
import io.grpc.Grpc;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.Status;

import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;
import javax.security.auth.x500.X500Principal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class AuthInterceptorTest {

    private ServerCall<Object, Object> call;
    private ServerCallHandler<Object, Object> next;

    @SuppressWarnings("unchecked")
    @BeforeEach
    public void setUp() {
        call = mock(ServerCall.class);
        next = mock(ServerCallHandler.class);
        MethodDescriptor<Object, Object> descriptor = mock(MethodDescriptor.class);
        when(descriptor.getFullMethodName()).thenReturn("ComponentCommandService/Exec");
        when(call.getMethodDescriptor()).thenReturn(descriptor);
        when(call.getAttributes()).thenReturn(Attributes.EMPTY);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = " \t")
    public void testJwtModeRequiresAnAudienceOnStartup(String audience) {
        GrpcAuthProperties props = new GrpcAuthProperties();
        props.setMode("jwt");
        props.getJwt().setAudience(audience);

        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> new AuthInterceptor(props));
        assertTrue(failure.getMessage().contains("grpc.auth.jwt.audience"));
    }

    @Test
    public void testJwtModeRejectsWhenPublicKeyNotConfigured() {
        GrpcAuthProperties props = new GrpcAuthProperties();
        props.setMode("jwt");
        props.getJwt().setAudience("agent-1");
        AuthInterceptor interceptor = new AuthInterceptor(props);

        Metadata headers = new Metadata();
        headers.put(GrpcAuthConstants.AUTHORIZATION_HEADER, "Bearer any-token");

        interceptor.interceptCall(call, headers, next);

        ArgumentCaptor<Status> statusCaptor = ArgumentCaptor.forClass(Status.class);
        verify(call).close(statusCaptor.capture(), any(Metadata.class));
        assertEquals(Status.Code.UNAUTHENTICATED, statusCaptor.getValue().getCode());
        verify(next, never()).startCall(any(), any());
    }

    @Test
    public void testJwtModeRejectsWhenAuthorizationHeaderMissing(@TempDir Path tempDir) throws Exception {
        KeyPair keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Path pubFile = tempDir.resolve("jwt-public.pem");
        Files.writeString(pubFile, PemKeyLoader.encodePublicKeyToPem(keyPair.getPublic()), StandardCharsets.UTF_8);

        GrpcAuthProperties props = new GrpcAuthProperties();
        props.setMode("jwt");
        props.setCertsDir(tempDir.toString());
        props.getJwt().setAudience("agent-1");
        AuthInterceptor interceptor = new AuthInterceptor(props);

        interceptor.interceptCall(call, new Metadata(), next);

        ArgumentCaptor<Status> statusCaptor = ArgumentCaptor.forClass(Status.class);
        verify(call).close(statusCaptor.capture(), any(Metadata.class));
        assertEquals(Status.Code.UNAUTHENTICATED, statusCaptor.getValue().getCode());
        verify(next, never()).startCall(any(), any());
    }

    @Test
    public void testJwtModeAllowsValidTokenAndRejectsReplay(@TempDir Path tempDir) throws Exception {
        KeyPair keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Path privFile = tempDir.resolve("jwt-private.pem");
        Path pubFile = tempDir.resolve("jwt-public.pem");
        Files.writeString(privFile, PemKeyLoader.encodePrivateKeyToPem(keyPair.getPrivate()), StandardCharsets.UTF_8);
        Files.writeString(pubFile, PemKeyLoader.encodePublicKeyToPem(keyPair.getPublic()), StandardCharsets.UTF_8);

        GrpcAuthProperties props = new GrpcAuthProperties();
        props.setMode("jwt");
        props.setCertsDir(tempDir.toString());
        props.getJwt().setAudience("agent-1");
        AuthInterceptor interceptor = new AuthInterceptor(props);

        GrpcJwtTokenProvider provider =
                new GrpcJwtTokenProvider(privFile.toString(), GrpcAuthConstants.DEFAULT_ISSUER, 60);
        String jwt = provider.generateToken("agent-1");

        Metadata headers = new Metadata();
        headers.put(GrpcAuthConstants.AUTHORIZATION_HEADER, GrpcAuthConstants.BEARER_PREFIX + jwt);

        interceptor.interceptCall(call, headers, next);
        verify(call, never()).close(any(), any());
        verify(next).startCall(call, headers);

        // Replaying the same JWT must be rejected
        interceptor.interceptCall(call, headers, next);
        ArgumentCaptor<Status> statusCaptor = ArgumentCaptor.forClass(Status.class);
        verify(call).close(statusCaptor.capture(), any(Metadata.class));
        assertEquals(Status.Code.UNAUTHENTICATED, statusCaptor.getValue().getCode());
    }

    @Test
    public void testMtlsModeRejectsPlaintextCall() {
        GrpcAuthProperties props = new GrpcAuthProperties();
        props.setMode("mtls");
        AuthInterceptor interceptor = new AuthInterceptor(props);

        interceptor.interceptCall(call, new Metadata(), next);

        ArgumentCaptor<Status> statusCaptor = ArgumentCaptor.forClass(Status.class);
        verify(call).close(statusCaptor.capture(), any(Metadata.class));
        assertEquals(Status.Code.UNAUTHENTICATED, statusCaptor.getValue().getCode());
        verify(next, never()).startCall(any(), any());
    }

    @Test
    public void testMtlsModeRejectsUnverifiedPeerCertificate() throws Exception {
        SSLSession sslSession = mock(SSLSession.class);
        when(sslSession.getPeerCertificates()).thenThrow(new SSLPeerUnverifiedException("peer not authenticated"));
        when(call.getAttributes())
                .thenReturn(Attributes.newBuilder()
                        .set(Grpc.TRANSPORT_ATTR_SSL_SESSION, sslSession)
                        .build());

        GrpcAuthProperties props = new GrpcAuthProperties();
        props.setMode("mtls");
        AuthInterceptor interceptor = new AuthInterceptor(props);

        interceptor.interceptCall(call, new Metadata(), next);

        ArgumentCaptor<Status> statusCaptor = ArgumentCaptor.forClass(Status.class);
        verify(call).close(statusCaptor.capture(), any(Metadata.class));
        assertEquals(Status.Code.UNAUTHENTICATED, statusCaptor.getValue().getCode());
        verify(next, never()).startCall(any(), any());
    }

    @Test
    public void testMtlsModeChecksAllowedClientCommonName() throws Exception {
        X509Certificate cert = mock(X509Certificate.class);
        when(cert.getSubjectX500Principal()).thenReturn(new X500Principal("CN=bigtop-manager-server,O=Apache"));
        SSLSession sslSession = mock(SSLSession.class);
        when(sslSession.getPeerCertificates()).thenReturn(new Certificate[] {cert});
        when(call.getAttributes())
                .thenReturn(Attributes.newBuilder()
                        .set(Grpc.TRANSPORT_ATTR_SSL_SESSION, sslSession)
                        .build());

        GrpcAuthProperties allowedProps = new GrpcAuthProperties();
        allowedProps.setMode("mtls");
        allowedProps.getMtls().setAllowedClientCns(List.of("bigtop-manager-server"));
        AuthInterceptor allowedInterceptor = new AuthInterceptor(allowedProps);

        Metadata headers = new Metadata();
        allowedInterceptor.interceptCall(call, headers, next);
        verify(call, never()).close(any(), any());
        verify(next).startCall(call, headers);

        GrpcAuthProperties deniedProps = new GrpcAuthProperties();
        deniedProps.setMode("mtls");
        deniedProps.getMtls().setAllowedClientCns(List.of("other-client"));
        AuthInterceptor deniedInterceptor = new AuthInterceptor(deniedProps);

        deniedInterceptor.interceptCall(call, headers, next);
        ArgumentCaptor<Status> statusCaptor = ArgumentCaptor.forClass(Status.class);
        verify(call).close(statusCaptor.capture(), any(Metadata.class));
        assertEquals(Status.Code.UNAUTHENTICATED, statusCaptor.getValue().getCode());
    }
}
