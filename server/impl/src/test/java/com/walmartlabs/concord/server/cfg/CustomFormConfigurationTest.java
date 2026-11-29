package com.walmartlabs.concord.server.cfg;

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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CustomFormConfigurationTest {

    @TempDir
    Path tempDir;

    @Test
    void acceptsSeparateDirectories() throws Exception {
        Path forms = tempDir.resolve("forms");
        Path cache = tempDir.resolve("cache");
        CustomFormConfiguration cfg = new CustomFormConfiguration(forms.toString(), cache.toString(), 100L);

        assertEquals(forms.toRealPath(), cfg.getBaseDir());
        assertEquals(cache.toRealPath(), cfg.getCacheDir());
        assertEquals(100, cfg.getCacheMaxSize());
    }

    @Test
    void createsSeparateTemporaryCacheByDefault() throws Exception {
        CustomFormConfiguration cfg = new CustomFormConfiguration(tempDir.resolve("forms").toString(), null, null);
        try {
            assertFalse(cfg.getCacheDir().startsWith(cfg.getBaseDir()));
            assertFalse(cfg.getBaseDir().startsWith(cfg.getCacheDir()));
            assertEquals(1024L * 1024 * 1024, cfg.getCacheMaxSize());
        } finally {
            Files.delete(cfg.getCacheDir());
        }
    }

    @Test
    void rejectsOverlappingDirectoriesIncludingSymlinks() throws Exception {
        Path forms = Files.createDirectory(tempDir.resolve("forms"));
        Path alias = Files.createSymbolicLink(tempDir.resolve("alias"), forms);

        assertThrows(IllegalArgumentException.class,
                () -> new CustomFormConfiguration(forms.toString(), forms.toString(), 100L));
        assertThrows(IllegalArgumentException.class,
                () -> new CustomFormConfiguration(forms.toString(), forms.resolve("cache").toString(), 100L));
        assertThrows(IllegalArgumentException.class,
                () -> new CustomFormConfiguration(forms.toString(), alias.resolve("cache").toString(), 100L));
        assertThrows(IllegalArgumentException.class,
                () -> new CustomFormConfiguration(forms.resolve("nested").toString(), forms.toString(), 100L));
    }

    @Test
    void rejectsNegativeCacheLimit() {
        assertThrows(IllegalArgumentException.class,
                () -> new CustomFormConfiguration(tempDir.resolve("forms").toString(),
                        tempDir.resolve("cache").toString(), -1L));
    }
}
