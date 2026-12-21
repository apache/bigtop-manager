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
package org.apache.bigtop.manager.server.service.impl;

import org.apache.bigtop.manager.common.constants.MessageConstants;
import org.apache.bigtop.manager.common.shell.ShellResult;
import org.apache.bigtop.manager.common.utils.ProjectPathUtils;
import org.apache.bigtop.manager.dao.po.ComponentPO;
import org.apache.bigtop.manager.dao.po.HostPO;
import org.apache.bigtop.manager.dao.query.ComponentQuery;
import org.apache.bigtop.manager.dao.query.HostQuery;
import org.apache.bigtop.manager.dao.repository.ComponentDao;
import org.apache.bigtop.manager.dao.repository.HostDao;
import org.apache.bigtop.manager.dao.repository.RepoDao;
import org.apache.bigtop.manager.grpc.auth.GrpcAuthConstants;
import org.apache.bigtop.manager.grpc.auth.GrpcAuthMode;
import org.apache.bigtop.manager.grpc.auth.GrpcPkiUtils;
import org.apache.bigtop.manager.grpc.auth.PemKeyLoader;
import org.apache.bigtop.manager.server.enums.ApiExceptionEnum;
import org.apache.bigtop.manager.server.enums.HealthyStatusEnum;
import org.apache.bigtop.manager.server.enums.HostAuthTypeEnum;
import org.apache.bigtop.manager.server.enums.InstalledStatusEnum;
import org.apache.bigtop.manager.server.exception.ApiException;
import org.apache.bigtop.manager.server.grpc.AgentCertificateRequest;
import org.apache.bigtop.manager.server.grpc.GrpcClient;
import org.apache.bigtop.manager.server.grpc.GrpcClientProperties;
import org.apache.bigtop.manager.server.model.converter.ComponentConverter;
import org.apache.bigtop.manager.server.model.converter.HostConverter;
import org.apache.bigtop.manager.server.model.dto.HostDTO;
import org.apache.bigtop.manager.server.model.query.PageQuery;
import org.apache.bigtop.manager.server.model.vo.ComponentVO;
import org.apache.bigtop.manager.server.model.vo.HostVO;
import org.apache.bigtop.manager.server.model.vo.InstalledStatusVO;
import org.apache.bigtop.manager.server.model.vo.PageVO;
import org.apache.bigtop.manager.server.service.HostService;
import org.apache.bigtop.manager.server.utils.PageUtils;
import org.apache.bigtop.manager.server.utils.RemoteSSHUtils;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;

import org.springframework.stereotype.Service;

import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.PageInfo;
import lombok.extern.slf4j.Slf4j;

import jakarta.annotation.Resource;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

@Slf4j
@Service
public class HostServiceImpl implements HostService {

    @Resource
    private HostDao hostDao;

    @Resource
    private ComponentDao componentDao;

    @Resource
    private RepoDao repoDao;

    @Resource
    private GrpcClientProperties grpcClientProperties;

    private final List<InstalledStatusVO> installedStatus = new CopyOnWriteArrayList<>();

    private final ExecutorService executorService = Executors.newFixedThreadPool(5);

    private static final Integer DEFAULT_GRPC_PORT = 8835;
    private static final Integer DEFAULT_SSH_PORT = 22;
    private static final String DEFAULT_AGENT_DIR = "/opt";

    @Override
    public PageVO<HostVO> list(HostQuery hostQuery) {
        PageQuery pageQuery = PageUtils.getPageQuery();
        try (Page<?> ignored =
                PageHelper.startPage(pageQuery.getPageNum(), pageQuery.getPageSize(), pageQuery.getOrderBy())) {
            List<HostPO> hostPOList = hostDao.findByQuery(hostQuery);
            PageInfo<HostPO> pageInfo = new PageInfo<>(hostPOList);
            return PageVO.of(pageInfo);
        } finally {
            PageHelper.clearPage();
        }
    }

    @Override
    public List<HostVO> add(HostDTO hostDTO) {
        setDefaultValues(hostDTO);
        List<HostPO> hostPOList = HostConverter.INSTANCE.fromDTO2POListUsingHostnames(hostDTO);
        for (HostPO hostPO : hostPOList) {
            hostPO.setStatus(HealthyStatusEnum.HEALTHY.getCode());
        }

        hostDao.saveAll(hostPOList);
        return HostConverter.INSTANCE.fromPO2VO(hostPOList);
    }

