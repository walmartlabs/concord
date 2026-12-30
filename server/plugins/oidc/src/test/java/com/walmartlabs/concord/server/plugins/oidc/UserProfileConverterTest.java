package com.walmartlabs.concord.server.plugins.oidc;

/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2025 Walmart Inc.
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

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class UserProfileConverterTest {

    private static final ObjectMapper objectMapper = new ObjectMapper();
    private static final String USERINFO = "{\"sub\":\"u1\",\"email\":\"user@example.com\",\"name\":\"User One\"}";

    @Test
    public void userinfoOnly() throws Exception {
        var profile = UserProfileConverter.convert(objectMapper, USERINFO, Map.of(), "token");

        assertEquals("u1", profile.id());
        assertEquals("user@example.com", profile.email());
        assertEquals("User One", profile.displayName());
        assertEquals("token", profile.accessToken());
        assertEquals(null, profile.getAttribute("groups"));
    }

    @Test
    public void idTokenClaimsFillMissingAttributes() throws Exception {
        var idTokenClaims = Map.<String, Object>of("sub", "u1", "groups", List.of("g1"));

        var profile = UserProfileConverter.convert(objectMapper, USERINFO, idTokenClaims, "token");

        assertEquals(List.of("g1"), profile.getAttribute("groups"));
    }

    @Test
    public void userinfoTakesPrecedence() throws Exception {
        var idTokenClaims = Map.<String, Object>of("sub", "u1", "name", "Other Name", "email", "other@example.com");

        var profile = UserProfileConverter.convert(objectMapper, USERINFO, idTokenClaims, "token");

        assertEquals("User One", profile.getAttribute("name"));
        assertEquals("user@example.com", profile.getAttribute("email"));
        assertEquals("user@example.com", profile.email());
    }

    @Test
    public void subjectMismatchIsRejected() {
        var idTokenClaims = Map.<String, Object>of("sub", "u2");

        assertThrows(IOException.class, () -> UserProfileConverter.convert(objectMapper, USERINFO, idTokenClaims, "token"));
    }
}
