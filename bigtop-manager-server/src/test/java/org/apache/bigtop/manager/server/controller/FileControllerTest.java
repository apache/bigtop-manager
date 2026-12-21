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
import org.apache.bigtop.manager.server.utils.MessageSourceUtils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;

class FileControllerTest {

    @Test
    void keepsEachUploadedKeyAtADistinctPath(@TempDir Path keyDir) throws IOException {
        FileController controller = new FileController();
        byte[] firstKey = {1};
        byte[] secondKey = {2};
        try (MockedStatic<ProjectPathUtils> paths = mockStatic(ProjectPathUtils.class);
                MockedStatic<MessageSourceUtils> messages = mockStatic(MessageSourceUtils.class)) {
            paths.when(ProjectPathUtils::getKeyStorePath).thenReturn(keyDir.toString());
            messages.when(() -> MessageSourceUtils.getMessage(any())).thenReturn("Success");

            String first = controller
                    .uploadKeyFile(new MockMultipartFile("file", firstKey))
                    .getData();
            String second = controller
                    .uploadKeyFile(new MockMultipartFile("file", secondKey))
                    .getData();

            assertNotEquals(first, second);
            assertArrayEquals(firstKey, Files.readAllBytes(keyDir.resolve(first)));
            assertArrayEquals(secondKey, Files.readAllBytes(keyDir.resolve(second)));
        }
    }
}