    @Override
    public List<HostVO> batchSave(Long clusterId, List<String> hostnames) {
        List<HostPO> hostnameIn = hostDao.findAllByHostnames(hostnames);
        List<HostPO> hostPOList = new ArrayList<>();

        Map<String, HostPO> hostInMap =
                hostnameIn.stream().collect(Collectors.toMap(HostPO::getHostname, host -> host));

        for (String hostname : hostnames) {
            HostPO hostPO = new HostPO();
            hostPO.setHostname(hostname);
            hostPO.setClusterId(clusterId);
            hostPO.setStatus(HealthyStatusEnum.UNKNOWN.getCode());

            if (hostInMap.containsKey(hostname)) {
                hostPO.setId(hostInMap.get(hostname).getId());
            }

            hostPOList.add(hostPO);
        }

        hostDao.saveAll(hostPOList);

        return HostConverter.INSTANCE.fromPO2VO(hostPOList);
    }

    @Override
    public HostVO get(Long id) {
        HostPO hostPO = hostDao.findDetailsById(id);
        if (hostPO == null) {
            throw new ApiException(ApiExceptionEnum.HOST_NOT_FOUND);
        }

        return HostConverter.INSTANCE.fromPO2VO(hostPO);
    }

    @Override
    public HostVO update(Long id, HostDTO hostDTO) {
        HostPO hostPO = hostDao.findById(id);
        if (hostPO == null) {
            throw new ApiException(ApiExceptionEnum.HOST_NOT_FOUND);
        }

        HostPO changes = HostConverter.INSTANCE.fromDTO2UpdatePO(hostDTO);
        changes.setId(id);
        prepareSshUpdate(changes, hostDTO, hostPO.getAuthType());
        hostDao.updateHost(changes);
        return get(id);
    }

    private void prepareSshUpdate(HostPO changes, HostDTO hostDTO, Integer previousAuthType) {
        Integer requestedAuthType = hostDTO.getAuthType();
        HostAuthTypeEnum authType =
                HostAuthTypeEnum.fromCode(requestedAuthType == null ? previousAuthType : requestedAuthType);
        boolean authTypeChanged = !authType.getCode().equals(previousAuthType);

        switch (authType) {
            case PASSWORD -> {
                if (StringUtils.isNotEmpty(hostDTO.getSshPassword())) {
                    changes.setAuthType(authType.getCode());
                    changes.setSshPassword(hostDTO.getSshPassword());
                } else if (authTypeChanged) {
                    throw new ApiException(ApiExceptionEnum.HOST_SSH_CREDENTIALS_REQUIRED);
                }
            }
            case KEY -> {
                String keyFilename = StringUtils.defaultIfBlank(hostDTO.getSshKeyFilename(), null);
                String keyString = StringUtils.defaultIfBlank(hostDTO.getSshKeyString(), null);
                if (keyFilename != null || keyString != null) {
                    String keyPassword = StringUtils.defaultIfEmpty(hostDTO.getSshKeyPassword(), null);
                    try {
                        RemoteSSHUtils.validatePrivateKey(keyFilename, keyString, keyPassword);
                    } catch (IOException | GeneralSecurityException | IllegalArgumentException e) {
                        throw new ApiException(ApiExceptionEnum.HOST_SSH_INVALID_KEY);
                    }
                    changes.setAuthType(authType.getCode());
                    changes.setSshKeyFilename(keyFilename);
                    changes.setSshKeyString(keyFilename == null ? keyString : null);
                    changes.setSshKeyPassword(keyPassword);
                } else if (authTypeChanged || hostDTO.getSshKeyPassword() != null) {
                    throw new ApiException(ApiExceptionEnum.HOST_SSH_CREDENTIALS_REQUIRED);
                }
            }
            case NO_AUTH -> {
                if (authTypeChanged) {
                    changes.setAuthType(authType.getCode());
                }
            }
        }
    }

    @Override
    public Boolean remove(Long id) {
        return batchRemove(List.of(id));
    }

    @Override
    public List<ComponentVO> components(Long id) {
        ComponentQuery query = ComponentQuery.builder().hostId(id).build();
        List<ComponentPO> componentPOList = componentDao.findByQuery(query);
        return ComponentConverter.INSTANCE.fromPO2VO(componentPOList);
    }

