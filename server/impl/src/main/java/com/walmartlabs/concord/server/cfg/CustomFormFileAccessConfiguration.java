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

import com.walmartlabs.concord.config.Config;

import javax.inject.Inject;
import java.time.Duration;

public class CustomFormFileAccessConfiguration {

    @Inject
    @Config("forms.fileAccess.enforceBrowserOnly")
    private boolean enforceBrowserOnly;

    /**
     * If {@code true}, requests for organization form files that don't look
     * like browser subresource loads are rejected. Otherwise the check is skipped.
     */
    public boolean isEnforceBrowserOnly() {
        return enforceBrowserOnly;
    }

    @Inject
    @Config("forms.fileAccess.clientCache.enabled")
    private boolean clientCacheEnabled;

    @Inject
    @Config("forms.fileAccess.clientCache.maxAge")
    private Duration clientCacheMaxAge;

    /**
     * If {@code true}, organization form files are served with headers that allow browsers to cache them.
     */
    public boolean isClientCacheEnabled() {
        return clientCacheEnabled;
    }

    /**
     * For how long a browser can reuse a cached organization form file without asking the server.
     */
    public Duration getClientCacheMaxAge() {
        return clientCacheMaxAge;
    }
}
