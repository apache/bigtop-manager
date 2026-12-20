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

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestValidationTest {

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
    void clusterCommandReqValid() {
        CommandReq req = buildClusterCommandReq("/opt", "hadoop");
        Set<ConstraintViolation<CommandReq>> violations = validator.validate(req);
        assertTrue(violations.isEmpty());
    }

    @Test
    void clusterCommandReqRejectsInvalidRootDirAndUserGroup() {
        assertFalse(validator
                .validate(buildClusterCommandReq("/opt/../etc", "hadoop"))
                .isEmpty());
        assertFalse(
                validator.validate(buildClusterCommandReq("/opt; id", "hadoop")).isEmpty());
        assertFalse(validator.validate(buildClusterCommandReq("/", "hadoop")).isEmpty());
        assertFalse(
                validator.validate(buildClusterCommandReq("/opt", "hadoop;id")).isEmpty());
        assertFalse(
                validator.validate(buildClusterCommandReq("/opt", "1invalid")).isEmpty());
    }

    @Test
    void repoReqValidatesBaseUrl() {
        assertTrue(validator
                .validate(new RepoReq(1, "http://repo.example.com/bigtop"))
                .isEmpty());
        assertTrue(validator
                .validate(new RepoReq(1, "https://repo.example.com/bigtop"))
                .isEmpty());
        assertTrue(validator.validate(new RepoReq(1, null)).isEmpty());

        assertFalse(validator.validate(new RepoReq(1, "file:///etc/passwd")).isEmpty());
        assertFalse(validator.validate(new RepoReq(1, "ftp://repo.example.com")).isEmpty());
        assertFalse(validator.validate(new RepoReq(1, "not a url")).isEmpty());
    }

    private CommandReq buildClusterCommandReq(String rootDir, String userGroup) {
        ClusterCommandReq clusterCommand = new ClusterCommandReq();
        clusterCommand.setName("c1");
        clusterCommand.setDisplayName("Cluster 1");
        clusterCommand.setType(1);
        clusterCommand.setRootDir(rootDir);
        clusterCommand.setUserGroup(userGroup);
        clusterCommand.setHosts(List.of(new HostReq()));

        CommandReq commandReq = new CommandReq();
        commandReq.setCommand(Command.ADD);
        commandReq.setCommandLevel(CommandLevel.CLUSTER);
        commandReq.setClusterCommand(clusterCommand);
        return commandReq;
    }
}