    @Override
    public Boolean batchRemove(List<Long> ids) {
        for (Long id : ids) {
            HostPO hostPO = hostDao.findById(id);
            if (componentDao.countByHostId(id) > 0) {
                throw new ApiException(ApiExceptionEnum.HOST_HAS_COMPONENTS, hostPO.getHostname());
            }

            // Check if agent is stopped before removing host
            if (!HealthyStatusEnum.UNHEALTHY.getCode().equals(hostPO.getStatus())) {
                throw new ApiException(ApiExceptionEnum.AGENT_STILL_RUNNING, hostPO.getHostname());
            }
        }

        return hostDao.deleteByIds(ids);
    }

    @Override
    public Boolean checkConnection(HostDTO hostDTO) {
        String command = "hostname";
        for (String hostname : hostDTO.getHostnames()) {
            try {
                ShellResult result = execCommandOnRemoteHost(hostDTO, hostname, command);
                if (result.getExitCode() != 0) {
                    log.error("Unable to connect to host, hostname: {}, msg: {}", hostname, result.getErrMsg());
                    throw new ApiException(ApiExceptionEnum.HOST_UNABLE_TO_CONNECT, hostname);
                } else {
                    log.info("Successfully connected to host, hostname: {}, res: {}", hostname, result.getOutput());
                }
            } catch (Exception e) {
                log.error("Unable to connect to host, hostname: {}", hostname, e);
                throw new ApiException(ApiExceptionEnum.HOST_UNABLE_TO_CONNECT, hostname);
            }
        }

        return true;
    }

    @Override
    public Boolean installDependencies(List<HostDTO> hostDTOList) {
        // Clear cache list
        installedStatus.clear();

        for (HostDTO hostDTO : hostDTOList) {
            setDefaultValues(hostDTO);
            for (String hostname : hostDTO.getHostnames()) {
                InstalledStatusVO installedStatusVO = new InstalledStatusVO();
                installedStatusVO.setHostname(hostname);
                installedStatusVO.setStatus(InstalledStatusEnum.INSTALLING);
                installedStatus.add(installedStatusVO);

                // Async install dependencies
                executorService.submit(() -> {
                    try {
                        installDependencies(hostDTO, hostname, installedStatusVO);
                    } catch (Exception e) {
                        log.error("Unable to install dependencies on host, hostname: {}", hostname, e);
                        installedStatusVO.setStatus(InstalledStatusEnum.FAILED);
                        installedStatusVO.setMessage(e.getMessage());
                    }
                });
            }
        }

        return true;
    }

    @Override
    public List<InstalledStatusVO> installedStatus() {
        return installedStatus;
    }

    @Override
    public Boolean startAgent(Long hostId) {
        return execAgentScript(hostId, "start");
    }

    @Override
    public Boolean stopAgent(Long hostId) {
        return execAgentScript(hostId, "stop");
    }

    @Override
    public Boolean restartAgent(Long hostId) {
        return execAgentScript(hostId, "restart");
    }

    @Override
    public Boolean checkDuplicate(HostDTO hostDTO) {
        List<HostPO> existsHostList = hostDao.findAllByHostnames(hostDTO.getHostnames());
        if (CollectionUtils.isNotEmpty(existsHostList)) {
            List<String> existsHostnames =
                    existsHostList.stream().map(HostPO::getHostname).toList();
            throw new ApiException(ApiExceptionEnum.HOST_ASSIGNED, String.join(",", existsHostnames));
        }
        return true;
    }

