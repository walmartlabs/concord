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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * JSON store query definitions and execution.
 */
public class JsonStoreQueryIT extends AbstractServerIT {

    private String orgName;

    @BeforeEach
    public void init() throws Exception {
        orgName = "org_" + randomString();
        new OrganizationsApi(getApiClient())
                .createOrUpdateOrg(new OrganizationEntry().name(orgName));
    }

    @Test
    public void testLifecycle() throws Exception {
        var storeName = createStore();
        var queryName = "query_" + randomString();

        var queryApi = new JsonStoreQueryApi(getApiClient());

        var result = queryApi.createOrUpdateJsonStoreQuery(orgName, storeName, query(queryName, "select item_data from json_store_data"));
        assertEquals(GenericOperationResult.ResultEnum.CREATED, result.getResult());

        result = queryApi.createOrUpdateJsonStoreQuery(orgName, storeName, query(queryName, "select item_data from json_store_data"));
        assertEquals(GenericOperationResult.ResultEnum.ALREADY_EXISTS, result.getResult());

        result = queryApi.createOrUpdateJsonStoreQuery(orgName, storeName, query(queryName, "select item_path from json_store_data"));
        assertEquals(GenericOperationResult.ResultEnum.UPDATED, result.getResult());

        var entry = queryApi.getJsonStoreQuery(orgName, storeName, queryName);
        assertEquals(queryName, entry.getName());
        assertEquals("select item_path from json_store_data", entry.getText());

        var queries = queryApi.listJsonStoreQueries(orgName, storeName, null, null, null);
        assertEquals(List.of(queryName), queries.stream().map(JsonStoreQueryEntry::getName).toList());

        result = queryApi.deleteJsonStoreQuery(orgName, storeName, queryName);
        assertEquals(GenericOperationResult.ResultEnum.DELETED, result.getResult());

        assertTrue(queryApi.listJsonStoreQueries(orgName, storeName, null, null, null).isEmpty());

        var e = assertThrows(ApiException.class, () -> queryApi.deleteJsonStoreQuery(orgName, storeName, queryName));
        assertEquals(400, e.getCode(), e.getResponseBody());
    }

    @Test
    public void testEmptyQueryIsRejected() throws Exception {
        var storeName = createStore();
        var queryApi = new JsonStoreQueryApi(getApiClient());

        var e = assertThrows(ApiException.class,
                () -> queryApi.createOrUpdateJsonStoreQuery(orgName, storeName, query("query_" + randomString(), " ")));
        assertEquals(400, e.getCode(), e.getResponseBody());

        assertTrue(queryApi.listJsonStoreQueries(orgName, storeName, null, null, null).isEmpty());
    }

    @Test
    public void testExecNamedQuery() throws Exception {
        var storeName = createStore();
        putItem(storeName, "a", Map.of("kind", "x"));
        putItem(storeName, "b", Map.of("kind", "y"));

        var queryName = "query_" + randomString();
        var queryApi = new JsonStoreQueryApi(getApiClient());
        queryApi.createOrUpdateJsonStoreQuery(orgName, storeName,
                query(queryName, "select item_data from json_store_data order by item_path"));

        var result = queryApi.execJsonStoreQuery(orgName, storeName, queryName, null);
        assertEquals(List.of(Map.of("kind", "x"), Map.of("kind", "y")), result);
    }

    @Test
    public void testExecNamedQueryWithParams() throws Exception {
        var storeName = createStore();
        putItem(storeName, "a", Map.of("kind", "x"));
        putItem(storeName, "b", Map.of("kind", "y"));

        var queryName = "query_" + randomString();
        var queryApi = new JsonStoreQueryApi(getApiClient());
        queryApi.createOrUpdateJsonStoreQuery(orgName, storeName,
                query(queryName, "select item_data from json_store_data where item_data @> ?::jsonb"));

        var result = queryApi.execJsonStoreQuery(orgName, storeName, queryName, Map.of("kind", "y"));
        assertEquals(List.of(Map.of("kind", "y")), result);

        result = queryApi.execJsonStoreQuery(orgName, storeName, queryName, Map.of("kind", "z"));
        assertTrue(result.isEmpty(), "Unexpected result: " + result);
    }

    @Test
    public void testExecUnknownQuery() throws Exception {
        var storeName = createStore();
        var queryApi = new JsonStoreQueryApi(getApiClient());

        var e = assertThrows(ApiException.class,
                () -> queryApi.execJsonStoreQuery(orgName, storeName, "query_" + randomString(), null));
        assertEquals(400, e.getCode(), e.getResponseBody());
    }

