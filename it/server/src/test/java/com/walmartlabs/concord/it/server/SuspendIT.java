package com.walmartlabs.concord.it.server;

/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2018 Walmart Inc.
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

import com.walmartlabs.concord.client2.ApiClient;
import com.walmartlabs.concord.client2.ApiException;
import com.walmartlabs.concord.client2.ApiKeysApi;
import com.walmartlabs.concord.client2.CreateApiKeyRequest;
import com.walmartlabs.concord.client2.CreateApiKeyResponse;
import com.walmartlabs.concord.client2.CreateTeamResponse;
import com.walmartlabs.concord.client2.CreateUserRequest;
import com.walmartlabs.concord.client2.CreateUserResponse;
import com.walmartlabs.concord.client2.OrganizationEntry;
import com.walmartlabs.concord.client2.OrganizationsApi;
import com.walmartlabs.concord.client2.ProcessApi;
import com.walmartlabs.concord.client2.ProcessEntry;
import com.walmartlabs.concord.client2.ProcessV2Api;
import com.walmartlabs.concord.client2.ProjectEntry;
import com.walmartlabs.concord.client2.ProjectsApi;
import com.walmartlabs.concord.client2.ResourceAccessEntry;
import com.walmartlabs.concord.client2.StartProcessResponse;
import com.walmartlabs.concord.client2.TeamEntry;
import com.walmartlabs.concord.client2.TeamUserEntry;
import com.walmartlabs.concord.client2.TeamsApi;
import com.walmartlabs.concord.client2.UsersApi;
import com.walmartlabs.concord.sdk.Constants;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.*;
import java.util.regex.Pattern;

