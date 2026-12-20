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
package org.apache.bigtop.manager.common.utils;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@Slf4j
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class FileUtils {

    public static String readFile2Str(String filename) {
        File file = new File(filename);
        return readFile2Str(file);
    }

    /**
     * Get Content
     *
     * @param file input file
     * @return string of input stream
     */
    public static String readFile2Str(File file) {
        try (FileInputStream inputStream = new FileInputStream(file)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int length;
            while ((length = inputStream.read(buffer)) != -1) {
                output.write(buffer, 0, length);
            }
            return output.toString(StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.error(e.getMessage(), e);
            throw new RuntimeException(e);
        }
    }

    public static void writeStr2File(String filename, String content) {
        File file = new File(filename);
        writeStr2File(file, content);
    }

    public static void writeStr2File(File file, String content) {
        try (OutputStream outputStream = new FileOutputStream(file)) {
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            outputStream.write(bytes);
        } catch (Exception e) {
            log.error(e.getMessage(), e);
            throw new RuntimeException(e);
        }
    }

    /**
     * Resolve and create a subdirectory safely confined within {@code baseDir}.
     *
     * @param baseDir parent base directory
     * @param subDir  relative subdirectory path under {@code baseDir}
     * @return normalized absolute path string of the ensured subdirectory
     * @throws IllegalArgumentException if arguments are blank or {@code subDir} escapes {@code baseDir}
     */
    public static String ensureSubDir(String baseDir, String subDir) {
        if (baseDir == null || baseDir.isBlank()) {
            throw new IllegalArgumentException("Base directory must not be blank");
        }
        if (subDir == null || subDir.isBlank()) {
            throw new IllegalArgumentException("Subdirectory must not be blank");
        }
        Path basePath = Paths.get(baseDir).toAbsolutePath().normalize();
        Path subPath = basePath.resolve(subDir).normalize();
        if (!subPath.startsWith(basePath) || subPath.equals(basePath)) {
            throw new IllegalArgumentException("Invalid subdirectory path: " + subDir);
        }
        try {
            Files.createDirectories(subPath);
            return subPath.toString();
        } catch (IOException e) {
            log.error(e.getMessage(), e);
            throw new RuntimeException(e);
        }
    }
}