    @Test
    public void testExecQueryTextWithMaxLimit() throws Exception {
        var storeName = createStore();
        putItem(storeName, "a", Map.of("n", 1));
        putItem(storeName, "b", Map.of("n", 2));
        putItem(storeName, "c", Map.of("n", 3));

        var result = execQueryText(storeName, "select item_data from json_store_data order by item_path", 2);
        assertEquals(List.of(Map.of("n", 1), Map.of("n", 2)), result);

        // a trailing semicolon is allowed
        result = execQueryText(storeName, "select item_data from json_store_data order by item_path;", 5);
        assertEquals(List.of(Map.of("n", 1), Map.of("n", 2), Map.of("n", 3)), result);
    }

    @Test
    public void testExecIsScopedToStore() throws Exception {
        var storeA = createStore();
        putItem(storeA, "a", Map.of("store", "A"));

        var storeB = createStore();
        putItem(storeB, "b", Map.of("store", "B"));

        var queryName = "query_" + randomString();
        var queryApi = new JsonStoreQueryApi(getApiClient());
        queryApi.createOrUpdateJsonStoreQuery(orgName, storeA, query(queryName, "select item_data from json_store_data"));

        var result = queryApi.execJsonStoreQuery(orgName, storeA, queryName, null);
        assertEquals(List.of(Map.of("store", "A")), result);

        assertEquals(List.of(Map.of("store", "B")), execQueryText(storeB, "select item_data from json_store_data", 10));
    }

    @Test
    public void testQueriesRequireOrgAccess() throws Exception {
        var storeName = createStore();
        var queryName = "query_" + randomString();
        new JsonStoreQueryApi(getApiClient()).createOrUpdateJsonStoreQuery(orgName, storeName,
                query(queryName, "select item_data from json_store_data"));

        var userName = "user_" + randomString();
        new UsersApi(getApiClient()).createOrUpdateUser(new CreateUserRequest()
                .username(userName)
                .type(CreateUserRequest.TypeEnum.LOCAL));
        var apiKey = new ApiKeysApi(getApiClient())
                .createUserApiKey(new CreateApiKeyRequest().username(userName))
                .getKey();

        var queryApi = new JsonStoreQueryApi(getApiClientForKey(apiKey));

        var e = assertThrows(ApiException.class, () -> queryApi.listJsonStoreQueries(orgName, storeName, null, null, null));
        assertNotOrgMember(e);

        e = assertThrows(ApiException.class, () -> queryApi.getJsonStoreQuery(orgName, storeName, queryName));
        assertNotOrgMember(e);

        e = assertThrows(ApiException.class, () -> queryApi.execJsonStoreQuery(orgName, storeName, queryName, null));
        assertNotOrgMember(e);

        e = assertThrows(ApiException.class, () -> queryApi.createOrUpdateJsonStoreQuery(orgName, storeName,
                query(queryName, "select item_path from json_store_data")));
        assertNotOrgMember(e);

        e = assertThrows(ApiException.class, () -> queryApi.deleteJsonStoreQuery(orgName, storeName, queryName));
        assertNotOrgMember(e);

        // the query is unchanged
        var entry = new JsonStoreQueryApi(getApiClient()).getJsonStoreQuery(orgName, storeName, queryName);
        assertEquals("select item_data from json_store_data", entry.getText());
    }

    private static void assertNotOrgMember(ApiException e) {
        assertTrue(e.getResponseBody().contains("doesn't belong to the specified organization"), e.getResponseBody());
    }

    private String createStore() throws ApiException {
        var storeName = "store_" + randomString();
        new JsonStoreApi(getApiClient())
                .createOrUpdateJsonStore(orgName, new JsonStoreRequest().name(storeName));
        return storeName;
    }

    private void putItem(String storeName, String itemPath, Object data) throws ApiException {
        new JsonStoreDataApi(getApiClient())
                .updateJsonStoreData(orgName, storeName, itemPath, data);
    }

    private List<?> execQueryText(String storeName, String text, int maxLimit) throws Exception {
        var client = getApiClient();
        var path = "/api/v1/org/" + ApiClient.urlEncode(orgName)
                + "/jsonstore/" + ApiClient.urlEncode(storeName)
                + "/execQuery?maxLimit=" + maxLimit;

        var request = client.requestBuilder()
                .uri(URI.create(client.getBaseUri() + path))
                .header("Content-Type", "text/plain")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(text))
                .build();

        var response = client.getHttpClient().send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            assertEquals(200, response.statusCode());
            return fromJson(body, List.class);
        }
    }

    private static JsonStoreQueryRequest query(String name, String text) {
        return new JsonStoreQueryRequest()
                .name(name)
                .text(text);
    }
}