import static com.walmartlabs.concord.it.common.ITUtils.archive;
import static com.walmartlabs.concord.it.common.ServerClient.*;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class SuspendIT extends AbstractServerIT {

    @Test
    public void test() throws Exception {
        URI dir = SuspendIT.class.getResource("suspend").toURI();
        byte[] payload = archive(dir);

        // ---

        ProcessApi processApi = new ProcessApi(getApiClient());
        StartProcessResponse spr = start(payload);

        // ---

        ProcessEntry pir = waitForStatus(getApiClient(), spr.getInstanceId(), ProcessEntry.StatusEnum.SUSPENDED);

        byte[] ab = getLog(pir.getInstanceId());
        assertLog(".*aaaa.*", ab);

        // ---

        String testValue = "test#" + randomString();
        Map<String, Object> args = Collections.singletonMap("testValue", testValue);
        Map<String, Object> req = Collections.singletonMap(Constants.Request.ARGUMENTS_KEY, args);

        processApi.resume(spr.getInstanceId(), "ev1", null, req);

        pir = waitForCompletion(getApiClient(), spr.getInstanceId());
        assertEquals(ProcessEntry.StatusEnum.FINISHED, pir.getStatus());

        waitForLog(pir.getInstanceId(), ".*bbbb.*");
        waitForLog(pir.getInstanceId(), ".*" + Pattern.quote(testValue) + ".*");
    }

    @Test
    public void testSuspendForCompletion() throws Exception {

        // ---
        byte[] payload = archive(SuspendIT.class.getResource("suspendForCompletion").toURI());

        StartProcessResponse parentSpr = start(payload);

        // ---

        ProcessEntry p = waitForStatus(getApiClient(), parentSpr.getInstanceId(), ProcessEntry.StatusEnum.SUSPENDED);
        Set<UUID> childrenIds = p.getChildrenIds();
        assertEquals(2, childrenIds.size());

        for(UUID childId : childrenIds) {
            waitForCompletion(getApiClient(), childId);
        }

        ProcessEntry pir = waitForCompletion(getApiClient(), parentSpr.getInstanceId());
        byte[] ab = getLog(pir.getInstanceId());

        assertLog(".*process is resumed.*", ab);
    }

    @Test
    public void testSuspendForForkedProcess() throws Exception {

        // ---
        byte[] payload = archive(SuspendIT.class.getResource("suspendForForkedProcesses").toURI());

        StartProcessResponse parentSpr = start(payload);

        // ---

        ProcessEntry p = waitForStatus(getApiClient(), parentSpr.getInstanceId(), ProcessEntry.StatusEnum.SUSPENDED);
        Set<UUID> childrenIds = p.getChildrenIds();
        assertEquals(3, childrenIds.size());

        for(UUID childId : childrenIds) {
            waitForCompletion(getApiClient(), childId);
        }

        ProcessEntry pir = waitForCompletion(getApiClient(), parentSpr.getInstanceId());
        byte[] ab = getLog(pir.getInstanceId());

        assertLog(".*task completed.*", ab);
    }

    @Test
    void resumeAssertPermission() throws Exception {

        String orgName = "org_" + randomString();
        OrganizationsApi orgApi = new OrganizationsApi(getApiClient());
        orgApi.createOrUpdateOrg(new OrganizationEntry().name(orgName));

        String projectName = "project_" + randomString();
        ProjectsApi projectsApi = new ProjectsApi(getApiClient());
        projectsApi.createOrUpdateProject(orgName, new ProjectEntry()
                .name(projectName)
                .rawPayloadMode(ProjectEntry.RawPayloadModeEnum.EVERYONE));
        TeamsApi teamsApi = new TeamsApi(getApiClient()); // save for later with admin token


        URI dir = SuspendIT.class.getResource("suspend").toURI();
        byte[] payload = archive(dir);

        // ---  start process, wait for it to suspend for a resume event

        Map<String, Object> input = new HashMap<>();

        input.put("org", orgName);
        input.put("project", projectName);
        input.put("archive", payload);

        StartProcessResponse spr = start(input);

        UsersApi usersApi = new UsersApi(getApiClient());

        String userName = "user_" + randomString();
        CreateUserResponse cur = usersApi.createOrUpdateUser(new CreateUserRequest()
                .username(userName)
                .type(CreateUserRequest.TypeEnum.LOCAL));

        ApiKeysApi apiKeysApi = new ApiKeysApi(getApiClient());
        CreateApiKeyResponse car = apiKeysApi.createUserApiKey(new CreateApiKeyRequest()
                .userId(cur.getId()));

        waitForStatus(getApiClient(), spr.getInstanceId(), ProcessEntry.StatusEnum.SUSPENDED);

        // --- try to resume with non-project member user

        ApiClient userClient = getApiClientForKey(car.getKey());
        ProcessApi userProcessApi = new ProcessApi(userClient);

        // --- Expect resume call to be blocked by lack of permission

        String testValue = "test#" + randomString();
        Map<String, Object> args = Collections.singletonMap("testValue", testValue);
        Map<String, Object> req = Collections.singletonMap(Constants.Request.ARGUMENTS_KEY, args);

        ApiException ex = assertThrows(ApiException.class, () -> userProcessApi.resume(spr.getInstanceId(), "ev1", null, req));

        assertEquals(403, ex.getCode());
        assertEquals("The current user (" + userName + ") doesn't have the necessary access level (WRITER) to the project: " + projectName, ex.getResponseBody());

        // --- Add user to project team access

        CreateTeamResponse ctr = teamsApi.createOrUpdateTeam(orgName, new TeamEntry().name("writer_team"));

        teamsApi.addUsersToTeam(orgName, "writer_team", true, List.of(new TeamUserEntry().userId(cur.getId())));
        projectsApi.updateProjectAccessLevel(orgName, projectName, new ResourceAccessEntry()
                .teamId(ctr.getId())
                .orgName(orgName)
                .teamName("writer_team")
                .level(ResourceAccessEntry.LevelEnum.WRITER));

        // --- should work now

        assertDoesNotThrow(() -> userProcessApi.resume(spr.getInstanceId(), "ev1", null, req));

        ProcessEntry pir = waitForCompletion(getApiClient(), spr.getInstanceId());
        assertEquals(ProcessEntry.StatusEnum.FINISHED, pir.getStatus());

        waitForLog(pir.getInstanceId(), ".*bbbb.*");
        waitForLog(pir.getInstanceId(), ".*" + Pattern.quote(testValue) + ".*");
    }

    @Test
    void resumeAssertPermissionNoProject() throws Exception {

        URI dir = SuspendIT.class.getResource("suspend").toURI();
        byte[] payload = archive(dir);

        // ---

        ProcessApi ownerProcessApi = new ProcessApi(getApiClient());

        Map<String, Object> input = new HashMap<>();

        input.put("archive", payload);

        StartProcessResponse spr = start(input);

        UsersApi usersApi = new UsersApi(getApiClient());

        String userName = "user_" + randomString();
        CreateUserResponse cur = usersApi.createOrUpdateUser(new CreateUserRequest()
                .username(userName)
                .type(CreateUserRequest.TypeEnum.LOCAL));

        ApiKeysApi apiKeysApi = new ApiKeysApi(getApiClient());
        CreateApiKeyResponse car = apiKeysApi.createUserApiKey(new CreateApiKeyRequest()
                .userId(cur.getId()));

        ProcessEntry pir = waitForStatus(getApiClient(), spr.getInstanceId(), ProcessEntry.StatusEnum.SUSPENDED);

        // --- switch to non-project user

        ApiClient userClient = getApiClientForKey(car.getKey());
        ProcessApi userProcessApi = new ProcessApi(userClient);

        // --- Expect resume call to be blocked by lack of permission

        String testValue = "test#" + randomString();
        Map<String, Object> args = Collections.singletonMap("testValue", testValue);
        Map<String, Object> req = Collections.singletonMap(Constants.Request.ARGUMENTS_KEY, args);

        ApiException ex = assertThrows(ApiException.class, () -> userProcessApi.resume(spr.getInstanceId(), "ev1", null, req));

        assertEquals(403, ex.getCode());
        assertEquals("The current user (" + userName +") doesn't have the necessary permissions to download _suspend : " + pir.getInstanceId(), ex.getResponseBody());


        // --- back to test default user

        resetApiKey();

        // --- Resume should be allowed by process owner

        assertDoesNotThrow(() -> ownerProcessApi.resume(spr.getInstanceId(), "ev1", null, req));

        pir = waitForCompletion(getApiClient(), spr.getInstanceId());
        assertEquals(ProcessEntry.StatusEnum.FINISHED, pir.getStatus());

        waitForLog(pir.getInstanceId(), ".*bbbb.*");
        waitForLog(pir.getInstanceId(), ".*" + Pattern.quote(testValue) + ".*");
    }


    @Test
    void resumeEventNameTooLong() throws Exception {
        StartProcessResponse spr = start(archive(SuspendIT.class.getResource("suspend").toURI()));
        waitForStatus(getApiClient(), spr.getInstanceId(), ProcessEntry.StatusEnum.SUSPENDED);

        ProcessApi processApi = new ProcessApi(getApiClient());

        // --- the limit is enforced by the resume API

        String tooLong = "e".repeat(65);
        ApiException ex = assertThrows(ApiException.class, () -> processApi.resume(spr.getInstanceId(), tooLong, null, Map.of()));
        assertEquals(400, ex.getCode());

        // --- the process wasn't resumed

        assertEquals(ProcessEntry.StatusEnum.SUSPENDED, new ProcessV2Api(getApiClient()).getProcess(spr.getInstanceId(), Set.of()).getStatus());

        // --- the actual event still works

        Map<String, Object> args = Collections.singletonMap("testValue", "test#" + randomString());
        Map<String, Object> req = Collections.singletonMap(Constants.Request.ARGUMENTS_KEY, args);
        processApi.resume(spr.getInstanceId(), "ev1", null, req);
        ProcessEntry pir = waitForCompletion(getApiClient(), spr.getInstanceId());
        assertEquals(ProcessEntry.StatusEnum.FINISHED, pir.getStatus());
    }

    @Test
    void waitConditionResumeEventTooLong() throws Exception {
        StartProcessResponse spr = start(archive(SuspendIT.class.getResource("suspend").toURI()));
        waitForStatus(getApiClient(), spr.getInstanceId(), ProcessEntry.StatusEnum.SUSPENDED);

        ProcessApi processApi = new ProcessApi(getApiClient());

        String tooLong = "e".repeat(65);

        ApiException sleepEx = assertThrows(ApiException.class,
                () -> processApi.setWaitCondition(spr.getInstanceId(), sleepCondition(tooLong)));
        assertEquals(400, sleepEx.getCode());

        ApiException completionEx = assertThrows(ApiException.class,
                () -> processApi.setWaitCondition(spr.getInstanceId(), completionCondition(spr.getInstanceId(), tooLong)));
        assertEquals(400, completionEx.getCode());

        // --- the max allowed length is accepted

        String maxLength = "e".repeat(64);
        assertDoesNotThrow(() -> processApi.setWaitCondition(spr.getInstanceId(), sleepCondition(maxLength)));

        // --- an event name is optional for the completion condition

        Map<String, Object> noEvent = completionCondition(spr.getInstanceId(), null);
        assertDoesNotThrow(() -> processApi.setWaitCondition(spr.getInstanceId(), noEvent));

        processApi.kill(spr.getInstanceId());
        waitForStatus(getApiClient(), spr.getInstanceId(), ProcessEntry.StatusEnum.CANCELLED);
    }

    private static Map<String, Object> sleepCondition(String resumeEvent) {
        Map<String, Object> m = new HashMap<>();
        m.put("type", "PROCESS_SLEEP");
        m.put("until", "2099-01-01T00:00:00.000Z");
        m.put("reason", "test");
        m.put("resumeEvent", resumeEvent);
        return m;
    }

    private static Map<String, Object> completionCondition(UUID processId, String resumeEvent) {
        Map<String, Object> m = new HashMap<>();
        m.put("type", "PROCESS_COMPLETION");
        m.put("reason", "test");
        m.put("processes", List.of(processId));
        if (resumeEvent != null) {
            m.put("resumeEvent", resumeEvent);
        }
        return m;
    }
}
