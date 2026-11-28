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
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BrowserRequestCheckTest {

    private static HttpHeaders headers(String... kv) {
        HttpHeaders h = mock(HttpHeaders.class);
        for (int i = 0; i < kv.length; i += 2) {
            when(h.getHeaderString(kv[i])).thenReturn(kv[i + 1]);
        }
        return h;
    }

    @Test
    void allowsSubresourceLoads() {
        assertTrue(BrowserRequestCheck.isBrowserRequest(headers("Sec-Fetch-Dest", "image"), "concord.example.com"));
        assertTrue(BrowserRequestCheck.isBrowserRequest(headers("Sec-Fetch-Dest", "script"), "concord.example.com"));
    }

    @Test
    void rejectsPlainClients() {
        assertFalse(BrowserRequestCheck.isBrowserRequest(headers("User-Agent", "curl/8"), "concord.example.com"));
        assertFalse(BrowserRequestCheck.isBrowserRequest(headers("Sec-Fetch-Dest", "empty"), "concord.example.com"));
    }

    @Test
    void fallsBackToSameHostReferer() {
        assertTrue(BrowserRequestCheck.isBrowserRequest(headers("Referer", "https://concord.example.com/#/x"), "concord.example.com"));
        assertTrue(BrowserRequestCheck.isBrowserRequest(headers("Sec-Fetch-Dest", "empty", "Origin", "http://localhost:8001"), "localhost:8001"));
        assertFalse(BrowserRequestCheck.isBrowserRequest(headers("Referer", "https://evil.example.org/"), "concord.example.com"));
    }

    @Test
    void contentTypes() {
        assertTrue(CustomFormFileTypes.isAllowed("image/png"));
        assertTrue(CustomFormFileTypes.isAllowed("text/css; charset=utf-8"));
        assertTrue(CustomFormFileTypes.isAllowed("font/woff2"));
        assertFalse(CustomFormFileTypes.isAllowed("application/octet-stream"));
        assertFalse(CustomFormFileTypes.isAllowed("application/zip"));
        assertFalse(CustomFormFileTypes.isAllowed(null));
    }
}
