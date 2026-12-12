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
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Entity policies for projects, repositories, secrets, triggers
 * and JSON stores.
 */
public class EntityPolicyIT extends AbstractServerIT {

    private static final String RULE_MSG = "test-rule";

    private final String orgName = "org_" + randomString();
    private final String policyName = "policy_" + randomString();

    private boolean policyCreated;

    @BeforeEach
    public void init() throws Exception {
        new OrganizationsApi(getApiClient())
                .createOrUpdateOrg(new OrganizationEntry().name(orgName));
    }

    @AfterEach
    public void cleanup() throws Exception {
        if (policyCreated) {
            new PolicyApi(getApiClient()).deletePolicy(policyName);
        }
    }

    @Test
    public void testProjectCreateDenied() throws Exception {
        var projectName = "denied_" + randomString();
        denyEntity("project", "create", Map.of("name", projectName));

        var projectsApi = new ProjectsApi(getApiClient());
        var e = assertThrows(ApiException.class,
                () -> projectsApi.createOrUpdateProject(orgName, new ProjectEntry().name(projectName)));
        assertForbidden(e);

        assertThrows(ApiException.class, () -> projectsApi.getProject(orgName, projectName));
    }

    @Test
    public void testProjectUpdateDenied() throws Exception {
        var projectName = "project_" + randomString();
        denyEntity("project", "update", Map.of("visibility", "PUBLIC"));

        var projectsApi = new ProjectsApi(getApiClient());
        projectsApi.createOrUpdateProject(orgName, new ProjectEntry()
                .name(projectName)
                .visibility(ProjectEntry.VisibilityEnum.PRIVATE));

        var e = assertThrows(ApiException.class,
                () -> projectsApi.createOrUpdateProject(orgName, new ProjectEntry()
                        .name(projectName)
                        .visibility(ProjectEntry.VisibilityEnum.PUBLIC)));
        assertForbidden(e);

        var project = projectsApi.getProject(orgName, projectName);
        assertEquals(ProjectEntry.VisibilityEnum.PRIVATE, project.getVisibility());
    }

    @Test
    public void testRepositoryCreateDenied() throws Exception {
        var projectName = createProject();
        var repoName = "denied_" + randomString();
        denyEntity("repository", "create", Map.of("name", repoName));

        var repositoriesApi = new RepositoriesApi(getApiClient());
        var e = assertThrows(ApiException.class,
                () -> repositoriesApi.createOrUpdateRepository(orgName, projectName, new RepositoryEntry()
                        .name(repoName)
                        .url("http://localhost/" + repoName + ".git")
                        .branch("main")
                        .disabled(true)));
        assertForbidden(e);

        var repos = repositoriesApi.listRepositories(orgName, projectName, null, null, null);
        assertTrue(repos.isEmpty(), "Unexpected repositories: " + repos);
    }

    @Test
    public void testSecretCreateDenied() throws Exception {
        var projectName = createProject();
        var secretName = "denied_" + randomString();
        denyEntity("secret", "create", Map.of("name", secretName));

        var e = assertThrows(ApiException.class,
                () -> addPlainSecretWithProjectNames(orgName, secretName, Set.of(projectName), false, null, "value".getBytes()));
        assertForbidden(e);

        var secrets = new SecretsV2Api(getApiClient()).listSecrets(orgName, null, null, null);
        assertTrue(secrets.stream().noneMatch(s -> secretName.equals(s.getName())), "Unexpected secrets: " + secrets);
    }

    @Test
    public void testTriggerCreateDenied() throws Exception {
        var projectName = createProject();
        var repoName = "repo_" + randomString();
        denyEntity("trigger", "create", Map.of("eventSource", "cron"));

        var repositoriesApi = new RepositoriesApi(getApiClient());
        var e = assertThrows(ApiException.class,
                () -> repositoriesApi.createOrUpdateRepository(orgName, projectName, new RepositoryEntry()
                        .name(repoName)
                        .url(createRepo("entityPolicyTrigger"))
                        .branch("master")));
        // reported as a repository refresh error
        assertTrue(e.getResponseBody().contains("Action forbidden: " + RULE_MSG), e.getResponseBody());

        var repos = repositoriesApi.listRepositories(orgName, projectName, null, null, null);
        assertTrue(repos.isEmpty(), "Unexpected repositories: " + repos);
    }

