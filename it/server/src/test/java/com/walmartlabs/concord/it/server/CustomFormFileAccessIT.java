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
import com.walmartlabs.concord.client2.impl.ContentType;
import com.walmartlabs.concord.client2.impl.RequestBody;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

public class CustomFormFileAccessIT extends AbstractServerIT {

    @Test
    public void testOrganizationMemberCanUpload() throws Exception {
        ApiClient adminClient = getApiClient();
        String orgName = "org_" + randomString();
        new OrganizationsApi(adminClient).createOrUpdateOrg(new OrganizationEntry().name(orgName));

        String username = "user_" + randomString();
        new UsersApi(adminClient).createOrUpdateUser(new CreateUserRequest()
                .username(username)
                .type(CreateUserRequest.TypeEnum.LOCAL));
        String memberTeam = "members_" + randomString();
        new TeamsApi(adminClient).createOrUpdateTeam(orgName, new TeamEntry().name(memberTeam));
        new TeamsApi(adminClient).addUsersToTeam(orgName, memberTeam, false,
                Collections.singletonList(new TeamUserEntry()
                        .username(username)
                        .role(TeamUserEntry.RoleEnum.MEMBER)));
        CreateApiKeyResponse memberKey = new ApiKeysApi(adminClient).createUserApiKey(new CreateApiKeyRequest()
                .username(username)
                .userType(CreateApiKeyRequest.UserTypeEnum.LOCAL));

        String filePath = "forms/shared/logo.svg";
        CustomFormFilesApi memberFilesApi = new CustomFormFilesApi(getApiClientForKey(memberKey.getKey()));
        memberFilesApi.uploadCustomFormFile(orgName, filePath, "PRIVATE",
                Map.of("file", RequestBody.create(ContentType.create("image/svg+xml"),
                        "<svg/>".getBytes(StandardCharsets.UTF_8))));

        String writer = "writer_" + randomString();
        new UsersApi(adminClient).createOrUpdateUser(new CreateUserRequest()
                .username(writer)
                .type(CreateUserRequest.TypeEnum.LOCAL));
        String writerTeam = "writers_" + randomString();
        new TeamsApi(adminClient).createOrUpdateTeam(orgName, new TeamEntry().name(writerTeam));
        new TeamsApi(adminClient).addUsersToTeam(orgName, writerTeam, false,
                Collections.singletonList(new TeamUserEntry()
                        .username(writer)
                        .role(TeamUserEntry.RoleEnum.MEMBER)));
        CreateApiKeyResponse writerKey = new ApiKeysApi(adminClient).createUserApiKey(new CreateApiKeyRequest()
                .username(writer)
                .userType(CreateApiKeyRequest.UserTypeEnum.LOCAL));
        memberFilesApi.updateCustomFormFileAccess(orgName, filePath, Collections.singletonList(
                new ResourceAccessEntry().teamName(writerTeam).level(ResourceAccessEntry.LevelEnum.WRITER)));

        CustomFormFilesApi writerFilesApi = new CustomFormFilesApi(getApiClientForKey(writerKey.getKey()));
        writerFilesApi.uploadCustomFormFile(orgName, filePath, "PRIVATE",
                Map.of("file", RequestBody.create(ContentType.create("image/svg+xml"),
                        "<svg>updated</svg>".getBytes(StandardCharsets.UTF_8))));
        try {
            writerFilesApi.deleteCustomFormFile(orgName, filePath);
            fail("A team Writer must not be able to delete Form Files");
        } catch (ApiException e) {
            assertEquals(403, e.getCode());
        }

        String outsider = "outsider_" + randomString();
        new UsersApi(adminClient).createOrUpdateUser(new CreateUserRequest()
                .username(outsider)
                .type(CreateUserRequest.TypeEnum.LOCAL));
        CreateApiKeyResponse outsiderKey = new ApiKeysApi(adminClient).createUserApiKey(new CreateApiKeyRequest()
                .username(outsider)
                .userType(CreateApiKeyRequest.UserTypeEnum.LOCAL));
        CustomFormFilesApi outsiderFilesApi = new CustomFormFilesApi(getApiClientForKey(outsiderKey.getKey()));
        try {
            outsiderFilesApi.uploadCustomFormFile(orgName, "outside.svg", "PUBLIC",
                    Map.of("file", RequestBody.create(ContentType.create("image/svg+xml"),
                            "<svg/>".getBytes(StandardCharsets.UTF_8))));
            fail("A non-member must not be able to upload Form Files");
        } catch (ApiException e) {
            assertEquals(403, e.getCode());
        }

        for (String path : List.of("a-private.svg", "b-public.svg", "c-private.svg", "d-public.svg")) {
            memberFilesApi.uploadCustomFormFile(orgName, path, path.contains("public") ? "PUBLIC" : "PRIVATE",
                    Map.of("file", RequestBody.create(ContentType.create("image/svg+xml"),
                            "<svg/>".getBytes(StandardCharsets.UTF_8))));
        }
        writerFilesApi.uploadCustomFormFile(orgName, "e-owned.svg", "PRIVATE",
                Map.of("file", RequestBody.create(ContentType.create("image/svg+xml"),
                        "<svg/>".getBytes(StandardCharsets.UTF_8))));
        CustomFormFilesApi adminFilesApi = new CustomFormFilesApi(adminClient);
        assertEquals(List.of("a-private.svg", "b-public.svg"), listPaths(adminFilesApi, orgName, 0, 2, null));
        assertEquals(List.of("c-private.svg", "d-public.svg"), listPaths(adminFilesApi, orgName, 2, 2, null));
        assertEquals(List.of("b-public.svg", "d-public.svg"), listPaths(writerFilesApi, orgName, 0, 2, null));
        assertEquals(List.of("e-owned.svg", filePath), listPaths(writerFilesApi, orgName, 2, 2, null));
        assertEquals(List.of(), listPaths(writerFilesApi, orgName, 4, 2, null));
        assertEquals(List.of("b-public.svg", "d-public.svg", "e-owned.svg", filePath),
                listPaths(writerFilesApi, orgName, null, null, null));
        assertEquals(400, assertThrows(ApiException.class, () -> writerFilesApi.listCustomFormFiles(orgName, -1, 2, null)).getCode());
        assertEquals(400, assertThrows(ApiException.class, () -> writerFilesApi.listCustomFormFiles(orgName, 0, 0, null)).getCode());

        for (int i = 0; i < 31; i++) {
            memberFilesApi.uploadCustomFormFile(orgName, String.format("z-%02d.svg", i), "PRIVATE",
                    Map.of("file", RequestBody.create(ContentType.create("image/svg+xml"),
                            "<svg/>".getBytes(StandardCharsets.UTF_8))));
        }
        assertEquals(30, listPaths(adminFilesApi, orgName, null, null, null).size());
        assertEquals(37, listPaths(adminFilesApi, orgName, 0, 50, null).size());

        assertEquals(List.of("z-05.svg"), listPaths(adminFilesApi, orgName, null, null, "Z-05"));
        assertEquals(List.of("z-10.svg", "z-11.svg"), listPaths(adminFilesApi, orgName, 10, 2, "z-"));
        assertEquals(List.of("b-public.svg", "d-public.svg"), listPaths(writerFilesApi, orgName, null, null, "PUBLIC"));
        assertEquals(List.of(), listPaths(writerFilesApi, orgName, null, null, "c-private"));

        // the org already holds 37 files; fill up to the default limit of 100
        for (int i = 0; i < 63; i++) {
            memberFilesApi.uploadCustomFormFile(orgName, String.format("y-%02d.svg", i), "PRIVATE",
                    Map.of("file", RequestBody.create(ContentType.create("image/svg+xml"),
                            "<svg/>".getBytes(StandardCharsets.UTF_8))));
        }
        assertEquals(100L, memberFilesApi.getCustomFormFileCapacity(orgName).getFileCount());
        assertEquals(100L, memberFilesApi.getCustomFormFileCapacity(orgName).getMaxFiles());
        assertEquals(400, assertThrows(ApiException.class, () -> memberFilesApi.uploadCustomFormFile(orgName, "one-too-many.svg", "PRIVATE",
                Map.of("file", RequestBody.create(ContentType.create("image/svg+xml"),
                        "<svg/>".getBytes(StandardCharsets.UTF_8))))).getCode());
        // replacing an existing file doesn't add to the count
        memberFilesApi.uploadCustomFormFile(orgName, "y-00.svg", "PRIVATE",
                Map.of("file", RequestBody.create(ContentType.create("image/svg+xml"),
                        "<svg></svg>".getBytes(StandardCharsets.UTF_8))));

        memberFilesApi.deleteCustomFormFile(orgName, filePath);
    }

    private static List<String> listPaths(CustomFormFilesApi api, String orgName, Integer offset, Integer limit, String filter) throws Exception {
        return api.listCustomFormFiles(orgName, offset, limit, filter).stream()
                .map(CustomFormFileEntry::getPath)
                .toList();
    }
}
