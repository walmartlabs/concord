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

import com.walmartlabs.concord.policyengine.CheckResult;
import com.walmartlabs.concord.policyengine.FormFileStoragePolicy;
import com.walmartlabs.concord.policyengine.FormFileStorageRule;
import com.walmartlabs.concord.policyengine.PolicyEngine;
import com.walmartlabs.concord.server.OperationResult;
import com.walmartlabs.concord.server.org.OrganizationDao;
import com.walmartlabs.concord.server.org.OrganizationEntry;
import com.walmartlabs.concord.server.org.OrganizationManager;
import com.walmartlabs.concord.server.policy.PolicyManager;
import com.walmartlabs.concord.server.sdk.ConcordApplicationException;
import com.walmartlabs.concord.server.sdk.validation.ValidationErrorsException;
import com.walmartlabs.concord.server.security.UserPrincipal;
import jakarta.ws.rs.core.Response;

import javax.inject.Inject;
import java.text.MessageFormat;
import java.util.List;
import java.util.UUID;

public class CustomFormFileManager {

    private final OrganizationManager organizationManager;
    private final OrganizationDao organizationDao;
    private final CustomFormFileDao dao;
    private final PolicyManager policyManager;

    @Inject
    public CustomFormFileManager(OrganizationManager organizationManager,
                                 OrganizationDao organizationDao,
                                 CustomFormFileDao dao,
                                 PolicyManager policyManager) {
        this.organizationManager = organizationManager;
        this.organizationDao = organizationDao;
        this.dao = dao;
        this.policyManager = policyManager;
    }

    public List<CustomFormFileEntry> list(String orgName) {
        OrganizationEntry org = organizationManager.assertAccess(orgName, true);
        return dao.list(org.getId());
    }

    public CustomFormFileEntry get(String orgName, String path) {
        OrganizationEntry org = organizationDao.getByName(orgName);
        if (org == null) {
            throw new ConcordApplicationException("Organization not found: " + orgName, Response.Status.NOT_FOUND);
        }
        CustomFormFileEntry entry = dao.get(org.getId(), normalize(path));
        if (entry == null) {
            throw new ConcordApplicationException("Custom form file not found: " + path, Response.Status.NOT_FOUND);
        }
        if (entry.visibility() == CustomFormFileVisibility.PUBLIC) {
            return entry;
        }
        organizationManager.assertAccess(org.getId(), true);
        return entry;
    }

    public CustomFormFileCapacity getCapacity(String orgName) {
        OrganizationEntry org = organizationManager.assertAccess(orgName, true);
        return new CustomFormFileCapacity(dao.getSize(org.getId()), getPolicy(org.getId()).getMaxSizeInBytes());
    }

    public OperationResult upsert(String orgName, String path, String contentType,
                                   CustomFormFileVisibility visibility, byte[] data) {
        OrganizationEntry org = organizationManager.assertAccess(orgName, true);
        String normalizedPath = normalize(path);
        return dao.withOrganizationLock(org.getId(), tx -> {
            OrganizationEntry currentOrg = organizationManager.assertAccess(tx, org.getId(), true);
            FormFileStoragePolicy policy = getPolicy(currentOrg.getId());
            CustomFormFileEntry existing = dao.getMetadata(tx, currentOrg.getId(), normalizedPath);
            long existingSize = existing != null ? existing.size() : 0L;
            long projected = Math.addExact(dao.getSize(tx, currentOrg.getId()) - existingSize, data.length);
            CheckResult<FormFileStorageRule, Long> result = policy.checkSize(projected);
            if (!result.getDeny().isEmpty()) {
                throw policyViolation(result.getDeny().get(0), policy.getMaxSizeInBytes(),
                        "Custom form file storage quota exceeded: " + policy.getMaxSizeInBytes() + " bytes");
            }

            CustomFormFileVisibility effectiveVisibility = visibility;
            if (effectiveVisibility == null) {
                effectiveVisibility = existing != null ? existing.visibility() : CustomFormFileVisibility.PRIVATE;
            }
            dao.upsert(tx, currentOrg.getId(), normalizedPath,
                    contentType == null || contentType.isBlank() ? "application/octet-stream" : contentType,
                    effectiveVisibility, data, UserPrincipal.assertCurrent().getId());
            return existing == null ? OperationResult.CREATED : OperationResult.UPDATED;
        });
    }

