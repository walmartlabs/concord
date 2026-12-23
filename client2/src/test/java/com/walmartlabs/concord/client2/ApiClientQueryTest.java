package com.walmartlabs.concord.client2;

/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2020 Walmart Inc.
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

import java.net.URLDecoder;
import java.time.OffsetDateTime;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class ApiClientQueryTest {

    @Test
    public void testCreatedAtQueryOffsets() {
        for (var value : List.of(
                "2026-01-01T12:00:00.123+05:30",
                "2026-01-01T12:00:00.123456789+05:45",
                "2026-01-01T12:00:00-03:30",
                "2026-01-01T12:00:00.123+05:00",
                "2026-01-01T12:00:00Z")) {
            var timestamp = OffsetDateTime.parse(value);
            var pair = ApiClient.parameterToPairs("afterCreatedAt", timestamp).getFirst();
            var decoded = URLDecoder.decode(pair.getValue(), UTF_8);
            assertEquals(timestamp, com.walmartlabs.concord.server.OffsetDateTimeParam.valueOf(decoded).getValue());
        }
    }
}
