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

import com.walmartlabs.concord.policyengine.FormFileStorageRule;
import com.walmartlabs.concord.policyengine.PolicyEngine;
import com.walmartlabs.concord.policyengine.PolicyEngineRules;
import com.walmartlabs.concord.server.OperationResult;
import com.walmartlabs.concord.server.org.OrganizationEntry;
import com.walmartlabs.concord.server.org.OrganizationManager;
import com.walmartlabs.concord.server.policy.PolicyManager;
import com.walmartlabs.concord.server.security.UnauthorizedException;
import com.walmartlabs.concord.server.security.UserPrincipal;
import com.walmartlabs.concord.server.sdk.validation.ValidationErrorsException;
import com.walmartlabs.concord.server.user.UserEntry;
import org.apache.shiro.mgt.SecurityManager;
import org.apache.shiro.subject.SimplePrincipalCollection;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.conf.MappedSchema;
import org.jooq.conf.RenderMapping;
import org.jooq.conf.Settings;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "FORM_FILE_TEST_DATABASE_URL", matches = ".+")
class CustomFormFileConcurrencyTest {

    private final UUID orgId = UUID.randomUUID();
    private final UUID firstUser = UUID.randomUUID();
    private final UUID secondUser = UUID.randomUUID();
    private final String schema = "form_file_test_" + UUID.randomUUID().toString().replace("-", "");
    private PGSimpleDataSource admin;
    private boolean schemaCreated;
    private CustomFormFileDao dao;
    private CustomFormFileDao secondDao;
    private CustomFormFileManager manager;
    private PolicyManager policies;

    @BeforeEach
    void setUp() {
        admin = new PGSimpleDataSource();
        admin.setUrl(System.getenv("FORM_FILE_TEST_DATABASE_URL"));
        admin.setUser(System.getenv("FORM_FILE_TEST_DATABASE_USER"));
        admin.setPassword(System.getenv("FORM_FILE_TEST_DATABASE_PASSWORD"));
        var db = DSL.using(admin, SQLDialect.POSTGRES);
        db.execute("create schema " + schema);
        schemaCreated = true;
        db.execute("create table " + schema + ".organizations (org_id uuid primary key)");
        db.execute("create table " + schema + ".org_reference (org_id uuid references "
                + schema + ".organizations (org_id))");
        db.execute("create table " + schema + ".org_custom_form_files (org_id uuid not null, file_path varchar(1024) not null,"
                + " content_type varchar(255) not null, file_size bigint not null, data bytea not null,"
                + " visibility varchar(16) not null, owner_id uuid, updated_at timestamptz default now(), primary key (org_id, file_path))");
        db.execute("create table " + schema + ".org_custom_form_team_access (org_id uuid, file_path varchar(1024), team_id uuid, access_level varchar(16))");
        db.execute("create table " + schema + ".v_user_teams (user_id uuid, team_id uuid)");
        db.execute("insert into " + schema + ".organizations (org_id) values (?)", orgId);

        var ds = new PGSimpleDataSource();
        ds.setUrl(System.getenv("FORM_FILE_TEST_DATABASE_URL"));
        ds.setUser(System.getenv("FORM_FILE_TEST_DATABASE_USER"));
        ds.setPassword(System.getenv("FORM_FILE_TEST_DATABASE_PASSWORD"));
        ds.setCurrentSchema(schema);
        var settings = new Settings().withRenderMapping(new RenderMapping()
                .withSchemata(new MappedSchema().withInput("public").withOutput(schema)));
        dao = new CustomFormFileDao(DSL.using(ds, SQLDialect.POSTGRES, settings).configuration());
        secondDao = new CustomFormFileDao(DSL.using(ds, SQLDialect.POSTGRES, settings).configuration());
        var organizations = mock(OrganizationManager.class);
        var org = new OrganizationEntry(orgId, "org", null, null, null, null);
        when(organizations.assertAccess("org", true)).thenReturn(org);
        when(organizations.assertAccess(any(DSLContext.class), eq(orgId), eq(true))).thenReturn(org);
        policies = mock(PolicyManager.class);
        manager = new CustomFormFileManager(organizations, null, dao, policies);
    }

    @AfterEach
    void tearDown() {
        if (schemaCreated) {
            DSL.using(admin, SQLDialect.POSTGRES).execute("drop schema if exists " + schema + " cascade");
        }
    }

