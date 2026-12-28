package com.walmartlabs.concord.server.process.waits;

/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2019 Walmart Inc.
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

import com.walmartlabs.concord.server.ConcordObjectMapper;
import com.walmartlabs.concord.server.TestObjectMapper;
import org.jooq.JSONB;
import org.jooq.Record5;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

public class ProcessWaitWatchdogTest {

    private static final String VALID = "[{\"type\":\"PROCESS_SLEEP\",\"resumeEvent\":\"ev\",\"until\":\"2099-01-01T00:00:00.000Z\"}]";
    // `"resumeEvent": ""` is dropped by the serializer (NON_EMPTY) and can't be read back
    private static final String POISONED = "[{\"type\":\"PROCESS_SLEEP\",\"until\":\"2099-01-01T00:00:00.000Z\"}]";

    private final ConcordObjectMapper objectMapper = new ConcordObjectMapper(TestObjectMapper.INSTANCE);

    @Test
    void skipsRowsThatCantBeDeserialized() {
        var page = ProcessWaitWatchdog.toPage(List.of(row(1, VALID), row(2, POISONED), row(3, VALID)), objectMapper);

        assertEquals(3, page.rowCount());
        assertEquals(3L, page.lastId());
        assertEquals(List.of(1L, 3L), page.items().stream().map(ProcessWaitWatchdog.WaitingProcess::id).toList());
        assertEquals(List.of(2L), page.skipped().stream().map(ProcessWaitWatchdog.SkippedRow::id).toList());
        assertEquals(0L, page.skipped().get(0).version());
    }

    @Test
    void cursorAdvancesWhenTheLastRowIsSkipped() {
        var page = ProcessWaitWatchdog.toPage(List.of(row(1, VALID), row(2, POISONED)), objectMapper);

        assertEquals(2, page.rowCount());
        assertEquals(2L, page.lastId());
        assertEquals(1, page.items().size());
    }

    @Test
    void allRowsSkipped() {
        var page = ProcessWaitWatchdog.toPage(List.of(row(5, POISONED)), objectMapper);

        assertEquals(1, page.rowCount());
        assertEquals(5L, page.lastId());
        assertEquals(0, page.items().size());
        assertEquals(1, page.skipped().size());
    }

    @Test
    void emptyPage() {
        var page = ProcessWaitWatchdog.toPage(List.of(), objectMapper);

        assertEquals(0, page.rowCount());
        assertNull(page.lastId());
    }

    private static Record5<UUID, OffsetDateTime, Long, JSONB, Long> row(long id, String waits) {
        return DSL.using(org.jooq.SQLDialect.POSTGRES)
                .newRecord(DSL.field("a", UUID.class), DSL.field("b", OffsetDateTime.class), DSL.field("c", Long.class),
                        DSL.field("d", JSONB.class), DSL.field("e", Long.class))
                .values(UUID.randomUUID(), OffsetDateTime.now().truncatedTo(ChronoUnit.MICROS), id, JSONB.valueOf(waits), 0L);
    }
}
