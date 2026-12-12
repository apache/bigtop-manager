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
package org.apache.bigtop.manager.server.timer;

import org.apache.bigtop.manager.dao.po.HostPO;
import org.apache.bigtop.manager.dao.repository.HostDao;
import org.apache.bigtop.manager.grpc.generated.HostInfoReply;
import org.apache.bigtop.manager.grpc.generated.HostInfoRequest;
import org.apache.bigtop.manager.grpc.generated.HostInfoServiceGrpc;
import org.apache.bigtop.manager.server.enums.HealthyStatusEnum;
import org.apache.bigtop.manager.server.enums.HostAuthTypeEnum;
import org.apache.bigtop.manager.server.grpc.GrpcClient;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HostInfoTimerTest {

    @Mock
    private HostDao hostDao;

    @Mock
    private HostInfoServiceGrpc.HostInfoServiceBlockingStub stub;

    @InjectMocks
    private HostInfoTimer timer;

    @Test
    void refreshingStatusDoesNotWriteAuthenticationSnapshot() {
        HostPO host = new HostPO();
        host.setId(1L);
        host.setClusterId(1L);
        host.setHostname("test-host");
        host.setGrpcPort(8835);
        host.setAuthType(HostAuthTypeEnum.KEY.getCode());
        host.setSshKeyFilename("stored-test-key");
        host.setSshKeyPassword("test-passphrase");
        when(hostDao.findAll()).thenReturn(List.of(host));
        when(stub.getHostInfo(any(HostInfoRequest.class)))
                .thenReturn(HostInfoReply.newBuilder().setArch("test-arch").build());

        try (MockedStatic<GrpcClient> grpc = mockStatic(GrpcClient.class)) {
            grpc.when(() -> GrpcClient.getBlockingStub(
                            "test-host", 8835, HostInfoServiceGrpc.HostInfoServiceBlockingStub.class))
                    .thenReturn(stub);
            timer.execute();
        }

        ArgumentCaptor<HostPO> captor = ArgumentCaptor.forClass(HostPO.class);
        verify(hostDao).partialUpdateById(captor.capture());
        HostPO changes = captor.getValue();
        assertEquals(host.getId(), changes.getId());
        assertEquals("test-arch", changes.getArch());
        assertEquals(HealthyStatusEnum.HEALTHY.getCode(), changes.getStatus());
        assertNull(changes.getAuthType());
        assertNull(changes.getSshKeyFilename());
        assertNull(changes.getSshKeyPassword());
    }
}
