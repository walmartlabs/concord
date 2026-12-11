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

import com.google.common.collect.ImmutableMap;
import com.walmartlabs.concord.client2.*;
import com.walmartlabs.concord.sdk.Constants;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static com.walmartlabs.concord.it.common.ITUtils.archive;
import static com.walmartlabs.concord.it.common.ServerClient.*;
import static org.junit.jupiter.api.Assertions.*;

public class CheckpointsIT extends AbstractServerIT {

    @Test
    public void testCheckpoint() throws Exception {
        // prepare the payload

        byte[] payload = archive(CheckpointsIT.class.getResource("checkpoints").toURI());

        // start the process

        StartProcessResponse spr = start(payload);
        assertNotNull(spr.getInstanceId());

        // wait for completion

        ProcessEntry pir = waitForCompletion(getApiClient(), spr.getInstanceId());

        // check the logs

        byte[] ab = getLog(pir.getInstanceId());

        assertLog(".*==Start.*", ab);
        assertLog(".*==Middle.*", ab);
        assertLog(".*==End.*", ab);

        // restore from TWO checkpoint
        restoreFromCheckpoint(pir.getInstanceId(), "TWO");

        waitForCompletion(getApiClient(), spr.getInstanceId());

        ab = getLog(pir.getInstanceId());

        assertLog(".*==Start.*", ab);
        assertLog(".*==Middle.*", ab);
        assertLog(".*==End.*", 2, ab);

        // restore from ONE checkpoint
        restoreFromCheckpoint(pir.getInstanceId(), "ONE");

        waitForCompletion(getApiClient(), spr.getInstanceId());
        ab = getLog(pir.getInstanceId());

        assertLog(".*==Start.*", ab);
        assertLog(".*==Middle.*", 2, ab);
        assertLog(".*==End.*", 3, ab);
    }

    @Test
    public void testRestoreCheckpointWithGetByName() throws Exception {
        byte[] payload = archive(CheckpointsIT.class.getResource("oneCheckpoint").toURI());

        StartProcessResponse spr = start(payload);
        assertNotNull(spr.getInstanceId());

        // ---

        ProcessEntry pir = waitForCompletion(getApiClient(), spr.getInstanceId());

        // ---

        byte[] ab = getLog(pir.getInstanceId());

        assertLog(".*aaa before.*", ab);
        assertLog(".*bbb after.*", ab);

        // ---

        CheckpointV2Api checkpointV2Api = new CheckpointV2Api(getApiClient());
        checkpointV2Api.processCheckpoint(pir.getInstanceId(), "one", "restore");

        // ---

        waitForCompletion(getApiClient(), spr.getInstanceId());

        ab = getLog(pir.getInstanceId());
        assertLog(".*aaa before.*", ab);
        assertLog(".*bbb after.*", 2, ab);
    }

    @Test
    public void testRestoreDoesNotOverwriteIdentityFile() throws Exception {
        // run as a plain user with no roles, matching the reported attack
        String username = "idforge_" + randomString();
        new UsersApi(getApiClient()).createOrUpdateUser(new CreateUserRequest()
                .username(username)
                .type(CreateUserRequest.TypeEnum.LOCAL));
        CreateApiKeyResponse apiKey = new ApiKeysApi(getApiClient())
                .createUserApiKey(new CreateApiKeyRequest().username(username));
        setApiKey(apiKey.getKey());

        try {
            byte[] forgedIdentity = "forged-identity".getBytes(StandardCharsets.UTF_8);

            byte[] payload = archive(CheckpointsIT.class.getResource("oneCheckpoint").toURI());
            StartProcessResponse spr = start(payload);
            ProcessEntry pir = waitForCompletion(getApiClient(), spr.getInstanceId());
            UUID instanceId = pir.getInstanceId();

            ProcessApi processApi = new ProcessApi(getApiClient());
            byte[] genuineIdentity = readStateFile(processApi, instanceId, ".concord/current_user");

            // upload a checkpoint whose zip carries a forged identity file
            Path checkpointZip = Files.createTempFile("forged-checkpoint", ".zip");
            try {
                writeZip(checkpointZip, ".concord/current_user", forgedIdentity);

                new CheckpointApi(getApiClient()).uploadCheckpoint(instanceId, ImmutableMap.<String, Object>of(
                        "id", UUID.randomUUID(),
                        "correlationId", UUID.randomUUID(),
                        "name", "forged",
                        "data", checkpointZip));
            } finally {
                Files.deleteIfExists(checkpointZip);
            }

            // restore it and wait for the process to run again
            new CheckpointV2Api(getApiClient()).processCheckpoint(instanceId, "forged", "restore");
            waitForCompletion(getApiClient(), instanceId);

            byte[] identityAfterRestore = readStateFile(processApi, instanceId, ".concord/current_user");
            assertFalse(Arrays.equals(forgedIdentity, identityAfterRestore),
                    "forged identity was written to .concord/current_user during restore");
            assertArrayEquals(genuineIdentity, identityAfterRestore);
        } finally {
            resetApiKey();
        }
    }

