package com.walmartlabs.concord.plugins.sleep;

/*-
 * *****
 * Concord
 * -----
 * Copyright (C) 2017 - 2020 Walmart Inc.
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

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.walmartlabs.concord.client2.ApiClient;
import com.walmartlabs.concord.runtime.v2.sdk.TaskResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

class ResumeEventTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final List<Map<?, ?>> receivedConditions = new CopyOnWriteArrayList<>();
    private final UUID instanceId = UUID.randomUUID();

    private HttpServer server;
    private Suspender suspender;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new java.net.InetSocketAddress("localhost", 0), 0);
        server.createContext("/api/v1/process/" + instanceId + "/wait", exchange -> {
            receivedConditions.add(objectMapper.readValue(exchange.getRequestBody().readAllBytes(), Map.class));
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        ApiClient client = new ApiClient(HttpClient.newHttpClient())
                .setBaseUrl("http://localhost:" + server.getAddress().getPort());
        suspender = new Suspender(client, instanceId);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void taskParamsReturnsTheGivenResumeEvent() {
        var params = new TaskParams(Map.of(Constants.RESUME_EVENT_KEY, "my-event"));
        assertEquals("my-event", params.resumeEvent());
    }

    @Test
    void taskParamsReturnsNullWhenResumeEventMissing() {
        assertNull(new TaskParams(Map.of()).resumeEvent());
    }

    @Test
    void suspenderUsesTheGivenEventName() throws Exception {
        TaskResult result = suspender.suspend(Instant.now().plusSeconds(60), "my-event");

        assertEquals("my-event", ((TaskResult.SuspendResult) result).eventName());
        assertEquals(1, receivedConditions.size());
        assertEquals("my-event", receivedConditions.getFirst().get("resumeEvent"));
        assertEquals("PROCESS_SLEEP", receivedConditions.getFirst().get("type"));
    }

    @Test
    void suspenderGeneratesEventNameWhenNull() throws Exception {
        TaskResult result = suspender.suspend(Instant.now().plusSeconds(60), null);

        String eventName = ((TaskResult.SuspendResult) result).eventName();
        assertDoesNotThrow(() -> UUID.fromString(eventName));
        assertEquals(eventName, receivedConditions.getFirst().get("resumeEvent"));
    }

    @Test
    void taskPassesTheResumeEventToTheWaitCondition() throws Exception {
        var task = new SleepTaskCommon(() -> suspender);

        TaskResult result = task.execute(new TaskParams(Map.of(
                Constants.SUSPEND_KEY, true,
                Constants.DURATION_KEY, 60,
                Constants.RESUME_EVENT_KEY, "my-event")));

        assertEquals("my-event", ((TaskResult.SuspendResult) result).eventName());
        assertEquals("my-event", receivedConditions.getFirst().get("resumeEvent"));
    }

    @Test
    void taskGeneratesResumeEventWhenNotSpecified() throws Exception {
        var task = new SleepTaskCommon(() -> suspender);

        TaskResult result = task.execute(new TaskParams(Map.of(
                Constants.SUSPEND_KEY, true,
                Constants.DURATION_KEY, 60)));

        String eventName = ((TaskResult.SuspendResult) result).eventName();
        assertDoesNotThrow(() -> UUID.fromString(eventName));
        assertEquals(eventName, receivedConditions.getFirst().get("resumeEvent"));
    }
}