    public void installDependencies(HostDTO hostDTO, String hostname, InstalledStatusVO installedStatusVO) {
        String path = hostDTO.getAgentDir();
        String repoUrl = repoDao.findByName("agent").getBaseUrl();
        int grpcPort = hostDTO.getGrpcPort();

        String command;
        try {
            String script = ProjectPathUtils.getServerScriptPath() + File.separator + "setup-agent.sh";
            String content = Files.readString(Path.of(script));
            command = "cat << 'EOF' > ./setup-agent.sh\n" + content + "\nEOF\n" + "chmod +x ./setup-agent.sh";
            ShellResult result = execCommandOnRemoteHost(hostDTO, hostname, command);
            if (result.getExitCode() != MessageConstants.SUCCESS_CODE) {
                log.error("Unable to write agent script, hostname: {}, msg: {}", hostname, result);
                installedStatusVO.setStatus(InstalledStatusEnum.FAILED);
                installedStatusVO.setMessage(result.getErrMsg());
                return;
            }
        } catch (IOException e) {
            log.error("Unable to write agent script, hostname: {}, msg: {}", hostname, e.getMessage());
            installedStatusVO.setStatus(InstalledStatusEnum.FAILED);
            installedStatusVO.setMessage(e.getMessage());
            return;
        }

        String stagingDir = "./.grpc-auth-" + UUID.randomUUID();
        ShellResult stage = execCommandOnRemoteHost(hostDTO, hostname, "umask 077\nmkdir -- " + shellQuote(stagingDir));
        if (!Integer.valueOf(MessageConstants.SUCCESS_CODE).equals(stage.getExitCode())) {
            log.error("Unable to create gRPC staging directory on {}: {}", hostname, stage.getErrMsg());
            installedStatusVO.setStatus(InstalledStatusEnum.FAILED);
            installedStatusVO.setMessage("Unable to create gRPC authentication staging directory over SSH");
            return;
        }
        try {
            if (!provisionGrpcAuthFiles(hostDTO, hostname, stagingDir)) {
                installedStatusVO.setStatus(InstalledStatusEnum.FAILED);
                installedStatusVO.setMessage("Unable to provision gRPC authentication files over SSH");
                return;
            }

            command = "./setup-agent.sh " + shellQuote(path) + " " + shellQuote(repoUrl) + " " + grpcPort + " '' '' "
                    + shellQuote(stagingDir);
            ShellResult result = execCommandOnRemoteHost(hostDTO, hostname, command);
            if (!Integer.valueOf(MessageConstants.SUCCESS_CODE).equals(result.getExitCode())) {
                log.error("Unable to setup agent, hostname: {}, msg: {}", hostname, result);
                installedStatusVO.setStatus(InstalledStatusEnum.FAILED);
                installedStatusVO.setMessage(result.getErrMsg());
                return;
            }
            installedStatusVO.setStatus(InstalledStatusEnum.SUCCESS);
        } finally {
            try {
                ShellResult cleanup = execCommandOnRemoteHost(hostDTO, hostname, "rm -rf -- " + shellQuote(stagingDir));
                if (!Integer.valueOf(MessageConstants.SUCCESS_CODE).equals(cleanup.getExitCode())) {
                    log.warn("Unable to clean gRPC staging directory {} on {}", stagingDir, hostname);
                }
            } catch (Exception e) {
                log.warn("Unable to clean gRPC staging directory {} on {}", stagingDir, hostname, e);
            }
        }
    }

    private boolean provisionGrpcAuthFiles(HostDTO hostDTO, String hostname, String stagingDir) {
        try {
            String caCertPath = grpcClientProperties.resolveTrustCertCollectionPath();
            String caKeyPath = grpcClientProperties.resolveCaPrivateKeyPath();
            String agentCert = null;
            if (caCertPath != null && caKeyPath != null) {
                ShellResult request = execCommandOnRemoteHost(hostDTO, hostname, buildAgentCsrCommand(stagingDir));
                if (!Integer.valueOf(MessageConstants.SUCCESS_CODE).equals(request.getExitCode())) {
                    log.error("Unable to generate agent CSR on {}: {}", hostname, request.getErrMsg());
                    return false;
                }
                agentCert = GrpcPkiUtils.issueAgentCertificate(
                        caCertPath,
                        caKeyPath,
                        hostname,
                        AgentCertificateRequest.verifiedPublicKey(request.getOutput()));
            }
            String command = buildGrpcAuthProvisionCommand(
                    grpcClientProperties, hostDTO.getAgentDir(), hostname, stagingDir, agentCert);
            ShellResult result = execCommandOnRemoteHost(hostDTO, hostname, command);
            if (Integer.valueOf(MessageConstants.SUCCESS_CODE).equals(result.getExitCode())) {
                return true;
            }
            log.error(
                    "Unable to provision gRPC authentication files on {}: SSH exit code {}",
                    hostname,
                    result.getExitCode());
        } catch (Exception e) {
            log.error("Unable to provision gRPC authentication files on {}", hostname, e);
        }
        return false;
    }

    public static String buildAgentCsrCommand(String stagingDir) {
        String keyPath = shellQuote(stagingDir + "/agent.key");
        String csrPath = shellQuote(stagingDir + "/agent.csr");
        return "set -e\numask 077\n"
                + "openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out " + keyPath + "\n"
                + "openssl req -new -sha256 -key " + keyPath
                + " -subj '/CN=bigtop-manager-agent' -out " + csrPath + "\n"
                + "cat -- " + csrPath;
    }

