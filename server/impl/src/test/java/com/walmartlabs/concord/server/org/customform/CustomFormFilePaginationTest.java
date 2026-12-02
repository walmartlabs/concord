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

import com.walmartlabs.concord.server.sdk.validation.ValidationErrorsException;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockExecuteContext;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CustomFormFilePaginationTest {

    @Test
    void paginatesAfterFilteringAccessAndOrdering() {
        var orgId = UUID.randomUUID();
        var userId = UUID.randomUUID();
        var executed = new AtomicReference<MockExecuteContext>();
        var connection = new MockConnection(ctx -> {
            executed.set(ctx);
            return new MockResult[]{new MockResult(0, DSL.using(SQLDialect.POSTGRES).newResult())};
        });
        var dao = new CustomFormFileDao(DSL.using(connection, SQLDialect.POSTGRES).configuration());

        assertTrue(dao.list(orgId, userId, 20, 11, null).isEmpty());
        var query = executed.get();
        var sql = query.sql().toLowerCase();
        assertTrue(sql.contains("order by"));
        assertTrue(sql.contains("fetch next") || sql.contains("limit"), sql);
        assertTrue(sql.contains("offset"), sql);
        assertTrue(sql.contains("exists"));
        assertTrue(sql.indexOf("where") < sql.indexOf("order by"));
        assertTrue(sql.indexOf("order by") < sql.indexOf("offset"));
        var bindings = query.bindings();
        assertEquals(orgId.toString(), bindings[0].toString());
        assertEquals(userId.toString(), bindings[2].toString());
        assertEquals(20, ((Number) bindings[bindings.length - 2]).intValue());
        assertEquals(11, ((Number) bindings[bindings.length - 1]).intValue());

        dao.list(orgId, null, 0, 30, null);
        assertFalse(executed.get().sql().toLowerCase().contains("exists"));

        dao.list(orgId, null, 0, 30, "  Logo ");
        var filtered = executed.get();
        assertTrue(filtered.sql().toLowerCase().contains("like"), filtered.sql());
        assertTrue(Arrays.stream(filtered.bindings()).anyMatch(b -> String.valueOf(b).toLowerCase().contains("logo")));
        assertFalse(Arrays.stream(filtered.bindings()).anyMatch(b -> String.valueOf(b).contains(" Logo")));
    }

    @Test
    void rejectsInvalidBounds() {
        var manager = new CustomFormFileManager(null, null, null, null, null);
        assertThrows(ValidationErrorsException.class, () -> manager.list("org", -1, 1, null));
        assertThrows(ValidationErrorsException.class, () -> manager.list("org", 0, 0, null));
    }
}