    public FormFileStoragePolicy prepareUpload(String orgName, String path, CustomFormFileVisibility visibility) {
        OrganizationEntry org = organizationManager.assertAccess(orgName, true);
        normalize(path);
        return getPolicy(org.getId());
    }

    public OperationResult updateVisibility(String orgName, String path,
                                            CustomFormFileVisibility visibility) {
        OrganizationEntry org = organizationManager.assertAccess(orgName, true);
        String normalizedPath = normalize(path);
        return dao.withOrganizationLock(org.getId(), tx -> {
            organizationManager.assertAccess(tx, org.getId(), true);
            if (dao.getMetadata(tx, org.getId(), normalizedPath) == null) {
                throw new ConcordApplicationException("Custom form file not found: " + normalizedPath, Response.Status.NOT_FOUND);
            }
            dao.updateVisibility(tx, org.getId(), normalizedPath, visibility);
            return OperationResult.UPDATED;
        });
    }

    public OperationResult rename(String orgName, String oldPath, String newPath) {
        OrganizationEntry org = organizationManager.assertAccess(orgName, true);

        String normalizedOldPath = normalize(oldPath);
        String normalizedNewPath = normalize(newPath);
        if (normalizedOldPath.equals(normalizedNewPath)) {
            return OperationResult.UPDATED;
        }
        return dao.withOrganizationLock(org.getId(), tx -> {
            organizationManager.assertAccess(tx, org.getId(), true);
            if (dao.getMetadata(tx, org.getId(), normalizedOldPath) == null) {
                throw new ConcordApplicationException("Custom form file not found: " + normalizedOldPath, Response.Status.NOT_FOUND);
            }
            if (dao.getMetadata(tx, org.getId(), normalizedNewPath) != null) {
                throw new ValidationErrorsException("A custom form file already exists at: " + normalizedNewPath);
            }
            dao.rename(tx, org.getId(), normalizedOldPath, normalizedNewPath);
            return OperationResult.UPDATED;
        });
    }

    public OperationResult delete(String orgName, String path) {
        OrganizationEntry org = organizationManager.assertAccess(orgName, true);
        String normalizedPath = normalize(path);
        return dao.withOrganizationLock(org.getId(), tx -> {
            organizationManager.assertAccess(tx, org.getId(), true);
            return dao.delete(tx, org.getId(), normalizedPath) ? OperationResult.DELETED : OperationResult.UPDATED;
        });
    }

    private FormFileStoragePolicy getPolicy(UUID orgId) {
        PolicyEngine policy = policyManager.get(orgId, null, UserPrincipal.assertCurrent().getId());
        return policy == null ? new FormFileStoragePolicy(null) : policy.getFormFileStoragePolicy();
    }

    private static ValidationErrorsException policyViolation(CheckResult.Item<FormFileStorageRule, Long> violation,
                                                             long limit, String defaultMessage) {
        String msg = violation.getRule().msg();
        return new ValidationErrorsException(msg == null
                ? defaultMessage
                : MessageFormat.format(msg, violation.getEntity(), limit));
    }

    private static String normalize(String path) {
        if (path == null || path.isBlank()) {
            throw new ValidationErrorsException("Custom form file path is required");
        }

        String value = path.replace('\\', '/');
        while (value.startsWith("/")) {
            value = value.substring(1);
        }
        if (value.isBlank() || value.contains("../") || value.equals("..")
                || value.startsWith("./") || value.contains("//")) {
            throw new ValidationErrorsException("Invalid custom form file path: " + path);
        }
        return value;
    }
}
