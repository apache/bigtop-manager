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
package org.apache.bigtop.manager.server.controller;

import org.apache.bigtop.manager.common.utils.ProjectPathUtils;
import org.apache.bigtop.manager.server.enums.ApiExceptionEnum;
import org.apache.bigtop.manager.server.exception.ApiException;
import org.apache.bigtop.manager.server.utils.ResponseEntity;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@Slf4j
@Tag(name = "File Controller")
@RestController
@RequestMapping("/files")
public class FileController {

    @Operation(summary = "upload key file", description = "Upload key file")
    @PostMapping("/upload-key")
    public ResponseEntity<String> uploadKeyFile(@RequestParam("file") MultipartFile file) {
        Path filePath = null;
        try {
            Path uploadPath = Files.createDirectories(Path.of(ProjectPathUtils.getKeyStorePath()));
            filePath = Files.createTempFile(uploadPath, "ssh-", ".key");
            file.transferTo(filePath);
        } catch (IOException | IllegalStateException e) {
            if (filePath != null) {
                try {
                    Files.deleteIfExists(filePath);
                } catch (IOException cleanupError) {
                    e.addSuppressed(cleanupError);
                }
            }
            log.error("Upload key file failed: ", e);
            throw new ApiException(ApiExceptionEnum.FILE_UPLOAD_FAILED);
        }
        return ResponseEntity.success(filePath.getFileName().toString());
    }
}
