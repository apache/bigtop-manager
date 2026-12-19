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

import org.apache.bigtop.manager.common.utils.ProjectPathUtils;
import org.apache.bigtop.manager.dao.po.RepoPO;
import org.apache.bigtop.manager.dao.repository.RepoDao;
import org.apache.bigtop.manager.grpc.auth.GrpcPkiUtils;
import org.apache.bigtop.manager.grpc.auth.PemKeyLoader;
import org.apache.bigtop.manager.server.enums.HostAuthTypeEnum;
import org.apache.bigtop.manager.server.enums.InstalledStatusEnum;
import org.apache.bigtop.manager.server.model.dto.HostDTO;
import org.apache.bigtop.manager.server.model.vo.InstalledStatusVO;
import org.apache.bigtop.manager.server.service.impl.HostServiceImpl;

import org.apache.sshd.common.keyprovider.KeyPairProvider;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.command.AbstractCommandSupport;

import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

@EnabledIfSystemProperty(named = "bigtop.test.openssl", matches = "true")
class HostProvisioningCsrTest {
    @ParameterizedTest
    @CsvSource({"jwt,false,false", "mtls,false,false", "jwt,true,false", "mtls,false,true"})
    @Timeout(60)
    void testSshProvisioningWithAgentLocalKey(
            String mode, boolean invalidRequest, boolean externalCa, @TempDir Path tempDir) throws Exception {
        Path serverCerts = Files.createDirectory(tempDir.resolve("server-certs"));
        Path agentHome = Files.createDirectory(tempDir.resolve("agent-home"));
        GrpcClientProperties props = new GrpcClientProperties();
        props.setMode(mode);
        props.setCertsDir(serverCerts.toString());
        GrpcAuthBootstrap.ensureCredentials(props);
        Path agentCerts =
                agentHome.resolve("bigtop-manager-agent").resolve("conf").resolve("certs");
        String externalKey = null;
        if (externalCa) {
            KeyPairGenerator rsa = KeyPairGenerator.getInstance("RSA");
            rsa.initialize(2048);
            KeyPair agent = rsa.generateKeyPair();
            externalKey = PemKeyLoader.encodePrivateKeyToPem(agent.getPrivate());
            String cert = GrpcPkiUtils.issueAgentCertificate(
                    serverCerts.resolve("ca.crt").toString(),
                    serverCerts.resolve("ca.key").toString(),
                    "127.0.0.1",
                    agent.getPublic());
            Files.createDirectories(agentCerts);
            Files.writeString(agentCerts.resolve("agent.key"), externalKey);
            Files.writeString(agentCerts.resolve("agent.crt"), cert);
            Files.delete(serverCerts.resolve("ca.key"));
        }

        Path scripts = Path.of("src", "main", "resources", "scripts").toAbsolutePath();
        String script = Files.readString(scripts.resolve("setup-agent.sh"));
        String provisioningFunctions =
                script.substring(script.indexOf("provision_grpc_auth() {"), script.indexOf("start() {"));
        List<String> commands = new ArrayList<>();
        List<String> outputs = new ArrayList<>();
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");

        try (SshServer server = SshServer.setUpDefaultServer();
                MockedStatic<ProjectPathUtils> paths = mockStatic(ProjectPathUtils.class)) {
            server.setHost("127.0.0.1");
            server.setPort(0);
            server.setKeyPairProvider(KeyPairProvider.wrap(generator.generateKeyPair()));
            server.setPasswordAuthenticator(
                    (username, password, session) -> "test-user".equals(username) && "test-password".equals(password));
            server.setCommandFactory((channel, request) -> new AbstractCommandSupport(request, null) {
                @Override
                public void run() {
                    try {
                        synchronized (commands) {
                            commands.add(request);
                        }
                        String shellCommand = request;
                        if (request.startsWith("./setup-agent.sh ")) {
                            shellCommand = "set -- " + request + "\nshift\n"
                                    + "TARGET_DIR=\"$1/bigtop-manager-agent\"\nSTAGING_DIR=\"$6\"\n"
                                    + "error() { echo \"$*\" >&2; }\n" + provisioningFunctions
                                    + "\nset -e\nprovision_grpc_auth\nvalidate_grpc_auth\n";
                        }
                        Path stderr = tempDir.resolve("ssh-stderr-" + UUID.randomUUID());
                        ProcessBuilder builder = new ProcessBuilder("bash", "-s")
                                .directory(agentHome.toFile())
                                .redirectError(stderr.toFile());
                        builder.environment().put("MSYS_NO_PATHCONV", "1");
                        Process process = builder.start();
                        try (var stdin = process.getOutputStream()) {
                            stdin.write(shellCommand.getBytes(StandardCharsets.UTF_8));
                        }
                        byte[] output = process.getInputStream().readAllBytes();
                        if (!process.waitFor(20, TimeUnit.SECONDS)) {
                            process.destroyForcibly();
                            onExit(1);
                            return;
                        }
                        synchronized (outputs) {
                            outputs.add(new String(output, StandardCharsets.UTF_8));
                        }
                        if (invalidRequest && request.contains("openssl genpkey")) {
                            output = "not a CSR".getBytes(StandardCharsets.US_ASCII);
                        }
                        getOutputStream().write(output);
                        getOutputStream().flush();
                        getErrorStream().write(Files.readAllBytes(stderr));
                        getErrorStream().flush();
                        onExit(process.exitValue());
                    } catch (Exception e) {
                        onExit(1, e.getClass().getSimpleName());
                    }
                }
            });
            server.start();
            paths.when(ProjectPathUtils::getServerScriptPath).thenReturn(scripts.toString());

            RepoDao repoDao = mock(RepoDao.class);
            RepoPO repo = new RepoPO();
            repo.setBaseUrl("unused");
            when(repoDao.findByName("agent")).thenReturn(repo);
            HostServiceImpl service = new HostServiceImpl();
            ReflectionTestUtils.setField(service, "repoDao", repoDao);
            ReflectionTestUtils.setField(service, "grpcClientProperties", props);
            HostDTO host = new HostDTO();
            host.setAgentDir(".");
            host.setSshPort(server.getPort());
            host.setGrpcPort(8835);
            host.setSshUser("test-user");
            host.setSshPassword("test-password");
            host.setAuthType(HostAuthTypeEnum.PASSWORD.getCode());
            InstalledStatusVO status = new InstalledStatusVO();

            service.installDependencies(host, "127.0.0.1", status);

            if (invalidRequest) {
                assertEquals(InstalledStatusEnum.FAILED, status.getStatus());
                assertTrue(commands.stream().noneMatch(command -> command.startsWith("./setup-agent.sh ")));
                try (Stream<Path> files = Files.list(agentHome)) {
                    assertFalse(
                            files.anyMatch(path -> path.getFileName().toString().startsWith(".grpc-auth-")));
                }
                return;
            }
            assertEquals(InstalledStatusEnum.SUCCESS, status.getStatus(), status.getMessage());
            String key = Files.readString(agentCerts.resolve("agent.key"));
            if (externalCa) {
                assertEquals(externalKey, key);
                assertTrue(commands.stream().noneMatch(command -> command.contains("openssl genpkey")));
            }
            X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(Files.readAllBytes(agentCerts.resolve("agent.crt"))));
            X509Certificate ca = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(Files.readAllBytes(serverCerts.resolve("ca.crt"))));
            cert.verify(ca.getPublicKey());
            Signature proof = Signature.getInstance("SHA256withRSA");
            proof.initSign(PemKeyLoader.parsePrivateKeyPem(key));
            proof.update(new byte[] {1, 2, 3});
            byte[] signature = proof.sign();
            proof.initVerify(cert);
            proof.update(new byte[] {1, 2, 3});
            assertTrue(proof.verify(signature));
            String agentEnv = Files.readString(
                    agentHome.resolve("bigtop-manager-agent").resolve("conf").resolve("grpc-auth.env"));
            assertTrue(agentEnv.contains("GRPC_AUTH_MODE='" + mode + "'"));
            if (mode.equals("jwt")) {
                assertTrue(agentEnv.contains("GRPC_AUTH_JWT_AUDIENCE='127.0.0.1'"));
            }
            assertTrue(commands.stream().noneMatch(command -> command.contains(key)));
            assertTrue(outputs.stream().noneMatch(output -> output.contains("PRIVATE KEY")));
            try (Stream<Path> files = Files.list(agentHome)) {
                assertFalse(files.anyMatch(path -> path.getFileName().toString().startsWith(".grpc-auth-")));
            }
        }
    }
}
