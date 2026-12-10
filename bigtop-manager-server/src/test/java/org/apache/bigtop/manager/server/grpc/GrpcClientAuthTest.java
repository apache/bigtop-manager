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

import org.apache.bigtop.manager.grpc.auth.GrpcAuthConstants;
import org.apache.bigtop.manager.grpc.auth.GrpcJwtTokenVerifier;
import org.apache.bigtop.manager.grpc.auth.PemKeyLoader;
import org.apache.bigtop.manager.server.exception.ApiException;
import org.apache.bigtop.manager.server.service.impl.HostServiceImpl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class GrpcClientAuthTest {

    private static final String TEST_HOST = "agent-auth-test.local";

    @SuppressWarnings("unchecked")
    @Test
    public void testJwtAuthInterceptorGeneratesFreshSignedTokens(@TempDir Path tempDir) throws Exception {
        KeyPair keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Path privFile = tempDir.resolve("jwt-private.pem");
        Path pubFile = tempDir.resolve("jwt-public.pem");
        Files.writeString(privFile, PemKeyLoader.encodePrivateKeyToPem(keyPair.getPrivate()), StandardCharsets.UTF_8);
        Files.writeString(pubFile, PemKeyLoader.encodePublicKeyToPem(keyPair.getPublic()), StandardCharsets.UTF_8);

        GrpcClientProperties props = new GrpcClientProperties();
        props.setMode("jwt");
        props.setCertsDir(tempDir.toString());

        ClientInterceptor interceptor = GrpcClient.createAuthInterceptor(TEST_HOST, props);

        Channel channel = mock(Channel.class);
        MethodDescriptor<Object, Object> method = mock(MethodDescriptor.class);
        ClientCall<Object, Object> delegateCall = mock(ClientCall.class);
        ClientCall.Listener<Object> listener = mock(ClientCall.Listener.class);
        when(channel.newCall(method, CallOptions.DEFAULT)).thenReturn(delegateCall);

        Metadata headers1 = new Metadata();
        interceptor.interceptCall(method, CallOptions.DEFAULT, channel).start(listener, headers1);

        Metadata headers2 = new Metadata();
        interceptor.interceptCall(method, CallOptions.DEFAULT, channel).start(listener, headers2);

        String auth1 = headers1.get(GrpcAuthConstants.AUTHORIZATION_HEADER);
        String auth2 = headers2.get(GrpcAuthConstants.AUTHORIZATION_HEADER);
        assertNotNull(auth1);
        assertNotNull(auth2);
        assertTrue(auth1.startsWith(GrpcAuthConstants.BEARER_PREFIX));
        assertNotEquals(auth1, auth2);

        GrpcJwtTokenVerifier verifier =
                new GrpcJwtTokenVerifier(pubFile.toString(), GrpcAuthConstants.DEFAULT_ISSUER, TEST_HOST, 30);
        assertDoesNotThrow(() -> verifier.verify(auth1.substring(GrpcAuthConstants.BEARER_PREFIX.length())));
        assertDoesNotThrow(() -> verifier.verify(auth2.substring(GrpcAuthConstants.BEARER_PREFIX.length())));
    }

    @SuppressWarnings("unchecked")
    @Test
    public void testMtlsAuthInterceptorDoesNotAttachBearerHeader() {
        GrpcClientProperties props = new GrpcClientProperties();
        props.setMode("mtls");

        ClientInterceptor interceptor = GrpcClient.createAuthInterceptor(TEST_HOST, props);

        Channel channel = mock(Channel.class);
        MethodDescriptor<Object, Object> method = mock(MethodDescriptor.class);
        ClientCall<Object, Object> delegateCall = mock(ClientCall.class);
        ClientCall.Listener<Object> listener = mock(ClientCall.Listener.class);
        when(channel.newCall(method, CallOptions.DEFAULT)).thenReturn(delegateCall);

        Metadata headers = new Metadata();
        interceptor.interceptCall(method, CallOptions.DEFAULT, channel).start(listener, headers);

        assertNull(headers.get(GrpcAuthConstants.AUTHORIZATION_HEADER));
        verify(delegateCall).start(any(), any());
    }

    @Test
    public void testJwtModeRequiresPrivateKeyBeforeBuildingChannel() {
        GrpcClientProperties jwtProps = new GrpcClientProperties();
        jwtProps.setMode("jwt");
        assertThrows(ApiException.class, () -> GrpcClient.buildChannelBuilder(TEST_HOST, "127.0.0.1", 8835, jwtProps));

        GrpcClientProperties jwtNoTlsProps = new GrpcClientProperties();
        jwtNoTlsProps.setMode("jwt-notls");
        assertThrows(
                ApiException.class, () -> GrpcClient.buildChannelBuilder(TEST_HOST, "127.0.0.1", 8835, jwtNoTlsProps));
    }

    @Test
    public void testMtlsModeRequiresClientCertificates() {
        GrpcClientProperties propsNoClientCert = new GrpcClientProperties();
        propsNoClientCert.setMode("mtls");

        assertThrows(
                ApiException.class,
                () -> GrpcClient.buildChannelBuilder(TEST_HOST, "127.0.0.1", 8835, propsNoClientCert));
    }

    @Test
    public void testAutoProvisionCommandDistributesPublicKeyAndCaOnly(@TempDir Path tempDir) throws Exception {
        KeyPair keyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Path privFile = tempDir.resolve("jwt-private.pem");
        Path pubFile = tempDir.resolve("jwt-public.pem");
        Path caFile = tempDir.resolve("ca.crt");
        Files.writeString(privFile, PemKeyLoader.encodePrivateKeyToPem(keyPair.getPrivate()), StandardCharsets.UTF_8);
        Files.writeString(pubFile, PemKeyLoader.encodePublicKeyToPem(keyPair.getPublic()), StandardCharsets.UTF_8);
        Files.writeString(
                caFile, "-----BEGIN CERTIFICATE-----\nMIIB\n-----END CERTIFICATE-----\n", StandardCharsets.UTF_8);

        GrpcClientProperties props = new GrpcClientProperties();
        props.setMode("jwt");
        props.setCertsDir(tempDir.toString());

        String cmd = HostServiceImpl.buildGrpcSecurityProvisionCommand(props, "/opt", TEST_HOST);
        assertNotNull(cmd);
        assertTrue(cmd.contains("-----BEGIN PUBLIC KEY-----"));
        assertTrue(cmd.contains("-----BEGIN CERTIFICATE-----"));
        assertTrue(!cmd.contains("-----BEGIN PRIVATE KEY-----"));
        assertTrue(cmd.contains("GRPC_ADDRESS='" + TEST_HOST + "'"));
        assertTrue(cmd.contains("GRPC_AUTH_MODE='jwt'"));
        assertTrue(cmd.contains("GRPC_CERTS_DIR='/opt/bigtop-manager-agent/conf/certs'"));
        assertTrue(cmd.contains("BIGTOP_MANAGER_SECURITY_GRPC_JWT_AUDIENCE='" + TEST_HOST + "'"));
    }
}
