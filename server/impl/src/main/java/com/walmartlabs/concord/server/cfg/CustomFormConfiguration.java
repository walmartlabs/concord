package com.walmartlabs.concord.server.cfg;

/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2018 Walmart Inc.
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

import com.walmartlabs.concord.common.PathUtils;
import com.walmartlabs.concord.config.Config;

import javax.annotation.Nullable;
import javax.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public class CustomFormConfiguration {

    private final Path baseDir;
    private final Path cacheDir;
    private final long cacheMaxSize;

    @Inject
    public CustomFormConfiguration(@Nullable @Config("forms.baseDir") String baseDir,
                                   @Nullable @Config("forms.cacheDir") String cacheDir,
                                   @Nullable @Config("forms.cacheMaxSize") Long cacheMaxSize) throws IOException {
        if (cacheMaxSize != null && cacheMaxSize < 0) {
            throw new IllegalArgumentException("forms.cacheMaxSize must be non-negative");
        }
        this.baseDir = directory(baseDir, "formserv");
        this.cacheDir = directory(cacheDir, "formcache");
        this.cacheMaxSize = cacheMaxSize != null ? cacheMaxSize : 1024L * 1024 * 1024;
        if (this.cacheDir.startsWith(this.baseDir) || this.baseDir.startsWith(this.cacheDir)) {
            throw new IllegalArgumentException("forms.cacheDir and forms.baseDir must not overlap");
        }
    }

    public Path getBaseDir() {
        return baseDir;
    }

    public Path getCacheDir() {
        return cacheDir;
    }

    public long getCacheMaxSize() {
        return cacheMaxSize;
    }

    private static Path directory(String path, String prefix) throws IOException {
        Path result = path != null ? Paths.get(path) : PathUtils.createTempDir(prefix);
        return Files.createDirectories(result).toRealPath();
    }
}
