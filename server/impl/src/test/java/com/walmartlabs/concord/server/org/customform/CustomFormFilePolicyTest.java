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
import com.walmartlabs.concord.db.AbstractDao;
import com.walmartlabs.concord.server.OperationResult;
import com.walmartlabs.concord.server.org.OrganizationEntry;
import com.walmartlabs.concord.server.org.OrganizationManager;
import com.walmartlabs.concord.server.policy.PolicyManager;
import com.walmartlabs.concord.server.sdk.validation.ValidationErrorsException;
import com.walmartlabs.concord.server.security.Roles;
import com.walmartlabs.concord.server.security.UserPrincipal;
import com.walmartlabs.concord.server.user.UserEntry;
import org.apache.shiro.mgt.SecurityManager;
import org.apache.shiro.subject.SimplePrincipalCollection;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jooq.DSLContext;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class CustomFormFilePolicyTest {

    private final UUID orgId = UUID.randomUUID();
    private final UUID userId = UUID.randomUUID();
    private final OrganizationManager organizations = mock(OrganizationManager.class);
    private final CustomFormFileDao dao = mock(CustomFormFileDao.class);
    private final PolicyManager policies = mock(PolicyManager.class);
    private final CustomFormFileManager manager = new CustomFormFileManager(organizations, null, null, dao, policies);
    private final DSLContext tx = mock(DSLContext.class);

    @BeforeEach
    void setUp() {
        var user = new UserEntry(userId, "user", null, null, null, null, null, null, false, null, false);
        var principal = new UserPrincipal("test", user);
        var subject = mock(Subject.class);
        when(subject.getPrincipals()).thenReturn(new SimplePrincipalCollection(principal, "test"));
        when(subject.hasRole(Roles.ADMIN)).thenReturn(true);
        ThreadContext.bind(mock(SecurityManager.class));
        ThreadContext.bind(subject);
        when(organizations.assertAccess("org", true))
                .thenReturn(new OrganizationEntry(orgId, "org", null, null, null, null));
        when(organizations.assertAccess(tx, orgId, true))
                .thenReturn(new OrganizationEntry(orgId, "org", null, null, null, null));
        when(dao.withOrganizationLock(eq(orgId), any())).thenAnswer(invocation -> {
            AbstractDao.TxResult<?> action = invocation.getArgument(1);
            return action.run(tx);
        });
    }

    @AfterEach
    void tearDown() {
        ThreadContext.unbindSubject();
        ThreadContext.unbindSecurityManager();
    }

    @Test
    void defaultsApplyWithoutPolicy() {
        when(dao.getFileCount(orgId)).thenReturn(100L);
        when(dao.getFileCount(tx, orgId)).thenReturn(100L);
        var capacity = manager.getCapacity("org");
        assertEquals(5L * 1024 * 1024, capacity.maxSize());
        assertEquals(100, capacity.maxFiles());
        var error = assertThrows(ValidationErrorsException.class, () -> upload("new.svg", 1));
        assertTrue(error.getMessage().contains("count limit exceeded"));
        verify(dao, never()).upsert(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void defaultSizeIsEnforcedWithoutPolicy() {
        when(dao.getSize(tx, orgId)).thenReturn(5L * 1024 * 1024);
        assertTrue(assertThrows(ValidationErrorsException.class, () -> upload("new.svg", 1))
                .getMessage().contains("storage quota exceeded"));
        verify(dao, never()).upsert(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void policyLimitsBothStorageAndCount() {
        var rules = PolicyEngineRules.builder()
                .formFileStorageRule(FormFileStorageRule.of(null, 10L, 2L)).build();
        when(policies.get(orgId, null, userId)).thenReturn(new PolicyEngine(rules));
        when(dao.getSize(orgId)).thenReturn(9L);
        when(dao.getSize(tx, orgId)).thenReturn(9L);
        when(dao.getFileCount(orgId)).thenReturn(2L);
        when(dao.getFileCount(tx, orgId)).thenReturn(2L);
        var capacity = manager.getCapacity("org");
        assertEquals(10, capacity.maxSize());
        assertEquals(2, capacity.maxFiles());
        assertTrue(assertThrows(ValidationErrorsException.class, () -> upload("new.svg", 2))
                .getMessage().contains("storage quota exceeded"));
        assertTrue(assertThrows(ValidationErrorsException.class, () -> upload("new.svg", 1))
                .getMessage().contains("count limit exceeded"));
        verify(dao, never()).upsert(any(), any(), any(), any(), any(), any(), any());
        when(dao.getFileCount(tx, orgId)).thenReturn(1L);
        assertEquals(OperationResult.CREATED, upload("new.svg", 1));
    }

    @Test
    void replacementUsesProjectedSizeButDoesNotIncreaseCount() {
        var rules = PolicyEngineRules.builder()
                .formFileStorageRule(FormFileStorageRule.of("Usage {0} exceeds {1}", 10L, 2L)).build();
        when(policies.get(orgId, null, userId)).thenReturn(new PolicyEngine(rules));
        when(dao.getMetadata(tx, orgId, "existing.svg"))
                .thenReturn(new CustomFormFileEntry("existing.svg", "image/svg+xml", 4, CustomFormFileVisibility.PRIVATE));
        when(dao.getSize(tx, orgId)).thenReturn(9L);
        when(dao.getFileCount(orgId)).thenReturn(2L);
        assertEquals(OperationResult.UPDATED, upload("existing.svg", 5));
        var error = assertThrows(ValidationErrorsException.class, () -> upload("existing.svg", 6));
        assertEquals("Usage 11 exceeds 10", error.getMessage());
        verify(dao, never()).getFileCount(tx, orgId);
    }

    private OperationResult upload(String path, int size) {
        return manager.upsert("org", path, "image/svg+xml", CustomFormFileVisibility.PRIVATE, new byte[size]);
    }
}
