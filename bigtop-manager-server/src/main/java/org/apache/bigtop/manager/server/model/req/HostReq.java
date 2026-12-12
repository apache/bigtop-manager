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

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

@Data
public class HostReq {

    @Schema(example = "[host1, host2]")
    private List<String> hostnames;

    @Schema(example = "/opt")
    private String agentDir;

    @Schema(example = "1")
    private Long clusterId;

    @Schema(example = "root")
    private String sshUser;

    @Schema(example = "22")
    private Integer sshPort;

    @Schema(example = "1")
    private Integer authType;

    @Schema(accessMode = Schema.AccessMode.WRITE_ONLY, example = "password")
    private String sshPassword;

    @Schema(accessMode = Schema.AccessMode.WRITE_ONLY, example = "sshKeyString")
    private String sshKeyString;

    @Schema(accessMode = Schema.AccessMode.WRITE_ONLY, example = "id_rsa123")
    private String sshKeyFilename;

    @Schema(accessMode = Schema.AccessMode.WRITE_ONLY, example = "password")
    private String sshKeyPassword;

    @Schema(example = "8835")
    private Integer grpcPort;

    @Schema(example = "description")
    private String desc;
}
