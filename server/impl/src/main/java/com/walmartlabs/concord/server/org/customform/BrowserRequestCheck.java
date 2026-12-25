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

import jakarta.ws.rs.core.HttpHeaders;

import java.net.URI;
import java.util.Set;

/**
 * Heuristic check that a request for a form file was made by a browser loading
 * a page or one of its subresources. Headers can be forged by non-browser
 * clients; the goal is to discourage using form files as general file hosting.
 */
public final class BrowserRequestCheck {

    private static final Set<String> ALLOWED_DESTINATIONS = Set.of(
            "image", "script", "style", "font", "iframe", "frame", "document",
            "audio", "video", "track", "manifest", "worker", "sharedworker", "object", "embed");

    public static boolean isBrowserRequest(HttpHeaders headers, String requestHost) {
        String dest = headers.getHeaderString("Sec-Fetch-Dest");
        if (dest != null && ALLOWED_DESTINATIONS.contains(dest.trim().toLowerCase())) {
            return true;
        }

        // fetch()/XHR from the console ("empty") and older browsers without Sec-Fetch-*:
        // require a same-host Referer or Origin
        return isSameHost(headers.getHeaderString("Referer"), requestHost)
                || isSameHost(headers.getHeaderString("Origin"), requestHost);
    }

    private static boolean isSameHost(String value, String requestHost) {
        if (value == null || value.isBlank() || requestHost == null) {
            return false;
        }
        try {
            URI uri = URI.create(value.trim());
            if (uri.getHost() == null) {
                return false;
            }
            String host = uri.getPort() >= 0 ? uri.getHost() + ":" + uri.getPort() : uri.getHost();
            return host.equalsIgnoreCase(requestHost) || uri.getHost().equalsIgnoreCase(requestHost);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private BrowserRequestCheck() {
    }
}
