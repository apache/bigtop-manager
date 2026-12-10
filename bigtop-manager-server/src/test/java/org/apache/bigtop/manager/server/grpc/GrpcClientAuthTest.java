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
import org.apache.bigtop.manager.server.config.JwtProperties;
import org.apache.bigtop.manager.server.exception.ApiException;
import org.apache.bigtop.manager.server.service.impl.HostServiceImpl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.ConfigurationPropertiesBindingPostProcessor;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;

import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

    @Test
    public void testServerAuthSettingsBindFromApplicationConfig() throws Exception {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            var sources = context.getEnvironment().getPropertySources();
            sources.addFirst(new MapPropertySource(
                    "deployment",
                    Map.of(
                            "BIGTOP_MANAGER_JWT_SECRET", "test-http-jwt-secret",
                            "GRPC_CERTS_DIR", "conf/test-certs",
                            "GRPC_AUTO_GENERATE_CERTS", "false")));
            new YamlPropertySourceLoader()
                    .load("application", new ClassPathResource("application.yml"))
                    .forEach(sources::addLast);
            ConfigurationPropertiesBindingPostProcessor.register(context);
            context.register(GrpcClientProperties.class, JwtProperties.class);
            context.refresh();

            GrpcClientProperties grpc = context.getBean(GrpcClientProperties.class);
            assertEquals("conf/test-certs", grpc.getCertsDir());
            assertFalse(grpc.isAutoGenerateCerts());
            assertEquals(
                    "test-http-jwt-secret", context.getBean(JwtProperties.class).getSecret());
        }
    }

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

        String cmd = HostServiceImpl.buildGrpcAuthProvisionCommand(props, "/opt", TEST_HOST);
        assertNotNull(cmd);
        assertTrue(cmd.contains("-----BEGIN PUBLIC KEY-----"));
        assertTrue(cmd.contains("-----BEGIN CERTIFICATE-----"));
        assertTrue(!cmd.contains("-----BEGIN PRIVATE KEY-----"));
        assertTrue(cmd.contains("> ./.grpc-auth/grpc-auth.env\n"));
        assertTrue(cmd.contains("chmod 600 ./.grpc-auth/grpc-auth.env"));
        assertTrue(cmd.contains("GRPC_ADDRESS='0.0.0.0'"));
        assertTrue(cmd.contains("GRPC_AUTH_MODE='jwt'"));
        assertTrue(cmd.contains("GRPC_CERTS_DIR='/opt/bigtop-manager-agent/conf/certs'"));
        assertTrue(cmd.contains("GRPC_AUTH_JWT_ISSUER='" + GrpcAuthConstants.DEFAULT_ISSUER + "'"));
        assertTrue(cmd.contains("GRPC_AUTH_JWT_AUDIENCE='" + TEST_HOST + "'"));
    }

    @Test
    public void testResolveBindAddressFromEtcHosts(@TempDir Path tempDir) throws Exception {
        Path hostsFile = tempDir.resolve("hosts");
        Files.writeString(
                hostsFile,
                "# comment\n"
                        + "127.0.0.1 localhost\n"
                        + "127.0.1.1 bm-1\n"
                        + "172.18.0.3 bm-1 bm-1.internal # docker\n"
                        + "172.18.0.4 bm-2\n",
                StandardCharsets.UTF_8);

        assertEquals("172.18.0.3", HostServiceImpl.resolveBindAddressFromHostsFile("bm-1", hostsFile));
        assertEquals("172.18.0.3", HostServiceImpl.resolveBindAddressFromHostsFile("bm-1.internal", hostsFile));
        assertEquals("172.18.0.4", HostServiceImpl.resolveBindAddressFromHostsFile("bm-2", hostsFile));
        assertEquals("127.0.0.1", HostServiceImpl.resolveBindAddressFromHostsFile("localhost", hostsFile));
        assertEquals("10.0.0.5", HostServiceImpl.resolveBindAddressFromHostsFile("10.0.0.5", hostsFile));
        assertEquals("0.0.0.0", HostServiceImpl.resolveBindAddressFromHostsFile("unknown-host", hostsFile));
    }

    @Test
    public void testBootstrapAutoGeneratesCredentialsAndPreservesExisting(@TempDir Path tempDir) throws Exception {
        GrpcClientProperties disabledProps = new GrpcClientProperties();
        disabledProps.setMode("mtls");
        disabledProps.setCertsDir(tempDir.toString());
        disabledProps.setAutoGenerateCerts(false);
        GrpcAuthBootstrap.ensureCredentials(disabledProps);
        assertFalse(Files.exists(tempDir.resolve("ca.crt")));

        GrpcClientProperties props = new GrpcClientProperties();
        props.setMode("mtls");
        props.setCertsDir(tempDir.toString());
        props.setAutoGenerateCerts(true);
        GrpcAuthBootstrap.ensureCredentials(props);

        Path caCert = tempDir.resolve("ca.crt");
        Path caKey = tempDir.resolve("ca.key");
        Path clientCert = tempDir.resolve("server-client.crt");
        Path clientKey = tempDir.resolve("server-client.key");
        assertTrue(Files.isRegularFile(caCert));
        assertTrue(Files.isRegularFile(caKey));
        assertTrue(Files.isRegularFile(clientCert));
        assertTrue(Files.isRegularFile(clientKey));

        // Verify generated mTLS certs are accepted by Netty SslContext in GrpcClient
        assertNotNull(GrpcClient.buildChannelBuilder(TEST_HOST, "127.0.0.1", 8835, props));

        // Re-running bootstrap must never overwrite existing files
        String originalCa = Files.readString(caCert, StandardCharsets.UTF_8);
        GrpcAuthBootstrap.ensureCredentials(props);
        assertEquals(originalCa, Files.readString(caCert, StandardCharsets.UTF_8));
    }

    @Test
    public void testAutoProvisionCommandIssuesPerHostAgentCertWhenCaKeyPresent(@TempDir Path tempDir) throws Exception {
        GrpcClientProperties props = new GrpcClientProperties();
        props.setMode("jwt");
        props.setCertsDir(tempDir.toString());
        GrpcAuthBootstrap.ensureCredentials(props);

        String cmd = HostServiceImpl.buildGrpcAuthProvisionCommand(props, "/opt", TEST_HOST);
        assertNotNull(cmd);
        assertTrue(cmd.contains("./.grpc-auth/jwt-public.pem"));
        assertTrue(cmd.contains("./.grpc-auth/ca.crt"));
        assertTrue(cmd.contains("./.grpc-auth/agent.crt"));
        assertTrue(cmd.contains("./.grpc-auth/agent.key"));
        assertTrue(cmd.contains("chmod 600 ./.grpc-auth/agent.key"));

        // Verify issued agent cert parses as a valid X.509 certificate signed by the generated CA
        int start = cmd.indexOf("cat << 'EOF' > ./.grpc-auth/agent.crt\n")
                + "cat << 'EOF' > ./.grpc-auth/agent.crt\n".length();
        int end = cmd.indexOf("EOF\n", start);
        String agentCertPem = cmd.substring(start, end);

        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        X509Certificate caX509 = (X509Certificate)
                cf.generateCertificate(new ByteArrayInputStream(Files.readAllBytes(tempDir.resolve("ca.crt"))));
        X509Certificate agentX509 = (X509Certificate)
                cf.generateCertificate(new ByteArrayInputStream(agentCertPem.getBytes(StandardCharsets.UTF_8)));

        assertDoesNotThrow(() -> agentX509.verify(caX509.getPublicKey()));
        assertTrue(agentX509.getSubjectAlternativeNames().stream().anyMatch(san -> TEST_HOST.equals(san.get(1))));
    }
}
