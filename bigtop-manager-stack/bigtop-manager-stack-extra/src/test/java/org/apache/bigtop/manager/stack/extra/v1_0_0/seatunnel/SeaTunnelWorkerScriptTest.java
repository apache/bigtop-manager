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
package org.apache.bigtop.manager.stack.extra.v1_0_0.seatunnel;

import org.apache.bigtop.manager.common.shell.ShellExecutor;
import org.apache.bigtop.manager.common.shell.ShellResult;
import org.apache.bigtop.manager.stack.core.spi.param.Params;
import org.apache.bigtop.manager.stack.core.utils.linux.LinuxOSUtils;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

public class SeaTunnelWorkerScriptTest {

    private final SeaTunnelWorkerScript seaTunnelWorkerScript = new SeaTunnelWorkerScript();

    @Test
    public void testGetComponentName() {
        assertEquals("seatunnel_worker", seaTunnelWorkerScript.getComponentName());
    }

    @Test
    public void testAddParamsNull() {
        Params params = null;
        assertThrows(NullPointerException.class, () -> seaTunnelWorkerScript.add(params));
    }

    @Test
    public void testConfigureParamsNull() {
        Params params = null;
        assertThrows(NullPointerException.class, () -> seaTunnelWorkerScript.configure(params));
    }

    @Test
    public void testStartParamsNull() {
        Params params = null;
        assertThrows(NullPointerException.class, () -> seaTunnelWorkerScript.start(params));
    }

    @Test
    public void testStopParamsNull() {
        Params params = null;
        assertThrows(NullPointerException.class, () -> seaTunnelWorkerScript.stop(params));
    }

    @Test
    public void testStatusParamsNull() {
        Params params = null;
        assertThrows(NullPointerException.class, () -> seaTunnelWorkerScript.status(params));
    }

    @Test
    public void testStatusAndStopAvoidShellInvocation() {
        SeaTunnelParams params = mock(SeaTunnelParams.class);
        when(params.serviceHome()).thenReturn("/opt/services/seatunnel");
        when(params.user()).thenReturn("seatunnel");

        String serverCommand = "-cp /opt/services/seatunnel/lib/*:"
                + "/opt/services/seatunnel/starter/seatunnel-starter.jar "
                + "org.apache.seatunnel.core.starter.seatunnel.SeaTunnelServer";
        String psOutput = "  1234 java -Dlabel=worker " + serverCommand + " -d -r master\n" + "  5678 java "
                + serverCommand + " -d -r worker\n";

        try (MockedStatic<ShellExecutor> shellMock = mockStatic(ShellExecutor.class);
                MockedStatic<LinuxOSUtils> osMock = mockStatic(LinuxOSUtils.class)) {
            osMock.when(() -> LinuxOSUtils.getTenant("seatunnel")).thenReturn("seatunnel");
            shellMock
                    .when(() -> ShellExecutor.execCommand(Arrays.asList("ps", "-eww", "-o", "pid=,args=")))
                    .thenReturn(new ShellResult(0, psOutput, ""));
            shellMock
                    .when(() ->
                            ShellExecutor.execCommand(Arrays.asList("sudo", "-u", "seatunnel", "kill", "-9", "5678")))
                    .thenReturn(ShellResult.success());

            assertEquals(0, seaTunnelWorkerScript.status(params).getExitCode());
            assertEquals(0, seaTunnelWorkerScript.stop(params).getExitCode());

            shellMock.verify(
                    () -> ShellExecutor.execCommand(Arrays.asList("ps", "-eww", "-o", "pid=,args=")), times(2));
            shellMock.verify(
                    () -> ShellExecutor.execCommand(Arrays.asList("sudo", "-u", "seatunnel", "kill", "-9", "5678")));
            shellMock.verify(() -> ShellExecutor.execCommand(anyList()), times(3));
        }
    }
}
