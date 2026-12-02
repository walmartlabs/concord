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
import com.walmartlabs.concord.server.org.ResourceAccessEntry;
import com.walmartlabs.concord.server.org.ResourceAccessLevel;
import com.walmartlabs.concord.server.org.ResourceAccessUtils;
import com.walmartlabs.concord.server.org.team.TeamDao;
import com.walmartlabs.concord.server.policy.PolicyManager;
import com.walmartlabs.concord.server.sdk.ConcordApplicationException;
import com.walmartlabs.concord.server.sdk.validation.ValidationErrorsException;
import com.walmartlabs.concord.server.security.Roles;
import com.walmartlabs.concord.server.security.UnauthorizedException;
import com.walmartlabs.concord.server.security.UserPrincipal;
import jakarta.ws.rs.core.Response;
import org.jooq.DSLContext;

import javax.inject.Inject;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public class CustomFormFileManager {

    private final OrganizationManager organizationManager;
    private final OrganizationDao organizationDao;
    private final TeamDao teamDao;
    private final CustomFormFileDao dao;
    private final PolicyManager policyManager;

    @Inject
    public CustomFormFileManager(OrganizationManager organizationManager,
                                 OrganizationDao organizationDao,
                                 TeamDao teamDao,
                                 CustomFormFileDao dao,
                                 PolicyManager policyManager) {
        this.organizationManager = organizationManager;
        this.organizationDao = organizationDao;
        this.teamDao = teamDao;
        this.dao = dao;
        this.policyManager = policyManager;
    }

    public List<CustomFormFileEntry> list(String orgName, int offset, int limit, String filter) {
        if (offset < 0 || limit < 1) {
            throw new ValidationErrorsException("Offset must be non-negative and limit must be positive");
        }
        OrganizationEntry org = organizationManager.assertAccess(orgName, false);
        UUID userId = canReadAllFiles(org) ? null : UserPrincipal.assertCurrent().getId();
        return dao.list(org.getId(), userId, offset, limit, filter);
    }

    public CustomFormFileEntry get(String orgName, String path) {
        return load(orgName, path, true);
    }

    /**
     * Same as {@link #get(String, String)} (including the access checks), but doesn't load the file's content.
     */
    public CustomFormFileEntry getMetadata(String orgName, String path) {
        return load(orgName, path, false);
    }

    private CustomFormFileEntry load(String orgName, String path, boolean withData) {
        UserPrincipal.assertCurrent();
        OrganizationEntry org = organizationDao.getByName(orgName);
        if (org == null) {
            throw new ConcordApplicationException("Organization not found: " + orgName, Response.Status.NOT_FOUND);
        }
        String normalizedPath = normalize(path);
        CustomFormFileEntry entry = withData
                ? dao.get(org.getId(), normalizedPath)
                : dao.getMetadata(org.getId(), normalizedPath);
        if (entry == null) {
            throw new ConcordApplicationException("Custom form file not found: " + path, Response.Status.NOT_FOUND);
        }
        if (entry.visibility() != CustomFormFileVisibility.PUBLIC) {
            assertFileAccess(org, normalizedPath, ResourceAccessLevel.READER);
        }
        return entry;
    }

    public CustomFormFileCapacity getCapacity(String orgName) {
        OrganizationEntry org = organizationManager.assertAccess(orgName, true);
        FormFileStoragePolicy policy = getPolicy(org.getId());
        return new CustomFormFileCapacity(dao.getSize(org.getId()), policy.getMaxSizeInBytes(),
                dao.getFileCount(org.getId()), policy.getMaxFiles());
    }

    public OperationResult upsert(String orgName, String path, String contentType,
                                   CustomFormFileVisibility visibility, byte[] data) {
        OrganizationEntry org = organizationManager.assertAccess(orgName, true);
        String normalizedPath = normalize(path);
        assertContentType(contentType);
        return dao.withOrganizationLock(org.getId(), tx -> {
            OrganizationEntry currentOrg = organizationManager.assertAccess(tx, org.getId(), true);
            CustomFormFileEntry existing = dao.getMetadata(tx, org.getId(), normalizedPath);
            assertUploadAccess(tx, currentOrg, normalizedPath, visibility, existing);
            return upsert(tx, currentOrg, normalizedPath, contentType, visibility, data, existing);
        });
    }

    public FormFileStoragePolicy prepareUpload(String orgName, String path, CustomFormFileVisibility visibility) {
        OrganizationEntry org = organizationManager.assertAccess(orgName, true);
        String normalizedPath = normalize(path);
        CustomFormFileEntry existing = dao.getMetadata(org.getId(), normalizedPath);
        if (existing != null) {
            assertFileAccess(org, normalizedPath, ResourceAccessLevel.WRITER);
            if (visibility != null && visibility != existing.visibility()) {
                assertFileAccess(org, normalizedPath, ResourceAccessLevel.OWNER);
            }
        }
        return getPolicy(org.getId());
    }

    private OperationResult upsert(DSLContext tx, OrganizationEntry org, String path, String contentType,
                                   CustomFormFileVisibility visibility, byte[] data, CustomFormFileEntry existing) {
        FormFileStoragePolicy policy = getPolicy(org.getId());
        long existingSize = existing != null ? existing.size() : 0L;
        long projected = Math.addExact(dao.getSize(tx, org.getId()) - existingSize, data.length);
        CheckResult<FormFileStorageRule, Long> sizeResult = policy.checkSize(projected);
        if (!sizeResult.getDeny().isEmpty()) {
            throw policyViolation(sizeResult.getDeny().getFirst(), policy.getMaxSizeInBytes(),
                    "Custom form file storage quota exceeded: " + policy.getMaxSizeInBytes() + " bytes");
        }

        if (existing == null) {
            CheckResult<FormFileStorageRule, Long> countResult = policy.checkFileCount(dao.getFileCount(tx, org.getId()) + 1);
            if (!countResult.getDeny().isEmpty()) {
                throw policyViolation(countResult.getDeny().getFirst(), policy.getMaxFiles(),
                        "Custom form file count limit exceeded: " + policy.getMaxFiles() + " files");
            }
        }

        CustomFormFileVisibility effectiveVisibility = visibility;
        if (effectiveVisibility == null) {
            effectiveVisibility = existing != null
                    ? existing.visibility()
                    : CustomFormFileVisibility.PRIVATE;
        }

        if (effectiveVisibility == CustomFormFileVisibility.PUBLIC) {
            dao.updateAccessLevel(tx, org.getId(), path, List.of(), true);
        }
        dao.upsert(tx, org.getId(), path, contentType,
                effectiveVisibility, data, UserPrincipal.assertCurrent().getId());
        return existing == null ? OperationResult.CREATED : OperationResult.UPDATED;
    }

    private static void assertContentType(String contentType) {
        if (!CustomFormFileTypes.isAllowed(contentType)) {
            throw new ValidationErrorsException("Content type '" + contentType
                    + "' is not allowed. Form files are limited to web assets such as images, fonts, CSS, JavaScript, JSON, HTML and SVG");
        }
    }

    private void assertUploadAccess(DSLContext tx, OrganizationEntry org, String path,
                                    CustomFormFileVisibility visibility, CustomFormFileEntry existing) {
        if (existing != null) {
            assertAccess(tx, org, path, ResourceAccessLevel.WRITER);
            if (visibility != null && visibility != existing.visibility()) {
                assertAccess(tx, org, path, ResourceAccessLevel.OWNER);
            }
        }
    }

    public OperationResult updateVisibility(String orgName, String path,
                                            CustomFormFileVisibility visibility) {
        OrganizationEntry org = organizationManager.assertAccess(orgName, true);
        String normalizedPath = normalize(path);
        if (visibility == null) {
            throw new ValidationErrorsException("Custom form file visibility is required");
        }
        return dao.withOrganizationLock(org.getId(), tx -> {
            OrganizationEntry currentOrg = organizationManager.assertAccess(tx, org.getId(), true);
            assertFileExists(tx, org.getId(), normalizedPath);
            assertAccess(tx, currentOrg, normalizedPath, ResourceAccessLevel.OWNER);
            if (visibility == CustomFormFileVisibility.PUBLIC) {
                dao.updateAccessLevel(tx, org.getId(), normalizedPath, List.of(), true);
            }
            dao.updateVisibility(tx, org.getId(), normalizedPath, visibility);
            return OperationResult.UPDATED;
        });
    }

    public List<ResourceAccessEntry> getAccessLevel(String orgName, String path) {
        OrganizationEntry org = organizationManager.assertAccess(orgName, true);
        path = normalize(path);
        assertFileExists(org.getId(), path);
        assertFileAccess(org, path, ResourceAccessLevel.READER);
        return dao.getAccessLevel(org.getId(), path);
    }

    public OperationResult updateAccessLevel(String orgName, String path,
                                             Collection<ResourceAccessEntry> entries, boolean replace) {
        OrganizationEntry org = organizationManager.assertAccess(orgName, true);
        String normalizedPath = normalize(path);
        assertFileExists(org.getId(), normalizedPath);
        assertFileAccess(org, normalizedPath, ResourceAccessLevel.OWNER);
        if (entries == null) {
            throw new ValidationErrorsException("Team access entries are required");
        }

        List<ResourceAccessEntry> validatedEntries = new ArrayList<>(entries.size());
        for (ResourceAccessEntry entry : entries) {
            if (entry == null || entry.getLevel() == null) {
                throw new ValidationErrorsException("Team access level is required");
            }
            UUID teamId = entry.getTeamId();
            if (teamId == null) {
                if (entry.getTeamName() == null) {
                    throw new ValidationErrorsException("A team ID or team name is required");
                }
                if (entry.getOrgName() != null && !org.getName().equals(entry.getOrgName())) {
                    throw new ValidationErrorsException("Team must belong to organization: " + org.getName());
                }
                teamId = teamDao.getId(org.getId(), entry.getTeamName());
            }
            if (!org.getId().equals(teamDao.getOrgId(teamId))) {
                throw new ValidationErrorsException("Team must belong to organization: " + org.getName());
            }
            validatedEntries.add(new ResourceAccessEntry(teamId, null, null, entry.getLevel()));
        }
        return dao.withOrganizationLock(org.getId(), tx -> {
            OrganizationEntry currentOrg = organizationManager.assertAccess(tx, org.getId(), true);
            CustomFormFileEntry existing = dao.getMetadata(tx, org.getId(), normalizedPath);
            if (existing == null) {
                throw new ConcordApplicationException("Custom form file not found: " + normalizedPath, Response.Status.NOT_FOUND);
            }
            assertAccess(tx, currentOrg, normalizedPath, ResourceAccessLevel.OWNER);
            if (existing.visibility() == CustomFormFileVisibility.PUBLIC && !validatedEntries.isEmpty()) {
                throw new ValidationErrorsException("Team access cannot be assigned to a public Form File");
            }
            dao.updateAccessLevel(tx, org.getId(), normalizedPath, validatedEntries, replace);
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
            OrganizationEntry currentOrg = organizationManager.assertAccess(tx, org.getId(), true);
            assertFileExists(tx, org.getId(), normalizedOldPath);
            assertAccess(tx, currentOrg, normalizedOldPath, ResourceAccessLevel.WRITER);
            if (dao.getMetadata(tx, org.getId(), normalizedNewPath) != null) {
                throw new ValidationErrorsException("A custom form file already exists at: " + normalizedNewPath);
            }
            if (!dao.rename(tx, org.getId(), normalizedOldPath, normalizedNewPath)) {
                throw new ConcordApplicationException("Custom form file not found: " + normalizedOldPath, Response.Status.NOT_FOUND);
            }
            return OperationResult.UPDATED;
        });
    }

    public OperationResult delete(String orgName, String path) {
        OrganizationEntry org = organizationManager.assertAccess(orgName, true);
        String normalizedPath = normalize(path);
        return dao.withOrganizationLock(org.getId(), tx -> {
            OrganizationEntry currentOrg = organizationManager.assertAccess(tx, org.getId(), true);
            if (dao.getMetadata(tx, org.getId(), normalizedPath) == null) {
                return OperationResult.UPDATED;
            }
            assertAccess(tx, currentOrg, normalizedPath, ResourceAccessLevel.OWNER);
            return dao.delete(tx, org.getId(), normalizedPath) ? OperationResult.DELETED : OperationResult.UPDATED;
        });
    }

    private void assertFileExists(UUID orgId, String path) {
        if (dao.getMetadata(orgId, path) == null) {
            throw new ConcordApplicationException("Custom form file not found: " + path, Response.Status.NOT_FOUND);
        }
    }

    private void assertFileExists(DSLContext tx, UUID orgId, String path) {
        if (dao.getMetadata(tx, orgId, path) == null) {
            throw new ConcordApplicationException("Custom form file not found: " + path, Response.Status.NOT_FOUND);
        }
    }

    private void assertFileAccess(OrganizationEntry org, String path, ResourceAccessLevel level) {
        assertAccess(org, path, level);
    }

    private void assertAccess(OrganizationEntry org, String path, ResourceAccessLevel level) {
        organizationManager.assertAccess(org.getId(), true);
        assertAccess(null, org, path, level);
    }

    private void assertAccess(DSLContext tx, OrganizationEntry org, String path, ResourceAccessLevel level) {
        if (Roles.isAdmin()) {
            return;
        }
        if (level == ResourceAccessLevel.READER && (Roles.isGlobalReader() || Roles.isGlobalWriter())) {
            return;
        }
        if (level == ResourceAccessLevel.WRITER && Roles.isGlobalWriter()) {
            return;
        }

        UserPrincipal principal = UserPrincipal.assertCurrent();
        if (ResourceAccessUtils.isSame(principal, org.getOwner())
                || (tx == null ? dao.isOwner(org.getId(), path, principal.getId()) : dao.isOwner(tx, org.getId(), path, principal.getId()))
                || (tx == null ? dao.hasAccessLevel(org.getId(), path, principal.getId(), ResourceAccessLevel.atLeast(level))
                    : dao.hasAccessLevel(tx, org.getId(), path, principal.getId(), ResourceAccessLevel.atLeast(level)))) {
            return;
        }
        throw new UnauthorizedException("The current user (" + principal.getUsername()
                + ") doesn't have the necessary access level (" + level
                + ") to custom form file: " + path);
    }

    private boolean canReadAllFiles(OrganizationEntry org) {
        return Roles.isAdmin() || Roles.isGlobalReader() || Roles.isGlobalWriter()
                || ResourceAccessUtils.isSame(UserPrincipal.getCurrent(), org.getOwner());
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
