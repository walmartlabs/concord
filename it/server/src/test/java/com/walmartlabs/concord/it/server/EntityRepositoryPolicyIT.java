package com.walmartlabs.concord.it.server;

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

import com.walmartlabs.concord.client2.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Entity policies for repositories must be enforced when the repositories
 * are submitted as a part of a project create/update request.
 */
class EntityRepositoryPolicyIT extends AbstractServerIT {

    private final String orgName = "org_" + randomString();
    private final String policyName = "policy_" + randomString();
    private final String deniedRepoName = "denied_" + randomString();

    @BeforeEach
    void init() throws Exception {
        new OrganizationsApi(getApiClient())
                .createOrUpdateOrg(new OrganizationEntry().name(orgName));

        var rule = new HashMap<String, Object>();
        rule.put("msg", "test-rule");
        rule.put("action", "create|update");
        rule.put("entity", "repository");
        rule.put("conditions", Map.of("entity", Map.of("name", deniedRepoName)));

        var entity = Map.of("deny", List.of(rule));

        var policyApi = new PolicyApi(getApiClient());
        policyApi.createOrUpdatePolicy(new PolicyEntry()
                .name(policyName)
                .rules(Map.of("entity", entity)));
        policyApi.linkPolicy(policyName, new PolicyLinkEntry().orgName(orgName));
    }

    @AfterEach
    void cleanup() throws Exception {
        new PolicyApi(getApiClient()).deletePolicy(policyName);
    }

    @Test
    void testCreateProjectWithDeniedRepository() {
        var projectsApi = new ProjectsApi(getApiClient());
        var projectName = "project_" + randomString();

        var e = assertThrows(ApiException.class,
                () -> projectsApi.createOrUpdateProject(orgName, project(projectName, deniedRepoName)));
        assertTrue(e.getResponseBody().contains("Action forbidden: test-rule"));

        assertThrows(ApiException.class, () -> projectsApi.getProject(orgName, projectName));
    }

    @Test
    void testUpdateProjectWithDeniedRepository() throws Exception {
        var projectsApi = new ProjectsApi(getApiClient());
        var projectName = "project_" + randomString();
        var allowedRepoName = "allowed_" + randomString();

        var createResp = projectsApi.createOrUpdateProject(orgName, project(projectName, allowedRepoName));
        assertTrue(createResp.getOk());

        var e = assertThrows(ApiException.class,
                () -> projectsApi.createOrUpdateProject(orgName, project(projectName, deniedRepoName)));
        assertTrue(e.getResponseBody().contains("Action forbidden: test-rule"));

        // the previous repositories must stay intact
        var repoNames = new RepositoriesApi(getApiClient())
                .listRepositories(orgName, projectName, null, null, null).stream()
                .map(RepositoryEntry::getName)
                .toList();
        assertEquals(List.of(allowedRepoName), repoNames);
    }

    private static ProjectEntry project(String projectName, String repoName) {
        // disabled repositories are not cloned, so the URL doesn't need to be reachable
        return new ProjectEntry()
                .name(projectName)
                .repositories(Map.of(repoName, new RepositoryEntry()
                        .name(repoName)
                        .url("http://localhost/" + repoName + ".git")
                        .branch("main")
                        .disabled(true)));
    }
}
