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

import com.walmartlabs.concord.db.AbstractDao;
import com.walmartlabs.concord.db.MainDB;
import com.walmartlabs.concord.server.sdk.ConcordApplicationException;
import jakarta.ws.rs.core.Response;
import org.jooq.Configuration;
import org.jooq.DSLContext;

import javax.inject.Inject;
import java.util.List;
import java.util.UUID;

import static com.walmartlabs.concord.server.jooq.Tables.ORG_CUSTOM_FORM_FILES;
import static com.walmartlabs.concord.server.jooq.Tables.ORGANIZATIONS;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.sum;
import static org.jooq.impl.DSL.val;

public class CustomFormFileDao extends AbstractDao {

    @Inject
    public CustomFormFileDao(@MainDB Configuration cfg) {
        super(cfg);
    }

    public <T> T withOrganizationLock(UUID orgId, TxResult<T> action) {
        return txResult(tx -> {
            var lockedOrg = tx.select(ORGANIZATIONS.ORG_ID).from(ORGANIZATIONS)
                    .where(ORGANIZATIONS.ORG_ID.eq(orgId)).forNoKeyUpdate().fetchOne();
            if (lockedOrg == null) {
                throw new ConcordApplicationException("Organization not found: " + orgId, Response.Status.NOT_FOUND);
            }
            return action.run(tx);
        });
    }

    public void upsert(DSLContext tx, UUID orgId, String path, String contentType,
                       CustomFormFileVisibility visibility, byte[] data, UUID ownerId) {
        tx.insertInto(ORG_CUSTOM_FORM_FILES)
                .columns(ORG_CUSTOM_FORM_FILES.ORG_ID, ORG_CUSTOM_FORM_FILES.FILE_PATH,
                        ORG_CUSTOM_FORM_FILES.CONTENT_TYPE, ORG_CUSTOM_FORM_FILES.FILE_SIZE,
                        ORG_CUSTOM_FORM_FILES.DATA, ORG_CUSTOM_FORM_FILES.VISIBILITY,
                        ORG_CUSTOM_FORM_FILES.OWNER_ID)
                .values(orgId, path, contentType, (long) data.length, data, visibility.name(), ownerId)
                .onConflict(ORG_CUSTOM_FORM_FILES.ORG_ID, ORG_CUSTOM_FORM_FILES.FILE_PATH)
                .doUpdate()
                .set(ORG_CUSTOM_FORM_FILES.CONTENT_TYPE, contentType)
                .set(ORG_CUSTOM_FORM_FILES.FILE_SIZE, (long) data.length)
                .set(ORG_CUSTOM_FORM_FILES.DATA, data)
                .set(ORG_CUSTOM_FORM_FILES.VISIBILITY, visibility.name())
                .execute();
    }

    public CustomFormFileEntry get(UUID orgId, String path) {
        return dsl().select(ORG_CUSTOM_FORM_FILES.CONTENT_TYPE, ORG_CUSTOM_FORM_FILES.FILE_SIZE,
                        ORG_CUSTOM_FORM_FILES.DATA, ORG_CUSTOM_FORM_FILES.VISIBILITY)
                .from(ORG_CUSTOM_FORM_FILES)
                .where(ORG_CUSTOM_FORM_FILES.ORG_ID.eq(orgId)
                        .and(ORG_CUSTOM_FORM_FILES.FILE_PATH.eq(path)))
                .fetchOne(r -> new CustomFormFileEntry(path,
                        r.get(ORG_CUSTOM_FORM_FILES.CONTENT_TYPE),
                        r.get(ORG_CUSTOM_FORM_FILES.FILE_SIZE),
                        CustomFormFileVisibility.valueOf(r.get(ORG_CUSTOM_FORM_FILES.VISIBILITY)),
                        r.get(ORG_CUSTOM_FORM_FILES.DATA)));
    }

    public CustomFormFileEntry getMetadata(DSLContext tx, UUID orgId, String path) {
        return tx.select(ORG_CUSTOM_FORM_FILES.CONTENT_TYPE, ORG_CUSTOM_FORM_FILES.FILE_SIZE,
                        ORG_CUSTOM_FORM_FILES.VISIBILITY)
                .from(ORG_CUSTOM_FORM_FILES)
                .where(ORG_CUSTOM_FORM_FILES.ORG_ID.eq(orgId)
                        .and(ORG_CUSTOM_FORM_FILES.FILE_PATH.eq(path)))
                .fetchOne(r -> new CustomFormFileEntry(path,
                        r.get(ORG_CUSTOM_FORM_FILES.CONTENT_TYPE),
                        r.get(ORG_CUSTOM_FORM_FILES.FILE_SIZE),
                        CustomFormFileVisibility.valueOf(r.get(ORG_CUSTOM_FORM_FILES.VISIBILITY))));
    }