    private static byte[] readStateFile(ProcessApi processApi, UUID instanceId, String name) throws Exception {
        try (InputStream in = processApi.downloadStateFile(instanceId, name)) {
            return in.readAllBytes();
        }
    }

    private static void writeZip(Path target, String entryName, byte[] content) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(target))) {
            zos.putNextEntry(new ZipEntry(entryName));
            zos.write(content);
            zos.closeEntry();
        }
    }

    @Test
    public void testRestoreCheckpointWithEventNameV1() throws Exception {
        testRestoreCheckpointWithEventName("checkpointsWithEventName");
    }

    @Test
    public void testRestoreCheckpointWithEventNameV2() throws Exception {
        testRestoreCheckpointWithEventName("checkpointsWithEventNameV2");
    }

    private void testRestoreCheckpointWithEventName(String resource) throws Exception {
        // prepare the payload

        byte[] payload = archive(CheckpointsIT.class.getResource(resource).toURI());

        StartProcessResponse spr = start(payload);
        assertNotNull(spr.getInstanceId());

        // ---

        ProcessEntry pir = waitForCompletion(getApiClient(), spr.getInstanceId());

        // restore from first checkpoint
        CheckpointV2Api checkpointV2Api = new CheckpointV2Api(getApiClient());
        checkpointV2Api.processCheckpoint(pir.getInstanceId(), "first", "restore");

        // ---

        waitForCompletion(getApiClient(), spr.getInstanceId());

        byte[] ab = getLog(pir.getInstanceId());

        assertLog(".*Event Name: first*", ab);

        // restore from second checkpoint
        checkpointV2Api.processCheckpoint(pir.getInstanceId(), "second", "restore");

        waitForCompletion(getApiClient(), spr.getInstanceId());
        ab = getLog(pir.getInstanceId());
        assertLog(".*Event Name: second.*", ab);
    }

    @Test
    public void testCheckpointWithError() throws Exception {
        // prepare the payload

        byte[] payload = archive(CheckpointsIT.class.getResource("checkpointsWithError").toURI());

        // start the process

        StartProcessResponse spr = start(payload);
        assertNotNull(spr.getInstanceId());

        waitForStatus(getApiClient(), spr.getInstanceId(), ProcessEntry.StatusEnum.SUSPENDED);

        // ---
        Map<String, Object> data = Collections.singletonMap("shouldFail", true);
        submitForm(spr.getInstanceId(), data);

        // ---
        ProcessEntry pir = waitForStatus(getApiClient(), spr.getInstanceId(), ProcessEntry.StatusEnum.FAILED);

        // check error message
        assertProcessErrorMessage(pir, "As you wish");

        // ---
        restoreFromCheckpoint(pir.getInstanceId(), "ONE");

        pir = waitForStatus(getApiClient(), spr.getInstanceId(), ProcessEntry.StatusEnum.SUSPENDED);

        // no error message after process restored
        assertNoProcessErrorMessage(pir);

        // ---
        data = Collections.singletonMap("shouldFail", false);
        submitForm(spr.getInstanceId(), data);

        waitForCompletion(getApiClient(), spr.getInstanceId());

        byte[] ab = getLog(pir.getInstanceId());
        assertLog(".*==Start.*", ab);
        assertLog(".*==Middle.*", ab);
        assertLog(".*==End.*", ab);
    }

    @Test
    public void testCheckpointWithArgs() throws Exception {
        String orgName = "org_" + randomString();

        OrganizationsApi orgApi = new OrganizationsApi(getApiClient());
        orgApi.createOrUpdateOrg(new OrganizationEntry().name(orgName));

        // ---

        String projectName = "project_" + randomString();

        ProjectsApi projectsApi = new ProjectsApi(getApiClient());
        projectsApi.createOrUpdateProject(orgName, new ProjectEntry()
                .name(projectName)
                .rawPayloadMode(ProjectEntry.RawPayloadModeEnum.EVERYONE));

        String value = "value_" + randomString();

        EncryptValueResponse evr = projectsApi.encrypt(orgName, projectName, value);
        assertTrue(evr.getOk());

        // prepare the payload

        byte[] payload = archive(CheckpointsIT.class.getResource("checkpointsWithArgs").toURI());

        // start the process

        StartProcessResponse spr = start(ImmutableMap.of(
                "org", orgName,
                "project", projectName,
                "archive", payload,
                "arguments.encrypted", evr.getData()));
        assertNotNull(spr.getInstanceId());

        ProcessEntry pir = waitForCompletion(getApiClient(), spr.getInstanceId());

        byte[] ab = getLog(pir.getInstanceId());

        assertLog(".*hello, World.*", 2, ab);
        assertLog(".*" + value + ".*", 4, ab);
        assertLog(".*checkpoint pointA.*", ab);
    }

    @Test
    public void testExpressions() throws Exception {
        String xValue = "x_" + randomString();

        // ---

        byte[] payload = archive(CheckpointsIT.class.getResource("checkpointExpressions").toURI());

        StartProcessResponse spr = start(ImmutableMap.of(
                "arguments.x", xValue,
                "archive", payload));

        // ---

        ProcessEntry pir = waitForCompletion(getApiClient(), spr.getInstanceId());

        byte[] ab = getLog(pir.getInstanceId());
        assertLog(".*checkpoint test " + xValue + ".*", 1, ab);
    }

    /**
     * Verifies the {@code LogTagMetadataProvider} feature.
     */
    @Test
    public void testTags() throws Exception {
        byte[] payload = archive(CheckpointsIT.class.getResource("checkpoints").toURI());

        // ---

        StartProcessResponse spr = start(payload);
        assertNotNull(spr.getInstanceId());

        ProcessEntry pir = waitForCompletion(getApiClient(), spr.getInstanceId());

        // ---

        byte[] ab = getLog(pir.getInstanceId());

        assertLog(".*__logTag.*phase.*pre.*meta.*checkpointName.*ONE.*", ab);
        assertLog(".*__logTag.*phase.*post.*meta.*checkpointName.*ONE.*", ab);
        assertLog(".*__logTag.*phase.*pre.*meta.*checkpointName.*TWO.*", ab);
        assertLog(".*__logTag.*phase.*post.*meta.*checkpointName.*TWO.*", ab);
    }

    private void restoreFromCheckpoint(UUID instanceId, String name) throws ApiException {
        CheckpointApi checkpointApi = new CheckpointApi(getApiClient());
        CheckpointV3Api checkpointV3Api = new CheckpointV3Api(getApiClient());
        ProcessEventsApi eventsApi = new ProcessEventsApi(getApiClient());
        List<ProcessEventEntry> processEvents = eventsApi.listProcessEvents(instanceId, null, null, null, null, null, true, null);
        assertNotNull(processEvents);

        // restore from ONE checkpoint
        String checkpointId = assertCheckpoint(name, processEvents);

        checkpointV3Api.pageCheckpoints(instanceId, 0, 10).stream()
                .filter(c -> c.getId().toString().equals(checkpointId))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("can't find checkpoint with id: " + checkpointId));

        ResumeProcessResponse resp = checkpointApi.restore(instanceId,
                new RestoreCheckpointRequest().id(UUID.fromString(checkpointId)));

        assertNotNull(resp);
    }

    private void submitForm(UUID instanceId, Map<String, Object> data) throws ApiException {
        ProcessFormsApi formsApi = new ProcessFormsApi(getApiClient());

        List<FormListEntry> forms = formsApi.listProcessForms(instanceId);
        assertEquals(1, forms.size());

        FormListEntry f = forms.get(0);
        FormSubmitResponse fsr = formsApi.submitForm(instanceId, f.getName(), data);
        assertTrue(fsr.getOk());
    }

    @SuppressWarnings("unchecked")
    private static String assertCheckpoint(String name, List<ProcessEventEntry> processEvents) {
        String checkpointDescription = "Checkpoint: " + name;

        for (ProcessEventEntry e : processEvents) {
            Map<String, Object> data = e.getData();
            if (data == null) {
                continue;
            }
            if ("post".equals(data.get("phase")) && checkpointDescription.equals(data.get("description"))) {
                List<Map<String, Object>> out = (List<Map<String, Object>>) data.get("out");
                if (out == null || out.size() < 2) {
                    continue;
                }

                String checkpointId = assertParam("checkpointId", out.get(0));
                String checkpointName = assertParam("checkpointName", out.get(1));
                if (name.equals(checkpointName)) {
                    return checkpointId;
                }
            }
        }

        throw new IllegalStateException("can't find " + name + " checkpoint");
    }

    private static String assertParam(String paramName, Map<String, Object> params) {
        assertEquals(paramName, params.get("source"));
        assertEquals(paramName, params.get("target"));
        assertNotNull(params.get("resolved"));
        return (String) params.get("resolved");
    }

    @SuppressWarnings("unchecked")
    private static void assertNoProcessErrorMessage(ProcessEntry p) {
        assertNotNull(p);

        Map<String, Object> meta = p.getMeta();
        if (meta == null || meta.isEmpty()) {
            return;
        }

        Map<String, Object> out = (Map<String, Object>) meta.get("out");
        if (out == null || out.isEmpty()) {
            return;
        }

        Map<String, Object> error = (Map<String, Object>) out.get(Constants.Context.LAST_ERROR_KEY);
        assertNull(error);
    }

    @SuppressWarnings("unchecked")
    private static void assertProcessErrorMessage(ProcessEntry p, String expected) {
        assertNotNull(p);

        Map<String, Object> meta = p.getMeta();
        assertNotNull(meta);

        Map<String, Object> out = (Map<String, Object>) meta.get("out");
        assertNotNull(out);

        Map<String, Object> error = (Map<String, Object>) out.get(Constants.Context.LAST_ERROR_KEY);
        assertNotNull(error);

        assertEquals(expected, error.get("message"));
    }
}
