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

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Validation of cron trigger definitions when repositories are added.
 */
public class CronTriggerValidationIT extends AbstractServerIT {

    private final String orgName = "org_" + randomString();
    private final String projectName = "project_" + randomString();

    @BeforeEach
    public void init() throws Exception {
        new OrganizationsApi(getApiClient())
                .createOrUpdateOrg(new OrganizationEntry().name(orgName));
        new ProjectsApi(getApiClient())
                .createOrUpdateProject(orgName, new ProjectEntry().name(projectName));
    }

    @AfterEach
    public void cleanup() throws Exception {
        new ProjectsApi(getApiClient()).deleteProject(orgName, projectName);
    }

    @Test
    public void testMonthAndWeekdayNames() throws Exception {
        var repoName = "repo_" + randomString();
        addRepository(repoName, "cronTriggerValidation/names");

        var triggers = new TriggersApi(getApiClient()).listTriggers(orgName, projectName, repoName);
        var specs = triggers.stream()
                .filter(t -> "cron".equals(t.getEventSource()))
                .map(t -> (String) t.getConditions().get("spec"))
                .sorted()
                .toList();
        assertEquals(List.of("15 4 * Feb-Mar sun", "15 4 1 JAN *"), specs);

        var result = new RepositoriesApi(getApiClient()).validateRepository(orgName, projectName, repoName);
        assertTrue(result.getOk());
        assertTrue(result.getErrors() == null || result.getErrors().isEmpty(), "Unexpected errors: " + result.getErrors());
    }

    @Test
    public void testInvalidSpec() throws Exception {
        assertRejected("cronTriggerValidation/invalidSpec", "Value 61 not in range");
    }

    @Test
    public void testMissingSpec() throws Exception {
        assertRejected("cronTriggerValidation/missingSpec", "'spec' not found");
    }

    @Test
    public void testInvalidTimezone() throws Exception {
        assertRejected("cronTriggerValidation/invalidTimezone", "Unknown timezone: 'Not/A_Timezone'");
    }

    private void assertRejected(String resource, String expectedError) throws Exception {
        var repoName = "repo_" + randomString();
        var e = assertThrows(ApiException.class, () -> addRepository(repoName, resource));
        assertTrue(e.getResponseBody().contains(expectedError), e.getResponseBody());

        var repos = new RepositoriesApi(getApiClient()).listRepositories(orgName, projectName, null, null, null);
        assertTrue(repos.stream().noneMatch(r -> repoName.equals(r.getName())), "Unexpected repositories: " + repos);
    }

    private void addRepository(String repoName, String resource) throws Exception {
        new RepositoriesApi(getApiClient()).createOrUpdateRepository(orgName, projectName, new RepositoryEntry()
                .name(repoName)
                .url(createRepo(resource))
                .branch("master"));
    }
}