    public static String buildGrpcAuthProvisionCommand(
            GrpcClientProperties clientProperties,
            String agentDir,
            String hostname,
            String stagingDir,
            String agentCert) {
        GrpcAuthMode authMode = clientProperties.resolveMode();
        String targetCertsDir = agentDir + "/bigtop-manager-agent/conf/certs";
        StringBuilder cmd = new StringBuilder("set -e\n");

        if (authMode.isJwt()) {
            String publicKeyPem = PemKeyLoader.resolvePublicKeyPem(
                    clientProperties.resolveJwtPublicKeyPath(), clientProperties.resolveJwtPrivateKeyPath());
            if (publicKeyPem == null) {
                throw new IllegalStateException("No gRPC JWT public key available for agent provisioning");
            }
            cmd.append("cat << 'EOF' > ")
                    .append(shellQuote(stagingDir + "/jwt-public.pem"))
                    .append("\n")
                    .append(publicKeyPem)
                    .append("EOF\n");
        }

        String caCertPath = clientProperties.resolveTrustCertCollectionPath();
        if (caCertPath != null && !caCertPath.isBlank()) {
            try {
                String caCertContent = java.nio.file.Files.readString(
                        java.nio.file.Path.of(caCertPath), java.nio.charset.StandardCharsets.UTF_8);
                if (caCertContent.contains("-----BEGIN CERTIFICATE-----") && !caCertContent.contains("PRIVATE KEY")) {
                    cmd.append("cat << 'EOF' > ")
                            .append(shellQuote(stagingDir + "/ca.crt"))
                            .append("\n")
                            .append(caCertContent.endsWith("\n") ? caCertContent : caCertContent + "\n")
                            .append("EOF\n");
                }
            } catch (Exception e) {
                log.warn("Failed to read CA certificate {} for agent provisioning", caCertPath, e);
            }
        }

        if (agentCert != null) {
            cmd.append("cat << 'EOF' > ")
                    .append(shellQuote(stagingDir + "/agent.crt"))
                    .append("\n")
                    .append(agentCert)
                    .append("EOF\n");
        }

        cmd.append("cat << 'EOF' > ")
                .append(shellQuote(stagingDir + "/grpc-auth.env"))
                .append("\n");
        String bindAddress = resolveBindAddressFromHostsFile(hostname, java.nio.file.Path.of("/etc/hosts"));
        if (bindAddress != null) {
            cmd.append("export GRPC_ADDRESS=").append(shellQuote(bindAddress)).append("\n");
        }
        cmd.append("export GRPC_AUTH_MODE=")
                .append(shellQuote(authMode.getConfigValue()))
                .append("\n");
        cmd.append("export GRPC_CERTS_DIR=").append(shellQuote(targetCertsDir)).append("\n");
        if (authMode.isJwt()) {
            GrpcClientProperties.Jwt jwt = clientProperties.getJwt();
            String issuer =
                    (jwt != null && jwt.getIssuer() != null && !jwt.getIssuer().isBlank())
                            ? jwt.getIssuer().trim()
                            : GrpcAuthConstants.DEFAULT_ISSUER;
            cmd.append("export GRPC_AUTH_JWT_ISSUER=")
                    .append(shellQuote(issuer))
                    .append("\n");
            cmd.append("export GRPC_AUTH_JWT_AUDIENCE=")
                    .append(shellQuote(hostname))
                    .append("\n");
        }
        cmd.append("EOF\n");
        cmd.append("chmod 600 ")
                .append(shellQuote(stagingDir + "/grpc-auth.env"))
                .append("\n");
        return cmd.toString();
    }

