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
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class IdTokenClaimsTest {

    private static final ObjectMapper objectMapper = new ObjectMapper();
    private static final String CLIENT_ID = "client-1";
    private static final String ISSUER = "https://idp.example.com/v2.0";

    @Test
    public void claimsAreReturned() throws Exception {
        var token = jwt(Map.of("aud", CLIENT_ID, "iss", ISSUER, "sub", "u1", "groups", List.of("g1", "g2")));

        var claims = IdTokenClaims.parse(objectMapper, token, CLIENT_ID, ISSUER);

        assertEquals("u1", claims.get("sub"));
        assertEquals(List.of("g1", "g2"), claims.get("groups"));
    }

    @Test
    public void audienceArrayIsAccepted() throws Exception {
        var token = jwt(Map.of("aud", List.of("other", CLIENT_ID), "iss", ISSUER));

        var claims = IdTokenClaims.parse(objectMapper, token, CLIENT_ID, ISSUER);

        assertEquals(ISSUER, claims.get("iss"));
    }

    @Test
    public void wrongAudienceIsRejected() {
        var token = jwt(Map.of("aud", "other", "iss", ISSUER));

        assertThrows(IOException.class, () -> IdTokenClaims.parse(objectMapper, token, CLIENT_ID, ISSUER));
    }

    @Test
    public void missingAudienceIsRejected() {
        var token = jwt(Map.of("iss", ISSUER));

        assertThrows(IOException.class, () -> IdTokenClaims.parse(objectMapper, token, CLIENT_ID, ISSUER));
    }

    @Test
    public void wrongIssuerIsRejected() {
        var token = jwt(Map.of("aud", CLIENT_ID, "iss", "https://evil.example.com"));

        assertThrows(IOException.class, () -> IdTokenClaims.parse(objectMapper, token, CLIENT_ID, ISSUER));
    }

    @Test
    public void issuerIsNotCheckedWhenDiscoveryHasNone() throws Exception {
        var token = jwt(Map.of("aud", CLIENT_ID, "iss", "https://any.example.com"));

        var claims = IdTokenClaims.parse(objectMapper, token, CLIENT_ID, null);

        assertEquals("https://any.example.com", claims.get("iss"));
    }

    @Test
    public void malformedTokenIsRejected() {
        assertThrows(IOException.class, () -> IdTokenClaims.parse(objectMapper, "not-a-jwt", CLIENT_ID, ISSUER));
        assertThrows(IOException.class, () -> IdTokenClaims.parse(objectMapper, "a.!!!.c", CLIENT_ID, ISSUER));
    }

    private static String jwt(Map<String, Object> payload) {
        try {
            var encoder = Base64.getUrlEncoder().withoutPadding();
            var header = encoder.encodeToString("{\"alg\":\"RS256\"}".getBytes(UTF_8));
            var body = encoder.encodeToString(objectMapper.writeValueAsBytes(payload));
            return header + "." + body + ".signature";
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
