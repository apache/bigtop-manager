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
package org.apache.bigtop.manager.server.service;

import org.apache.bigtop.manager.common.shell.ShellResult;
import org.apache.bigtop.manager.common.utils.ProjectPathUtils;
import org.apache.bigtop.manager.dao.po.HostPO;
import org.apache.bigtop.manager.dao.repository.HostDao;
import org.apache.bigtop.manager.server.enums.ApiExceptionEnum;
import org.apache.bigtop.manager.server.enums.HealthyStatusEnum;
import org.apache.bigtop.manager.server.enums.HostAuthTypeEnum;
import org.apache.bigtop.manager.server.exception.ApiException;
import org.apache.bigtop.manager.server.grpc.GrpcClient;
import org.apache.bigtop.manager.server.model.dto.HostDTO;
import org.apache.bigtop.manager.server.service.impl.HostServiceImpl;
import org.apache.bigtop.manager.server.utils.RemoteSSHUtils;

import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyEncryptionContext;
import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyPairResourceWriter;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HostServiceTest {

    private static final String TEST_PASSPHRASE = "test-key-passphrase";

    private static String unencryptedKey;
    private static String encryptedKey;

    @Mock
    private HostDao hostDao;

    @InjectMocks
    private HostServiceImpl hostService;

    private HostPO host;

    @BeforeAll
    static void generateTestKeys() throws GeneralSecurityException, IOException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keyPair = generator.generateKeyPair();
        unencryptedKey = encodeKey(keyPair, null);
        OpenSSHKeyEncryptionContext encryption = new OpenSSHKeyEncryptionContext();
        encryption.setCipherType("256");
        encryption.setPassword(TEST_PASSPHRASE);
        encryptedKey = encodeKey(keyPair, encryption);
    }

    private static String encodeKey(KeyPair keyPair, OpenSSHKeyEncryptionContext encryption)
            throws GeneralSecurityException, IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        OpenSSHKeyPairResourceWriter.INSTANCE.writePrivateKey(keyPair, "", encryption, output);
        return output.toString(StandardCharsets.UTF_8);
    }

    @BeforeEach
    void setUp() {
        host = new HostPO();
        host.setId(1L);
        when(hostDao.findById(1L)).thenReturn(host);
    }

    @ParameterizedTest
    @EnumSource(
            value = HostAuthTypeEnum.class,
            names = {"PASSWORD", "KEY"})
    void metadataUpdateDoesNotWriteAuthenticationSnapshot(HostAuthTypeEnum authType) {
        host.setAuthType(authType.getCode());
        if (authType == HostAuthTypeEnum.PASSWORD) {
            host.setSshPassword("test-password");
        } else {
            host.setSshKeyFilename("stored-test-key");
            host.setSshKeyPassword("test-passphrase");
        }

        HostDTO changes = new HostDTO();
        changes.setAuthType(authType.getCode());
        changes.setDesc("");
        HostPO write = updateHost(changes);

        HostPO expected = new HostPO();
        expected.setId(1L);
        expected.setDesc("");
        assertEquals(expected, write);
    }

    @Test
    void replacingAKeyClearsTheOldKeyFileAndPassphrase() {
        host.setAuthType(HostAuthTypeEnum.KEY.getCode());
        host.setSshKeyFilename("stored-test-key");
        host.setSshKeyPassword("test-passphrase");

        HostDTO changes = new HostDTO();
        changes.setSshKeyString(unencryptedKey);
        HostPO write = updateHost(changes);

        assertEquals(HostAuthTypeEnum.KEY.getCode(), write.getAuthType());
        assertEquals(unencryptedKey, write.getSshKeyString());
        assertNull(write.getSshKeyFilename());
        assertNull(write.getSshKeyPassword());
    }

    @Test
    void switchingToPasswordStoresThePasswordAndClearsKeyCredentials() {
        host.setAuthType(HostAuthTypeEnum.KEY.getCode());
        host.setSshKeyString("test-key-text");
        host.setSshKeyPassword("test-passphrase");

        HostDTO changes = new HostDTO();
        changes.setAuthType(HostAuthTypeEnum.PASSWORD.getCode());
        changes.setSshPassword("new-test-password");
        HostPO write = updateHost(changes);

        assertEquals(HostAuthTypeEnum.PASSWORD.getCode(), write.getAuthType());
        assertEquals("new-test-password", write.getSshPassword());
        assertNull(write.getSshKeyString());
        assertNull(write.getSshKeyPassword());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "new-test-passphrase"})
    void rejectsUpdatingThePassphraseWithoutTheKey(String passphrase) {
        host.setAuthType(HostAuthTypeEnum.KEY.getCode());
        host.setSshKeyFilename("stored-test-key");
        host.setSshKeyPassword("test-passphrase");

        HostDTO changes = new HostDTO();
        changes.setSshKeyPassword(passphrase);
        ApiException error = assertThrows(ApiException.class, () -> hostService.update(1L, changes));

        assertEquals(ApiExceptionEnum.HOST_SSH_CREDENTIALS_REQUIRED, error.getEx());
        verify(hostDao, never()).updateHost(any());
    }

    @Test
    void updatesTheKeyAndPassphraseTogether(@TempDir Path keyDir) throws IOException {
        host.setAuthType(HostAuthTypeEnum.KEY.getCode());
        String keyFilename = "replacement-test-key.key";
        Files.writeString(keyDir.resolve(keyFilename), encryptedKey);
        HostDTO changes = new HostDTO();
        changes.setSshKeyFilename(keyFilename);
        changes.setSshKeyPassword(TEST_PASSPHRASE);

        try (MockedStatic<ProjectPathUtils> paths = mockStatic(ProjectPathUtils.class)) {
            paths.when(ProjectPathUtils::getKeyStorePath).thenReturn(keyDir.toString());
            HostPO write = updateHost(changes);

            assertEquals(HostAuthTypeEnum.KEY.getCode(), write.getAuthType());
            assertEquals(keyFilename, write.getSshKeyFilename());
            assertEquals(TEST_PASSPHRASE, write.getSshKeyPassword());
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "incorrect-passphrase")
    void rejectsReplacingAnEncryptedKeyWithoutAMatchingPassphrase(String passphrase) {
        host.setAuthType(HostAuthTypeEnum.KEY.getCode());
        HostDTO changes = new HostDTO();
        changes.setSshKeyString(encryptedKey);
        changes.setSshKeyPassword(passphrase);

        ApiException error = assertThrows(ApiException.class, () -> hostService.update(1L, changes));

        assertEquals(ApiExceptionEnum.HOST_SSH_INVALID_KEY, error.getEx());
        verify(hostDao, never()).updateHost(any());
    }

    @ParameterizedTest
    @EnumSource(
            value = HostAuthTypeEnum.class,
            names = {"PASSWORD", "KEY"})
    void rejectsChangingAuthenticationMethodWithoutNewCredentials(HostAuthTypeEnum authType) {
        host.setAuthType(HostAuthTypeEnum.NO_AUTH.getCode());
        HostDTO changes = new HostDTO();
        changes.setAuthType(authType.getCode());

        ApiException error = assertThrows(ApiException.class, () -> hostService.update(1L, changes));

        assertEquals(ApiExceptionEnum.HOST_SSH_CREDENTIALS_REQUIRED, error.getEx());
        verify(hostDao, never()).updateHost(any());
    }

    @Test
    void stoppingAgentUpdatesStatusWithoutWritingUsedCredentials() {
        host.setAuthType(HostAuthTypeEnum.PASSWORD.getCode());
        host.setHostname("test-host");
        host.setSshUser("test-user");
        host.setSshPort(22);
        host.setSshPassword("test-password");
        host.setAgentDir("/opt");
        host.setGrpcPort(8835);

        try (MockedStatic<GrpcClient> ignored = mockStatic(GrpcClient.class);
                MockedStatic<RemoteSSHUtils> ssh = mockStatic(RemoteSSHUtils.class)) {
            ssh.when(() -> RemoteSSHUtils.executeCommand(
                            eq("test-host"), eq(22), eq("test-user"), eq("test-password"), anyString()))
                    .thenReturn(ShellResult.success());

            assertTrue(hostService.stopAgent(1L));
        }

        HostPO expected = new HostPO();
        expected.setId(1L);
        expected.setStatus(HealthyStatusEnum.UNHEALTHY.getCode());
        verify(hostDao).partialUpdateById(expected);
        verify(hostDao, never()).updateById(any());
    }

    private HostPO updateHost(HostDTO changes) {
        when(hostDao.findDetailsById(1L)).thenReturn(host);
        hostService.update(1L, changes);
        ArgumentCaptor<HostPO> captor = ArgumentCaptor.forClass(HostPO.class);
        verify(hostDao).updateHost(captor.capture());
        verify(hostDao, never()).updateById(any());
        return captor.getValue();
    }
}