    public List<CustomFormFileEntry> list(UUID orgId) {
        return dsl().select(ORG_CUSTOM_FORM_FILES.FILE_PATH, ORG_CUSTOM_FORM_FILES.CONTENT_TYPE,
                        ORG_CUSTOM_FORM_FILES.FILE_SIZE, ORG_CUSTOM_FORM_FILES.VISIBILITY)
                .from(ORG_CUSTOM_FORM_FILES)
                .where(ORG_CUSTOM_FORM_FILES.ORG_ID.eq(orgId))
                .orderBy(ORG_CUSTOM_FORM_FILES.FILE_PATH)
                .fetch(r -> new CustomFormFileEntry(r.get(ORG_CUSTOM_FORM_FILES.FILE_PATH),
                        r.get(ORG_CUSTOM_FORM_FILES.CONTENT_TYPE),
                        r.get(ORG_CUSTOM_FORM_FILES.FILE_SIZE),
                        CustomFormFileVisibility.valueOf(r.get(ORG_CUSTOM_FORM_FILES.VISIBILITY))));
    }

    public long getSize(UUID orgId) {
        return getSize(dsl(), orgId);
    }

    public long getSize(DSLContext tx, UUID orgId) {
        Long value = tx.select(coalesce(sum(ORG_CUSTOM_FORM_FILES.FILE_SIZE), 0L))
                .from(ORG_CUSTOM_FORM_FILES)
                .where(ORG_CUSTOM_FORM_FILES.ORG_ID.eq(orgId))
                .fetchOne(r -> r.get(0, Long.class));
        return value != null ? value : 0L;
    }

    public boolean rename(DSLContext tx, UUID orgId, String oldPath, String newPath) {
        int copied = tx.insertInto(ORG_CUSTOM_FORM_FILES)
                .columns(ORG_CUSTOM_FORM_FILES.ORG_ID, ORG_CUSTOM_FORM_FILES.FILE_PATH,
                        ORG_CUSTOM_FORM_FILES.CONTENT_TYPE, ORG_CUSTOM_FORM_FILES.FILE_SIZE,
                        ORG_CUSTOM_FORM_FILES.DATA, ORG_CUSTOM_FORM_FILES.VISIBILITY,
                        ORG_CUSTOM_FORM_FILES.OWNER_ID, ORG_CUSTOM_FORM_FILES.UPDATED_AT)
                .select(select(ORG_CUSTOM_FORM_FILES.ORG_ID, val(newPath, String.class),
                        ORG_CUSTOM_FORM_FILES.CONTENT_TYPE, ORG_CUSTOM_FORM_FILES.FILE_SIZE,
                        ORG_CUSTOM_FORM_FILES.DATA, ORG_CUSTOM_FORM_FILES.VISIBILITY, ORG_CUSTOM_FORM_FILES.OWNER_ID,
                        ORG_CUSTOM_FORM_FILES.UPDATED_AT)
                        .from(ORG_CUSTOM_FORM_FILES)
                        .where(ORG_CUSTOM_FORM_FILES.ORG_ID.eq(orgId)
                                .and(ORG_CUSTOM_FORM_FILES.FILE_PATH.eq(oldPath))))
                .execute();
        if (copied == 0) {
            return false;
        }

        tx.deleteFrom(ORG_CUSTOM_FORM_FILES)
                .where(ORG_CUSTOM_FORM_FILES.ORG_ID.eq(orgId)
                        .and(ORG_CUSTOM_FORM_FILES.FILE_PATH.eq(oldPath)))
                .execute();
        return true;
    }

    public void updateVisibility(DSLContext tx, UUID orgId, String path, CustomFormFileVisibility visibility) {
        tx.update(ORG_CUSTOM_FORM_FILES)
                .set(ORG_CUSTOM_FORM_FILES.VISIBILITY, visibility.name())
                .where(ORG_CUSTOM_FORM_FILES.ORG_ID.eq(orgId)
                        .and(ORG_CUSTOM_FORM_FILES.FILE_PATH.eq(path)))
                .execute();
    }

    public boolean delete(DSLContext tx, UUID orgId, String path) {
        return tx.deleteFrom(ORG_CUSTOM_FORM_FILES)
                .where(ORG_CUSTOM_FORM_FILES.ORG_ID.eq(orgId)
                        .and(ORG_CUSTOM_FORM_FILES.FILE_PATH.eq(path)))
                .execute() > 0;
    }

}
