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

import java.util.Locale;
import java.util.Set;

/**
 * Content types that may be stored in organization form file storage.
 * Only web assets used by custom forms are accepted.
 */
public final class CustomFormFileTypes {

    private static final Set<String> EXACT = Set.of(
            "text/css", "text/javascript", "application/javascript", "application/json",
            "image/svg+xml", "text/html", "text/plain", "application/wasm");

    public static boolean isAllowed(String contentType) {
        if (contentType == null) {
            return false;
        }
        String type = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        return type.startsWith("image/") || type.startsWith("font/")
                || type.equals("application/font-woff") || type.equals("application/vnd.ms-fontobject")
                || EXACT.contains(type);
    }

    private CustomFormFileTypes() {
    }
}
