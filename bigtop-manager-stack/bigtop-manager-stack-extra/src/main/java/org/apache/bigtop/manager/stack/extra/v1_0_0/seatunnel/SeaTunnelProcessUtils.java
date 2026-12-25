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

import org.apache.commons.lang3.StringUtils;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class SeaTunnelProcessUtils {

    private static final Pattern PS_LINE_PATTERN = Pattern.compile("^\\s*(\\d+)\\s+(.+)$");
    private static final String SERVER_MAIN = "org.apache.seatunnel.core.starter.seatunnel.SeaTunnelServer";

    /**
     * Find JVMs launched by seatunnel-cluster.sh for the given installation and role.
     *
     * @param serviceHome SeaTunnel installation directory path
     * @param role SeaTunnel node role token (e.g. {@code master} or {@code worker})
     * @return list of matching numeric PIDs (excluding the current JVM process), or an empty list if none match
     * @throws IOException if executing {@code ps} fails
     */
    static List<String> findPids(String serviceHome, String role) throws IOException {
        if (StringUtils.isBlank(serviceHome) || StringUtils.isBlank(role)) {
            return Collections.emptyList();
        }
        String normalizedHome = serviceHome.trim();
        if (normalizedHome.length() > 1) {
            normalizedHome = StringUtils.stripEnd(normalizedHome, "/");
        }
        String classPath = normalizedHome + "/lib/*:" + normalizedHome + "/starter/seatunnel-starter.jar";
        String expectedRole = role.trim();

        ShellResult result = ShellExecutor.execCommand(Arrays.asList("ps", "-eww", "-o", "pid=,args="));
        if (result.getExitCode() != 0) {
            throw new IOException("Failed to list SeaTunnel processes via ps (exit code " + result.getExitCode() + "): "
                    + result.getErrMsg());
        }
        if (result.getOutput() == null) {
            return Collections.emptyList();
        }
        String currentPid = String.valueOf(ProcessHandle.current().pid());
        List<String> pids = new ArrayList<>();
        for (String line : result.getOutput().split("\\R")) {
            Matcher matcher = PS_LINE_PATTERN.matcher(line);
            if (!matcher.matches()) {
                continue;
            }
            String pid = matcher.group(1);
            if (currentPid.equals(pid)) {
                continue;
            }
            if (matchesServer(matcher.group(2), classPath, expectedRole)) {
                pids.add(pid);
            }
        }
        return pids;
    }

    private static boolean matchesServer(String commandLine, String classPath, String role) {
        List<String> args = Arrays.asList(commandLine.strip().split("\\s+"));
        String executable = args.get(0);
        if (!executable.equals("java") && !executable.endsWith("/java")) {
            return false;
        }

        int cp = args.indexOf("-cp");
        if (cp < 1
                || args.size() < cp + 5
                || !classPath.equals(args.get(cp + 1))
                || !SERVER_MAIN.equals(args.get(cp + 2))) {
            return false;
        }

        List<String> serverArgs = args.subList(cp + 3, args.size());
        if (serverArgs.get(0).equals("-d") || serverArgs.get(0).equals("--daemon")) {
            serverArgs = serverArgs.subList(1, serverArgs.size());
        }
        return serverArgs.equals(List.of("-r", role)) || serverArgs.equals(List.of("--role", role));
    }
}
