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
package org.apache.bigtop.manager.server.config;

import org.apache.bigtop.manager.common.enums.Command;
import org.apache.bigtop.manager.server.enums.CommandLevel;
import org.apache.bigtop.manager.server.model.req.CommandReq;

import org.hibernate.validator.spi.group.DefaultGroupSequenceProvider;

import java.util.ArrayList;
import java.util.List;

public class CommandGroupSequenceProvider implements DefaultGroupSequenceProvider<CommandReq> {

    @Override
    public List<Class<?>> getValidationGroups(CommandReq bean) {
        List<Class<?>> defaultGroupSequence = new ArrayList<>();
        defaultGroupSequence.add(CommandReq.class);

        if (bean != null && bean.getCommandLevel() != null && bean.getCommand() != null) {
            CommandLevel commandLevel = bean.getCommandLevel();

            switch (commandLevel) {
                case SERVICE:
                    defaultGroupSequence.add(ServiceCommandGroup.class);
                    if (bean.getCommand() == Command.ADD) {
                        defaultGroupSequence.add(ServiceAddCommandGroup.class);
                    }
                    break;
                case HOST:
                    defaultGroupSequence.add(HostCommandGroup.class);
                    break;
                case COMPONENT:
                    defaultGroupSequence.add(ComponentCommandGroup.class);
                    break;
                case CLUSTER:
                    defaultGroupSequence.add(ClusterCommandGroup.class);
                    if (bean.getCommand() == Command.ADD) {
                        defaultGroupSequence.add(ClusterAddCommandGroup.class);
                    } else {
                        defaultGroupSequence.add(ClusterOperateCommandGroup.class);
                    }
                    break;
            }
        }
        return defaultGroupSequence;
    }

    public interface ServiceCommandGroup {}

    public interface HostCommandGroup {}

    public interface ComponentCommandGroup {}

    public interface ServiceAddCommandGroup {}

    public interface ClusterAddCommandGroup {}

    public interface ClusterOperateCommandGroup {}

    public interface ClusterCommandGroup {}
}