    @Test
    public void testJsonStoreCreateDenied() throws Exception {
        var storeName = "denied_" + randomString();
        denyEntity("jsonStore", "create", Map.of("name", storeName));

        var jsonStoreApi = new JsonStoreApi(getApiClient());
        var e = assertThrows(ApiException.class,
                () -> jsonStoreApi.createOrUpdateJsonStore(orgName, new JsonStoreRequest().name(storeName)));
        assertForbidden(e);

        var stores = jsonStoreApi.listJsonStores(orgName, null, null, null);
        assertTrue(stores.isEmpty(), "Unexpected stores: " + stores);
    }

    @Test
    public void testJsonStoreItemUpdateDenied() throws Exception {
        var storeName = createStore();
        var itemPath = "denied_" + randomString();
        denyEntity("jsonStoreItem", "update", Map.of("path", itemPath));

        var dataApi = new JsonStoreDataApi(getApiClient());
        var e = assertThrows(ApiException.class,
                () -> dataApi.updateJsonStoreData(orgName, storeName, itemPath, Map.of("x", "y")));
        assertForbidden(e);

        // other items are not affected
        dataApi.updateJsonStoreData(orgName, storeName, "allowed", Map.of("x", "y"));

        var items = dataApi.listJsonStoreData(orgName, storeName, null, null, null);
        assertEquals(List.of("allowed"), items);
    }

    @Test
    public void testJsonStoreQueryCreateDenied() throws Exception {
        var storeName = createStore();
        var queryName = "denied_" + randomString();
        denyEntity("jsonStoreQuery", "create", Map.of("name", queryName));

        var queryApi = new JsonStoreQueryApi(getApiClient());
        var e = assertThrows(ApiException.class,
                () -> queryApi.createOrUpdateJsonStoreQuery(orgName, storeName, new JsonStoreQueryRequest()
                        .name(queryName)
                        .text("select item_data from json_store_data")));
        assertForbidden(e);

        var queries = queryApi.listJsonStoreQueries(orgName, storeName, null, null, null);
        assertTrue(queries.isEmpty(), "Unexpected queries: " + queries);
    }

    @Test
    public void testJsonStoreQueryUpdateDenied() throws Exception {
        var storeName = createStore();
        var queryName = "query_" + randomString();

        var queryApi = new JsonStoreQueryApi(getApiClient());
        var created = queryApi.createOrUpdateJsonStoreQuery(orgName, storeName, new JsonStoreQueryRequest()
                .name(queryName)
                .text("select item_data from json_store_data"));
        assertEquals(GenericOperationResult.ResultEnum.CREATED, created.getResult());

        denyEntity("jsonStoreQuery", "update", Map.of("name", queryName));

        var e = assertThrows(ApiException.class,
                () -> queryApi.createOrUpdateJsonStoreQuery(orgName, storeName, new JsonStoreQueryRequest()
                        .name(queryName)
                        .text("select item_path from json_store_data")));
        assertForbidden(e);

        var query = queryApi.getJsonStoreQuery(orgName, storeName, queryName);
        assertEquals("select item_data from json_store_data", query.getText());
    }

    private String createProject() throws ApiException {
        var projectName = "project_" + randomString();
        new ProjectsApi(getApiClient())
                .createOrUpdateProject(orgName, new ProjectEntry().name(projectName));
        return projectName;
    }

    private String createStore() throws ApiException {
        var storeName = "store_" + randomString();
        new JsonStoreApi(getApiClient())
                .createOrUpdateJsonStore(orgName, new JsonStoreRequest().name(storeName));
        return storeName;
    }

    private void denyEntity(String entity, String action, Map<String, Object> entityConditions) throws ApiException {
        var rule = Map.of(
                "msg", RULE_MSG,
                "entity", entity,
                "action", action,
                "conditions", Map.of("entity", entityConditions));

        var policyApi = new PolicyApi(getApiClient());
        policyApi.createOrUpdatePolicy(new PolicyEntry()
                .name(policyName)
                .rules(Map.of("entity", Map.of("deny", List.of(rule)))));
        policyCreated = true;

        policyApi.linkPolicy(policyName, new PolicyLinkEntry().orgName(orgName));
    }

    private static void assertForbidden(ApiException e) {
        assertEquals(400, e.getCode(), e.getResponseBody());
        assertTrue(e.getResponseBody().contains("Action forbidden: " + RULE_MSG), e.getResponseBody());
    }
}
