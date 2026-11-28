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
import com.walmartlabs.concord.server.org.ResourceAccessEntry;
import com.walmartlabs.concord.server.org.ResourceAccessLevel;
import com.walmartlabs.concord.server.sdk.ConcordApplicationException;
import jakarta.ws.rs.core.Response;
import org.jooq.Configuration;
import org.jooq.Condition;
import org.jooq.DSLContext;

import javax.inject.Inject;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import static com.walmartlabs.concord.server.jooq.Tables.ORG_CUSTOM_FORM_FILES;
import static com.walmartlabs.concord.server.jooq.Tables.ORG_CUSTOM_FORM_TEAM_ACCESS;
import static com.walmartlabs.concord.server.jooq.Tables.ORGANIZATIONS;
import static com.walmartlabs.concord.server.jooq.Tables.TEAMS;
import static com.walmartlabs.concord.server.jooq.Tables.V_USER_TEAMS;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;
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
                .set(ORG_CUSTOM_FORM_FILES.UPDATED_AT, currentOffsetDateTime())
                .execute();
    }

    public CustomFormFileEntry get(UUID orgId, String path) {
        return get(dsl(), orgId, path);
    }

    public CustomFormFileEntry get(DSLContext tx, UUID orgId, String path) {
        return tx.select(ORG_CUSTOM_FORM_FILES.CONTENT_TYPE, ORG_CUSTOM_FORM_FILES.FILE_SIZE,
                        ORG_CUSTOM_FORM_FILES.DATA, ORG_CUSTOM_FORM_FILES.VISIBILITY,
                        ORG_CUSTOM_FORM_FILES.UPDATED_AT)
                .from(ORG_CUSTOM_FORM_FILES)
                .where(ORG_CUSTOM_FORM_FILES.ORG_ID.eq(orgId)
                        .and(ORG_CUSTOM_FORM_FILES.FILE_PATH.eq(path)))
                .fetchOne(r -> new CustomFormFileEntry(path,
                        r.get(ORG_CUSTOM_FORM_FILES.CONTENT_TYPE),
                        r.get(ORG_CUSTOM_FORM_FILES.FILE_SIZE),
                        CustomFormFileVisibility.valueOf(r.get(ORG_CUSTOM_FORM_FILES.VISIBILITY)),
                        r.get(ORG_CUSTOM_FORM_FILES.DATA),
                        version(r.get(ORG_CUSTOM_FORM_FILES.UPDATED_AT))));
    }

    public CustomFormFileEntry getMetadata(UUID orgId, String path) {
        return getMetadata(dsl(), orgId, path);
    }

    public CustomFormFileEntry getMetadata(DSLContext tx, UUID orgId, String path) {
        return tx.select(ORG_CUSTOM_FORM_FILES.CONTENT_TYPE, ORG_CUSTOM_FORM_FILES.FILE_SIZE,
                        ORG_CUSTOM_FORM_FILES.VISIBILITY, ORG_CUSTOM_FORM_FILES.UPDATED_AT)
                .from(ORG_CUSTOM_FORM_FILES)
                .where(ORG_CUSTOM_FORM_FILES.ORG_ID.eq(orgId)
                        .and(ORG_CUSTOM_FORM_FILES.FILE_PATH.eq(path)))
                .fetchOne(r -> new CustomFormFileEntry(path,
                        r.get(ORG_CUSTOM_FORM_FILES.CONTENT_TYPE),
                        r.get(ORG_CUSTOM_FORM_FILES.FILE_SIZE),
                        CustomFormFileVisibility.valueOf(r.get(ORG_CUSTOM_FORM_FILES.VISIBILITY)),
                        null,
                        version(r.get(ORG_CUSTOM_FORM_FILES.UPDATED_AT))));
    }

    private static String version(OffsetDateTime updatedAt) {
        Instant i = updatedAt.toInstant();
        return Long.toString(i.getEpochSecond() * 1_000_000L + i.getNano() / 1_000L);
    }

    public List<CustomFormFileEntry> list(UUID orgId, UUID userId, int offset, int limit, String filter) {
        var files = ORG_CUSTOM_FORM_FILES.as("f");
        Condition where = files.ORG_ID.eq(orgId);
        if (userId != null) {
            var access = ORG_CUSTOM_FORM_TEAM_ACCESS.as("a");
            Condition hasTeamAccess = exists(selectOne()
                    .from(access)
                    .join(V_USER_TEAMS).on(access.TEAM_ID.eq(V_USER_TEAMS.TEAM_ID))
                    .where(access.ORG_ID.eq(files.ORG_ID)
                            .and(access.FILE_PATH.eq(files.FILE_PATH))
                            .and(V_USER_TEAMS.USER_ID.eq(userId))
                            .and(access.ACCESS_LEVEL.in(accessLevels(
                                    ResourceAccessLevel.atLeast(ResourceAccessLevel.READER))))));
            where = where.and(files.VISIBILITY.eq(CustomFormFileVisibility.PUBLIC.name())
                    .or(files.OWNER_ID.eq(userId))
                    .or(hasTeamAccess));
        }
        if (filter != null && !filter.isBlank()) {
            where = where.and(files.FILE_PATH.containsIgnoreCase(filter.trim()));
        }
        return dsl().select(files.FILE_PATH, files.CONTENT_TYPE, files.FILE_SIZE, files.VISIBILITY)
                .from(files)
                .where(where)
                .orderBy(files.FILE_PATH)
                .limit(limit)
                .offset(offset)
                .fetch(r -> new CustomFormFileEntry(r.get(files.FILE_PATH),
                        r.get(files.CONTENT_TYPE),
                        r.get(files.FILE_SIZE),
                        CustomFormFileVisibility.valueOf(r.get(files.VISIBILITY))));
    }

    public boolean hasAccessLevel(UUID orgId, String path, UUID userId, ResourceAccessLevel... levels) {
        return hasAccessLevel(dsl(), orgId, path, userId, levels);
    }

    public boolean hasAccessLevel(DSLContext tx, UUID orgId, String path, UUID userId, ResourceAccessLevel... levels) {
        var access = ORG_CUSTOM_FORM_TEAM_ACCESS.as("a");
        return tx.fetchExists(selectOne()
                .from(access)
                .join(V_USER_TEAMS).on(access.TEAM_ID.eq(V_USER_TEAMS.TEAM_ID))
                .where(access.ORG_ID.eq(orgId)
                        .and(access.FILE_PATH.eq(path))
                        .and(V_USER_TEAMS.USER_ID.eq(userId))
                        .and(access.ACCESS_LEVEL.in(accessLevels(levels)))));
    }

    public boolean isOwner(UUID orgId, String path, UUID userId) {
        return isOwner(dsl(), orgId, path, userId);
    }

    public boolean isOwner(DSLContext tx, UUID orgId, String path, UUID userId) {
        return tx.fetchExists(selectOne()
                .from(ORG_CUSTOM_FORM_FILES)
                .where(ORG_CUSTOM_FORM_FILES.ORG_ID.eq(orgId)
                        .and(ORG_CUSTOM_FORM_FILES.FILE_PATH.eq(path))
                        .and(ORG_CUSTOM_FORM_FILES.OWNER_ID.eq(userId))));
    }

    public List<ResourceAccessEntry> getAccessLevel(UUID orgId, String path) {
        var access = ORG_CUSTOM_FORM_TEAM_ACCESS.as("a");
        var teams = TEAMS.as("t");
        return dsl().select(access.TEAM_ID, teams.TEAM_NAME, access.ACCESS_LEVEL)
                .from(access)
                .join(teams).on(access.TEAM_ID.eq(teams.TEAM_ID))
                .where(access.ORG_ID.eq(orgId)
                        .and(access.FILE_PATH.eq(path)))
                .fetch(r -> new ResourceAccessEntry(r.get(access.TEAM_ID), null,
                        r.get(teams.TEAM_NAME),
                        ResourceAccessLevel.valueOf(r.get(access.ACCESS_LEVEL))));
    }

    public void updateAccessLevel(DSLContext tx, UUID orgId, String path,
                                   Collection<ResourceAccessEntry> entries, boolean replace) {
        var access = ORG_CUSTOM_FORM_TEAM_ACCESS;
        if (replace) {
            tx.deleteFrom(access)
                    .where(access.ORG_ID.eq(orgId)
                            .and(access.FILE_PATH.eq(path)))
                    .execute();
        }
        var orgIdField = access.ORG_ID;
        var filePathField = access.FILE_PATH;
        var teamIdField = access.TEAM_ID;
        var accessLevelField = access.ACCESS_LEVEL;
        for (ResourceAccessEntry entry : entries) {
            tx.insertInto(access)
                    .columns(orgIdField, filePathField, teamIdField, accessLevelField)
                    .values(orgId, path, entry.getTeamId(), entry.getLevel().name())
                    .onConflict(orgIdField, filePathField, teamIdField)
                    .doUpdate()
                    .set(accessLevelField, entry.getLevel().name())
                    .execute();
        }
    }

    private static List<String> accessLevels(ResourceAccessLevel... levels) {
        return Arrays.stream(levels).map(ResourceAccessLevel::name).toList();
    }

    public long getFileCount(UUID orgId) {
        return getFileCount(dsl(), orgId);
    }

    public long getFileCount(DSLContext tx, UUID orgId) {
        return tx.fetchCount(ORG_CUSTOM_FORM_FILES, ORG_CUSTOM_FORM_FILES.ORG_ID.eq(orgId));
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

        tx.update(ORG_CUSTOM_FORM_TEAM_ACCESS)
                .set(ORG_CUSTOM_FORM_TEAM_ACCESS.FILE_PATH, newPath)
                .where(ORG_CUSTOM_FORM_TEAM_ACCESS.ORG_ID.eq(orgId)
                        .and(ORG_CUSTOM_FORM_TEAM_ACCESS.FILE_PATH.eq(oldPath)))
                .execute();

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
