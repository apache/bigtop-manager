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

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

public class SeaTunnelMasterScriptTest {

    private static final String SERVER_COMMAND = "-cp /opt/services/seatunnel/lib/*:"
            + "/opt/services/seatunnel/starter/seatunnel-starter.jar "
            + "org.apache.seatunnel.core.starter.seatunnel.SeaTunnelServer";

    private final SeaTunnelMasterScript seaTunnelMasterScript = new SeaTunnelMasterScript();

    @Test
    public void testGetComponentName() {
        assertEquals("seatunnel_master", seaTunnelMasterScript.getComponentName());
    }

    @Test
    public void testAddParamsNull() {
        Params params = null;
        assertThrows(NullPointerException.class, () -> seaTunnelMasterScript.add(params));
    }

    @Test
    public void testConfigureParamsNull() {
        Params params = null;
        assertThrows(NullPointerException.class, () -> seaTunnelMasterScript.configure(params));
    }

    @Test
    public void testStartParamsNull() {
        Params params = null;
        assertThrows(NullPointerException.class, () -> seaTunnelMasterScript.start(params));
    }

    @Test
    public void testStopParamsNull() {
        Params params = null;
        assertThrows(NullPointerException.class, () -> seaTunnelMasterScript.stop(params));
    }

    @Test
    public void testStatusParamsNull() {
        Params params = null;
        assertThrows(NullPointerException.class, () -> seaTunnelMasterScript.status(params));
    }

    @Test
    public void testStatusAndStopAvoidShellInvocation() {
        SeaTunnelParams params = mock(SeaTunnelParams.class);
        when(params.serviceHome()).thenReturn("/opt/services/seatunnel");
        when(params.user()).thenReturn("seatunnel");

        String psOutput = "  1234 java " + SERVER_COMMAND + " -d -r master\n" + "  5678 java -Dlabel=master "
                + SERVER_COMMAND + " -d -r worker\n";

        try (MockedStatic<ShellExecutor> shellMock = mockStatic(ShellExecutor.class);
                MockedStatic<LinuxOSUtils> osMock = mockStatic(LinuxOSUtils.class)) {
            osMock.when(() -> LinuxOSUtils.getTenant("seatunnel")).thenReturn("seatunnel");
            shellMock
                    .when(() -> ShellExecutor.execCommand(Arrays.asList("ps", "-eww", "-o", "pid=,args=")))
                    .thenReturn(new ShellResult(0, psOutput, ""));
            shellMock
                    .when(() ->
                            ShellExecutor.execCommand(Arrays.asList("sudo", "-u", "seatunnel", "kill", "-9", "1234")))
                    .thenReturn(ShellResult.success());

            assertEquals(0, seaTunnelMasterScript.status(params).getExitCode());
            assertEquals(0, seaTunnelMasterScript.stop(params).getExitCode());

            shellMock.verify(
                    () -> ShellExecutor.execCommand(Arrays.asList("ps", "-eww", "-o", "pid=,args=")),
                    org.mockito.Mockito.times(2));
            shellMock.verify(
                    () -> ShellExecutor.execCommand(Arrays.asList("sudo", "-u", "seatunnel", "kill", "-9", "1234")));
            shellMock.verify(() -> ShellExecutor.execCommand(anyList()), org.mockito.Mockito.times(3));
        }
    }

    @Test
    public void testFindPidsBoundaryMatching() throws IOException {
        String currentPid = String.valueOf(ProcessHandle.current().pid());
        String psOutput = "  1234 /usr/bin/java " + SERVER_COMMAND + " --daemon --role master\n"
                + "  " + currentPid + " java " + SERVER_COMMAND + " -d -r master\n"
                + "  2345 tail -f /opt/services/seatunnel/logs/master.log\n"
                + "  3456 java " + SERVER_COMMAND.replace("/seatunnel/", "/seatunnel-v2/") + " -r master\n"
                + "  4567 bash /opt/services/seatunnel/bin/seatunnel-cluster.sh -d -r master\n"
                + "  5678 java " + SERVER_COMMAND + " -r worker\n"
                + "  6789 java -Dlabel=master " + SERVER_COMMAND + " -d -r master_and_worker\n"
                + "  invalid java " + SERVER_COMMAND + " -r master\n";
        try (MockedStatic<ShellExecutor> shellMock = mockStatic(ShellExecutor.class)) {
            shellMock
                    .when(() -> ShellExecutor.execCommand(Arrays.asList("ps", "-eww", "-o", "pid=,args=")))
                    .thenReturn(new ShellResult(0, psOutput, ""));

            assertEquals(List.of("1234"), SeaTunnelProcessUtils.findPids("/opt/services/seatunnel/", "master"));
            assertEquals(List.of("5678"), SeaTunnelProcessUtils.findPids("/opt/services/seatunnel", "worker"));
            assertTrue(SeaTunnelProcessUtils.findPids(" ", "master").isEmpty());
            assertTrue(SeaTunnelProcessUtils.findPids("/opt/services/seatunnel", " ")
                    .isEmpty());
        }
    }

    @Test
    public void testFindPidsReportsPsFailure() {
        try (MockedStatic<ShellExecutor> shellMock = mockStatic(ShellExecutor.class)) {
            shellMock
                    .when(() -> ShellExecutor.execCommand(Arrays.asList("ps", "-eww", "-o", "pid=,args=")))
                    .thenReturn(new ShellResult(1, "", "permission denied"));

            IOException failure = assertThrows(
                    IOException.class, () -> SeaTunnelProcessUtils.findPids("/opt/services/seatunnel", "master"));
            assertTrue(failure.getMessage().contains("permission denied"));
        }
    }
}
