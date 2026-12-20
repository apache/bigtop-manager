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
package org.apache.bigtop.manager.server.model.req;

import org.apache.bigtop.manager.common.enums.Command;
import org.apache.bigtop.manager.server.enums.CommandLevel;
import org.apache.bigtop.manager.server.model.req.command.ClusterCommandReq;
import org.apache.bigtop.manager.server.model.req.command.ComponentCommandReq;
import org.apache.bigtop.manager.server.model.req.command.HostCommandReq;
import org.apache.bigtop.manager.server.model.req.command.ServiceCommandReq;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandValidationTest {

    private static ValidatorFactory validatorFactory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        validatorFactory = Validation.buildDefaultValidatorFactory();
        validator = validatorFactory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        validatorFactory.close();
    }

    @Test
    void commandReqRejectsNullCommandLevelWithoutNpe() {
        CommandReq req = new CommandReq();
        req.setCommand(Command.ADD);
        req.setCommandLevel(null);

        assertFalse(validator.validate(req).isEmpty());
    }

    @Test
    void serviceConfigReqValidatesPropertyName() {
        PropertyReq validProp = new PropertyReq();
        validProp.setName("dfs.replication");
        ServiceConfigReq validConfig = new ServiceConfigReq();
        validConfig.setProperties(List.of(validProp));
        assertTrue(validator.validate(validConfig).isEmpty());

        PropertyReq blankProp = new PropertyReq();
        blankProp.setName("   ");
        ServiceConfigReq invalidConfig = new ServiceConfigReq();
        invalidConfig.setProperties(List.of(blankProp));
        assertFalse(validator.validate(invalidConfig).isEmpty());
    }

    @Test
    void serviceAddCommandRequiresComponentHostsForUninstalledServices() {
        ComponentHostReq compHost = new ComponentHostReq();
        compHost.setComponentName("zookeeper_server");
        compHost.setHostnames(List.of("host1"));

        ServiceCommandReq validInstall = new ServiceCommandReq();
        validInstall.setServiceName("zookeeper");
        validInstall.setComponentHosts(List.of(compHost));
        validInstall.setConfigs(List.of());

        CommandReq installReq = new CommandReq();
        installReq.setCommand(Command.ADD);
        installReq.setCommandLevel(CommandLevel.SERVICE);
        installReq.setServiceCommands(List.of(validInstall));
        assertTrue(validator.validate(installReq).isEmpty());

        ServiceCommandReq missingComponentHosts = new ServiceCommandReq();
        missingComponentHosts.setServiceName("zookeeper");
        missingComponentHosts.setConfigs(List.of());
        installReq.setServiceCommands(List.of(missingComponentHosts));
        assertFalse(validator.validate(installReq).isEmpty());

        ServiceCommandReq alreadyInstalled = new ServiceCommandReq();
        alreadyInstalled.setServiceName("zookeeper");
        alreadyInstalled.setInstalled(true);
        installReq.setServiceCommands(List.of(alreadyInstalled));
        assertTrue(validator.validate(installReq).isEmpty());

        ServiceCommandReq startService = new ServiceCommandReq();
        startService.setServiceName("zookeeper");
        CommandReq startReq = new CommandReq();
        startReq.setCommand(Command.START);
        startReq.setCommandLevel(CommandLevel.SERVICE);
        startReq.setServiceCommands(List.of(startService));
        assertTrue(validator.validate(startReq).isEmpty());
    }

    @Test
    void commandReqRequiresMatchingPayloadForCommandLevel() {
        CommandReq clusterAdd = new CommandReq();
        clusterAdd.setCommand(Command.ADD);
        clusterAdd.setCommandLevel(CommandLevel.CLUSTER);
        assertFalse(validator.validate(clusterAdd).isEmpty());

        CommandReq clusterStart = new CommandReq();
        clusterStart.setCommand(Command.START);
        clusterStart.setCommandLevel(CommandLevel.CLUSTER);
        assertFalse(validator.validate(clusterStart).isEmpty());
        clusterStart.setClusterId(1L);
        assertTrue(validator.validate(clusterStart).isEmpty());

        CommandReq hostCmd = new CommandReq();
        hostCmd.setCommand(Command.START);
        hostCmd.setCommandLevel(CommandLevel.HOST);
        assertFalse(validator.validate(hostCmd).isEmpty());
        hostCmd.setHostCommands(List.of());
        assertFalse(validator.validate(hostCmd).isEmpty());
        HostCommandReq hostCommandReq = new HostCommandReq();
        hostCommandReq.setHostnames(List.of("host1"));
        hostCmd.setHostCommands(List.of(hostCommandReq));
        assertTrue(validator.validate(hostCmd).isEmpty());

        CommandReq serviceCmd = new CommandReq();
        serviceCmd.setCommand(Command.START);
        serviceCmd.setCommandLevel(CommandLevel.SERVICE);
        assertFalse(validator.validate(serviceCmd).isEmpty());
        serviceCmd.setServiceCommands(List.of());
        assertFalse(validator.validate(serviceCmd).isEmpty());

        CommandReq componentCmd = new CommandReq();
        componentCmd.setCommand(Command.START);
        componentCmd.setCommandLevel(CommandLevel.COMPONENT);
        assertFalse(validator.validate(componentCmd).isEmpty());
        componentCmd.setComponentCommands(List.of());
        assertFalse(validator.validate(componentCmd).isEmpty());
        ComponentCommandReq componentCommandReq = new ComponentCommandReq();
        componentCommandReq.setComponentName("zookeeper_server");
        componentCommandReq.setHostnames(List.of("host1"));
        componentCmd.setComponentCommands(List.of(componentCommandReq));
        assertTrue(validator.validate(componentCmd).isEmpty());
    }

    @Test
    void clusterCommandCascadesValidationFromCommandReq() {
        ClusterCommandReq clusterCommand = new ClusterCommandReq();
        clusterCommand.setName("c1");
        clusterCommand.setDisplayName("Cluster 1");
        clusterCommand.setType(1);
        clusterCommand.setHosts(List.of());

        CommandReq commandReq = new CommandReq();
        commandReq.setCommand(Command.ADD);
        commandReq.setCommandLevel(CommandLevel.CLUSTER);
        commandReq.setClusterCommand(clusterCommand);
        assertFalse(validator.validate(commandReq).isEmpty());

        clusterCommand.setHosts(List.of(new HostReq()));
        assertTrue(validator.validate(commandReq).isEmpty());
    }
}
