package com.walmartlabs.concord.imports;

/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2026 Walmart Inc.
 * -----
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 * =====
 */

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DirectoryProcessorTest {

    @TempDir
    Path tempDir;

    @Test
    void importsFileUriIntoDestination() throws Exception {
        Path source = Files.createDirectories(tempDir.resolve("source"));
        Files.writeString(source.resolve("asset.txt"), "asset");
        Path workspace = Files.createDirectory(tempDir.resolve("workspace"));
        Import.DirectoryDefinition definition = Import.DirectoryDefinition.builder()
                .src(source.toUri().toString())
                .dest("assets")
                .build();

        new DirectoryProcessor().process(definition, workspace);

        assertEquals("asset", Files.readString(workspace.resolve("assets/asset.txt")));
    }
}