    @Test
    void concurrentCreatesCannotExceedSize() throws Exception {
        setPolicy(10);
        var results = race(() -> upload(firstUser, "a.svg", 6), () -> upload(secondUser, "b.svg", 6));
        assertEquals(1, results.stream().filter(OperationResult.CREATED::equals).count());
        assertEquals(1, results.stream().filter(ValidationErrorsException.class::isInstance).count());
        assertEquals(6, dao.getSize(orgId));
    }

    @Test
    void organizationLockCoordinatesSeparateDaoInstances() throws Exception {
        var acquired = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var started = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> dao.withOrganizationLock(orgId, tx -> {
                acquired.countDown();
                if (!release.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Timed out waiting to release lock");
                }
                return true;
            }));
            try {
                assertTrue(acquired.await(10, TimeUnit.SECONDS));
                var second = pool.submit(() -> {
                    started.countDown();
                    return secondDao.withOrganizationLock(orgId, tx -> true);
                });
                assertTrue(started.await(10, TimeUnit.SECONDS));
                assertThrows(TimeoutException.class, () -> second.get(250, TimeUnit.MILLISECONDS));
                release.countDown();
                assertTrue(first.get(10, TimeUnit.SECONDS));
                assertTrue(second.get(10, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void organizationLockDoesNotBlockForeignKeyChecks() throws Exception {
        var acquired = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var holder = pool.submit(() -> dao.withOrganizationLock(orgId, tx -> {
                acquired.countDown();
                if (!release.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Timed out waiting to release lock");
                }
                return true;
            }));
            try {
                assertTrue(acquired.await(10, TimeUnit.SECONDS));
                var insert = pool.submit(() -> DSL.using(admin, SQLDialect.POSTGRES)
                        .execute("insert into " + schema + ".org_reference (org_id) values (?)", orgId));
                assertEquals(1, insert.get(3, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
            assertTrue(holder.get(10, TimeUnit.SECONDS));
        }
    }

    @Test
    void replacementUsesCurrentSizeUnderLock() throws Exception {
        setPolicy(10);
        assertEquals(OperationResult.CREATED, upload(firstUser, "existing.svg", 4));
        assertEquals(OperationResult.CREATED, upload(firstUser, "other.svg", 5));
        var results = race(() -> upload(firstUser, "existing.svg", 5), () -> upload(firstUser, "existing.svg", 6));
        assertEquals(1, results.stream().filter(OperationResult.UPDATED::equals).count());
        assertEquals(1, results.stream().filter(ValidationErrorsException.class::isInstance).count());
        assertEquals(10, dao.getSize(orgId));
    }

    private void setPolicy(long maxSize) {
        var rules = PolicyEngineRules.builder()
                .formFileStorageRule(FormFileStorageRule.of(null, maxSize)).build();
        when(policies.get(eq(orgId), isNull(), any(UUID.class))).thenReturn(new PolicyEngine(rules));
    }

    private OperationResult upload(UUID userId, String path, int size) {
        return asUser(userId, () -> manager.upsert("org", path, "image/svg+xml", null, new byte[size]));
    }

    private <T> T asUser(UUID userId, Supplier<T> action) {
        var user = new UserEntry(userId, userId.toString(), null, null, null, null, null, null, false, null, false);
        var principal = new UserPrincipal("test", user);
        var subject = mock(Subject.class);
        when(subject.getPrincipals()).thenReturn(new SimplePrincipalCollection(principal, "test"));
        ThreadContext.bind(mock(SecurityManager.class));
        ThreadContext.bind(subject);
        try {
            return action.get();
        } finally {
            ThreadContext.unbindSubject();
            ThreadContext.unbindSecurityManager();
        }
    }

    private static List<Object> race(Callable<OperationResult> first, Callable<OperationResult> second) throws Exception {
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var one = pool.submit(() -> execute(barrier, first));
            var two = pool.submit(() -> execute(barrier, second));
            return List.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS));
        }
    }

    private static Object execute(CyclicBarrier barrier, Callable<OperationResult> operation) throws Exception {
        barrier.await(10, TimeUnit.SECONDS);
        try {
            return operation.call();
        } catch (ValidationErrorsException | UnauthorizedException e) {
            return e;
        }
    }
}
