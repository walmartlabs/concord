package com.walmartlabs.concord.server.org.customform;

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

import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * @param version identifies the stored content, used for cache validation; {@code null} if not loaded
 */
public record CustomFormFileEntry(String path, String contentType, long size,
                                  CustomFormFileVisibility visibility, byte[] data,
                                  @JsonIgnore String version) {

    public CustomFormFileEntry(String path, String contentType, long size,
                               CustomFormFileVisibility visibility, byte[] data) {
        this(path, contentType, size, visibility, data, null);
    }

    public CustomFormFileEntry(String path, String contentType, long size,
                               CustomFormFileVisibility visibility) {
        this(path, contentType, size, visibility, null, null);
    }

    /**
     * Value of the {@code ETag} header (including the quotes) or {@code null} if the content version is not known.
     */
    @JsonIgnore
    public String etag() {
        return version == null ? null : "\"" + version + "-" + size + "\"";
    }
}
