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

import com.walmartlabs.concord.client2.ApiException;
import com.walmartlabs.concord.it.common.ServerClient;
import com.walmartlabs.concord.client2.CustomFormFilesApi;
import com.walmartlabs.concord.client2.OrganizationEntry;
import com.walmartlabs.concord.client2.OrganizationsApi;
import com.walmartlabs.concord.client2.impl.ContentType;
import com.walmartlabs.concord.client2.impl.RequestBody;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class CustomFormFileUploadIT extends AbstractServerIT {

    @Test
    void enforcesDefaultSizeLimitOnMultipartUploads() throws Exception {
        var client = getApiClient();
        var orgName = "org_" + randomString();
        new OrganizationsApi(client).createOrUpdateOrg(new OrganizationEntry().name(orgName));
        var files = new CustomFormFilesApi(client);
        var contentType = ContentType.create("text/plain");
        int maxSize = 5 * 1024 * 1024;

        files.uploadCustomFormFile(orgName, "full.txt", "PRIVATE",
                Map.of("file", RequestBody.create(contentType, new byte[maxSize])));
        assertEquals(maxSize, files.getCustomFormFileCapacity(orgName).getSize().longValue());
        var error = assertThrows(ApiException.class, () -> files.uploadCustomFormFile(orgName, "full.txt", "PRIVATE",
                Map.of("file", RequestBody.create(contentType, new byte[maxSize + 1]))));
        assertEquals(400, error.getCode());
        assertEquals(maxSize, files.getCustomFormFileCapacity(orgName).getSize().longValue());
    }

    @Test
    void servesFilesWithClientCacheHeaders() throws Exception {
        var client = getApiClient();
        var orgName = "org_" + randomString();
        new OrganizationsApi(client).createOrUpdateOrg(new OrganizationEntry().name(orgName));
        var files = new CustomFormFilesApi(client);
        var contentType = ContentType.create("text/plain");

        files.uploadCustomFormFile(orgName, "cached.txt", "PRIVATE",
                Map.of("file", RequestBody.create(contentType, "one".getBytes())));
        var first = get(orgName, "cached.txt", null);
        assertEquals(200, first.statusCode());
        assertEquals("private, max-age=3600", first.headers().firstValue("Cache-Control").orElseThrow());
        String etag = first.headers().firstValue("ETag").orElseThrow();

        var notModified = get(orgName, "cached.txt", etag);
        assertEquals(304, notModified.statusCode());
        assertEquals(etag, notModified.headers().firstValue("ETag").orElseThrow());

        files.uploadCustomFormFile(orgName, "cached.txt", "PRIVATE",
                Map.of("file", RequestBody.create(contentType, "two".getBytes())));
        var changed = get(orgName, "cached.txt", etag);
        assertEquals(200, changed.statusCode());
        assertEquals("two", changed.body());
        assertNotEquals(etag, changed.headers().firstValue("ETag").orElseThrow());
    }

    private static HttpResponse<String> get(String orgName, String path, String ifNoneMatch) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(ITConstants.SERVER_URL + "/api/v1/org/" + orgName + "/formfiles/" + path))
                .header("Authorization", ServerClient.DEFAULT_API_KEY);
        if (ifNoneMatch != null) {
            request.header("If-None-Match", ifNoneMatch);
        }
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
