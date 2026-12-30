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

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Base64;
import java.util.Map;

public final class IdTokenClaims {

    public static Map<String, Object> parse(ObjectMapper objectMapper, String idToken, String clientId, String issuer) throws IOException {
        var parts = idToken.split("\\.");
        if (parts.length != 3) {
            throw new IOException("Invalid id_token: expected 3 parts, got " + parts.length);
        }

        JsonNode payload;
        try {
            payload = objectMapper.readTree(Base64.getUrlDecoder().decode(parts[1]));
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid id_token payload encoding", e);
        }

        if (payload == null || !payload.isObject()) {
            throw new IOException("Invalid id_token payload");
        }

        if (!audienceMatches(payload.get("aud"), clientId)) {
            throw new IOException("Invalid id_token audience: " + payload.get("aud"));
        }

        if (issuer != null && !issuer.equals(payload.path("iss").asText(null))) {
            throw new IOException("Invalid id_token issuer: " + payload.get("iss") + ", expected: " + issuer);
        }

        return objectMapper.convertValue(payload, new TypeReference<>() {
        });
    }

    private static boolean audienceMatches(JsonNode aud, String clientId) {
        if (aud == null || clientId == null) {
            return false;
        }

        if (aud.isTextual()) {
            return clientId.equals(aud.asText());
        }

        if (aud.isArray()) {
            for (var a : aud) {
                if (clientId.equals(a.asText())) {
                    return true;
                }
            }
        }

        return false;
    }

    private IdTokenClaims() {
    }
}