    public static String resolveBindAddressFromHostsFile(String hostname, java.nio.file.Path hostsFile) {
        if (hostname == null || hostname.isBlank()) {
            return null;
        }
        String trimmed = hostname.trim();
        if ("localhost".equalsIgnoreCase(trimmed)) {
            return "127.0.0.1";
        }
        if (isIpLiteral(trimmed)) {
            return trimmed;
        }
        if (hostsFile != null && java.nio.file.Files.isReadable(hostsFile)) {
            try {
                for (String rawLine :
                        java.nio.file.Files.readAllLines(hostsFile, java.nio.charset.StandardCharsets.UTF_8)) {
                    int commentIdx = rawLine.indexOf('#');
                    String line = (commentIdx >= 0 ? rawLine.substring(0, commentIdx) : rawLine).trim();
                    if (line.isEmpty()) {
                        continue;
                    }
                    String[] tokens = line.split("\\s+");
                    if (tokens.length < 2) {
                        continue;
                    }
                    String ip = tokens[0];
                    if (!isIpLiteral(ip) || ip.startsWith("127.") || "::1".equals(ip)) {
                        continue;
                    }
                    for (int i = 1; i < tokens.length; i++) {
                        if (trimmed.equalsIgnoreCase(tokens[i])) {
                            return ip;
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Failed to read hosts file {} while resolving '{}'", hostsFile, trimmed, e);
            }
        }
        log.warn("No non-loopback entry for '{}' in {}; falling back to 0.0.0.0 for GRPC_ADDRESS", trimmed, hostsFile);
        return "0.0.0.0";
    }

    private static boolean isIpLiteral(String value) {
        return value.matches("^(\\d{1,3}\\.){3}\\d{1,3}$") || value.contains(":");
    }

    private static String shellQuote(String value) {
        String safe = value == null ? "" : value.replace("\r", "").replace("\n", "");
        return "'" + safe.replace("'", "'\"'\"'") + "'";
    }

    private Boolean execAgentScript(Long hostId, String action) {
        HostPO hostPO = hostDao.findById(hostId);
        if (hostPO == null) {
            throw new ApiException(ApiExceptionEnum.HOST_NOT_FOUND);
        }

        HostDTO hostDTO = HostConverter.INSTANCE.fromPO2DTO(hostPO);
        String path = hostDTO.getAgentDir();
        String hostname = hostDTO.getHostname();
        int grpcPort = hostDTO.getGrpcPort();

        String command = path + "/bigtop-manager-agent/bin/agent.sh " + action;
        command = "export GRPC_PORT=" + grpcPort + " ; " + command;

        // Remove channel before operations
        GrpcClient.removeChannel(hostname);

        ShellResult result = execCommandOnRemoteHost(hostDTO, hostname, command);
        if (result.getExitCode() != MessageConstants.SUCCESS_CODE) {
            log.error("Unable to {} agent, hostname: {}, msg: {}", action, hostname, result);
            throw new ApiException(ApiExceptionEnum.OPERATION_FAILED);
        }

        HostPO changes = new HostPO();
        changes.setId(hostId);
        changes.setStatus((action.equals("stop") ? HealthyStatusEnum.UNHEALTHY : HealthyStatusEnum.HEALTHY).getCode());
        hostDao.partialUpdateById(changes);
        return true;
    }

    private ShellResult execCommandOnRemoteHost(HostDTO hostDTO, String hostname, String command) {
        HostAuthTypeEnum authType = HostAuthTypeEnum.fromCode(hostDTO.getAuthType());
        try {
            return switch (authType) {
                case PASSWORD -> RemoteSSHUtils.executeCommand(
                        hostname, hostDTO.getSshPort(), hostDTO.getSshUser(), hostDTO.getSshPassword(), command);
                case KEY -> RemoteSSHUtils.executeCommand(
                        hostname,
                        hostDTO.getSshPort(),
                        hostDTO.getSshUser(),
                        hostDTO.getSshKeyFilename(),
                        hostDTO.getSshKeyString(),
                        hostDTO.getSshKeyPassword(),
                        command);
                case NO_AUTH -> RemoteSSHUtils.executeCommand(
                        hostname, hostDTO.getSshPort(), hostDTO.getSshUser(), command);
            };
        } catch (Exception e) {
            log.error("Unable to exec command on host, hostname: {}, command: {}", hostname, command, e);
            throw new RuntimeException(e);
        }
    }

    private void setDefaultValues(HostDTO hostDTO) {
        if (hostDTO == null) {
            return;
        }
        if (hostDTO.getGrpcPort() == null) {
            hostDTO.setGrpcPort(DEFAULT_GRPC_PORT);
        }
        if (hostDTO.getSshPort() == null) {
            hostDTO.setSshPort(DEFAULT_SSH_PORT);
        }
        if (StringUtils.isBlank(hostDTO.getAgentDir())) {
            hostDTO.setAgentDir(DEFAULT_AGENT_DIR);
        }
    }
}
