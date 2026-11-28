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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
        memberFilesApi.uploadCustomFormFile(orgName, filePath, "PUBLIC",
                Map.of("file", RequestBody.create(ContentType.create("image/svg+xml"),
                        "<svg/>".getBytes(StandardCharsets.UTF_8))));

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

        memberFilesApi.deleteCustomFormFile(orgName, filePath);
    }
}
