package com.walmartlabs.concord.server.process;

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

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.walmartlabs.concord.common.ConfigurationUtils;
import com.walmartlabs.concord.common.PathUtils;
import com.walmartlabs.concord.common.ZipService;
import com.walmartlabs.concord.imports.Imports;
import com.walmartlabs.concord.policyengine.AttachmentsRule;
import com.walmartlabs.concord.policyengine.CheckResult;
import com.walmartlabs.concord.policyengine.PolicyEngine;
import com.walmartlabs.concord.sdk.Constants;
import com.walmartlabs.concord.server.HttpUtils;
import com.walmartlabs.concord.server.MultipartUtils;
import com.walmartlabs.concord.server.OffsetDateTimeParam;
import com.walmartlabs.concord.server.UuidGenerator;
import com.walmartlabs.concord.server.cfg.ProcessConfiguration;
import com.walmartlabs.concord.server.cfg.SecretStoreConfiguration;
import com.walmartlabs.concord.server.events.ExpressionUtils;
import com.walmartlabs.concord.server.org.ResourceAccessLevel;
import com.walmartlabs.concord.server.org.project.EncryptedProjectValueManager;
import com.walmartlabs.concord.server.org.project.ProjectAccessManager;
import com.walmartlabs.concord.server.policy.PolicyException;
import com.walmartlabs.concord.server.policy.PolicyManager;
import com.walmartlabs.concord.server.process.ProcessEntry.ProcessStatusHistoryEntry;
import com.walmartlabs.concord.server.process.ProcessEntry.ProcessWaitEntry;
import com.walmartlabs.concord.server.process.ProcessManager.ProcessResult;
import com.walmartlabs.concord.server.process.logs.ProcessLogAccessManager;
import com.walmartlabs.concord.server.process.logs.ProcessLogManager;
import com.walmartlabs.concord.server.process.logs.ProcessLogsDao.ProcessLog;
import com.walmartlabs.concord.server.process.queue.ProcessFilter;
import com.walmartlabs.concord.server.process.queue.ProcessQueueDao;
import com.walmartlabs.concord.server.process.queue.ProcessQueueManager;
import com.walmartlabs.concord.server.process.state.ProcessStateManager;
import com.walmartlabs.concord.server.process.waits.AbstractWaitCondition;
import com.walmartlabs.concord.server.process.waits.ProcessExternalEventCondition;
import com.walmartlabs.concord.server.process.waits.ProcessWaitManager;
import com.walmartlabs.concord.server.sdk.*;
import com.walmartlabs.concord.server.sdk.metrics.WithTimer;
import com.walmartlabs.concord.server.sdk.rest.Resource;
import com.walmartlabs.concord.server.sdk.validation.Validate;
import com.walmartlabs.concord.server.sdk.validation.ValidationErrorsException;
import com.walmartlabs.concord.server.security.Roles;
import com.walmartlabs.concord.server.security.UnauthorizedException;
import com.walmartlabs.concord.server.security.UserPrincipal;
import com.walmartlabs.concord.server.security.sessionkey.SessionKeyPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.jboss.resteasy.plugins.providers.multipart.MultipartInput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import jakarta.ws.rs.core.Response.Status;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.MessageFormat;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import static com.walmartlabs.concord.server.process.state.ProcessStateManager.path;
import static com.walmartlabs.concord.server.process.state.ProcessStateManager.zipTo;
import static java.util.Objects.requireNonNull;

@jakarta.ws.rs.Path("/api/v1/process")
@Tag(name = "Process")
public class ProcessResource implements Resource {

    private static final Logger log = LoggerFactory.getLogger(ProcessResource.class);

    private final ProcessWaitManager processWaitManager;
    private final ProcessManager processManager;
    private final ProcessQueueDao queueDao;
    private final ProcessQueueManager processQueueManager;
    private final PayloadManager payloadManager;
    private final ProcessStateManager stateManager;
    private final SecretStoreConfiguration secretStoreCfg;
    private final EncryptedProjectValueManager encryptedValueManager;
    private final ProcessKeyCache processKeyCache;
    private final ObjectMapper objectMapper;
    private final ProjectAccessManager projectAccessManager;
    private final ProcessAccessManager processAccessManager;
    private final ProcessConfiguration processCfg;
    private final ProcessLogManager logManager;
    private final ProcessLogAccessManager logAccessManager;
    private final ProcessLogManager processLogManager;
    private final PolicyManager policyManager;
    private final UuidGenerator uuidGenerator;
    private final ZipService zipService;

    private final ProcessResourceV2 v2;

    @Inject
    public ProcessResource(ProcessWaitManager processWaitManager,
                           ProcessManager processManager,
                           ProcessQueueDao queueDao,
                           ProcessQueueManager processQueueManager,
                           PayloadManager payloadManager,
                           ProcessStateManager stateManager,
                           SecretStoreConfiguration secretStoreCfg,
                           EncryptedProjectValueManager encryptedValueManager,
                           ProjectAccessManager projectAccessManager,
                           ProcessAccessManager processAccessManager,
                           ProcessKeyCache processKeyCache,
                           ObjectMapper objectMapper,
                           ProcessConfiguration processCfg,
                           ProcessLogManager logManager,
                           ProcessLogAccessManager logAccessManager,
                           ProcessLogManager processLogManager,
                           PolicyManager policyManager,
                           UuidGenerator uuidGenerator,
                           ZipService zipService,
                           ProcessResourceV2 v2) {

        this.processWaitManager = requireNonNull(processWaitManager);
        this.processManager = requireNonNull(processManager);
        this.queueDao = requireNonNull(queueDao);
        this.processQueueManager = requireNonNull(processQueueManager);
        this.payloadManager = requireNonNull(payloadManager);
        this.stateManager = requireNonNull(stateManager);
        this.secretStoreCfg = requireNonNull(secretStoreCfg);
        this.encryptedValueManager = requireNonNull(encryptedValueManager);
        this.projectAccessManager = requireNonNull(projectAccessManager);
        this.processAccessManager = requireNonNull(processAccessManager);
        this.processKeyCache = requireNonNull(processKeyCache);
        this.objectMapper = requireNonNull(objectMapper);
        this.processCfg = requireNonNull(processCfg);
        this.logManager = requireNonNull(logManager);
        this.logAccessManager = requireNonNull(logAccessManager);
        this.processLogManager = requireNonNull(processLogManager);
        this.policyManager = requireNonNull(policyManager);
        this.uuidGenerator = requireNonNull(uuidGenerator);
        this.zipService = requireNonNull(zipService);

        this.v2 = v2;
    }

    /**
     * Starts a new process instance.
     *
     * @deprecated use {@link #start(MultipartInput, UUID, boolean, String[], HttpServletRequest)}
     */
    @POST
    @Consumes(MediaType.APPLICATION_OCTET_STREAM)
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer(suffix = "_octetstream")
    @Deprecated
    public StartProcessResponse start(InputStream in,
                                      @QueryParam("parentId") UUID parentInstanceId,
                                      @Deprecated @DefaultValue("false") @QueryParam("sync") boolean sync,
                                      @QueryParam("out") String[] out) {

        throw new ConcordApplicationException("This API endpoint is no longer supported.");
    }

    /**
     * Starts a new process instance using the specified entry point and provided configuration.
     *
     * @deprecated use {@link #start(MultipartInput, UUID, boolean, String[], HttpServletRequest)}
     */
    @POST
    @jakarta.ws.rs.Path("/{entryPoint}")
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer(suffix = "_queryparams")
    @Deprecated
    public StartProcessResponse start(@PathParam("entryPoint") String entryPoint,
                                      @QueryParam("parentId") UUID parentInstanceId,
                                      @Deprecated @DefaultValue("false") @QueryParam("sync") boolean sync,
                                      @QueryParam("out") String[] out) {

        throw new ConcordApplicationException("This API endpoint is no longer supported.");
    }

    /**
     * Starts a new process instance using the specified entry point and provided configuration.
     *
     * @deprecated use {@link #start(MultipartInput, UUID, boolean, String[], HttpServletRequest)}
     */
    @POST
    @jakarta.ws.rs.Path("/{entryPoint}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer(suffix = "_json")
    @Deprecated
    public StartProcessResponse start(@PathParam("entryPoint") String entryPoint,
                                      Map<String, Object> req,
                                      @QueryParam("parentId") UUID parentInstanceId,
                                      @Deprecated @DefaultValue("false") @QueryParam("sync") boolean sync,
                                      @QueryParam("out") String[] out) {

        throw new ConcordApplicationException("This API endpoint is no longer supported.");
    }

    /**
     * Starts a new process instance.
     */
    @POST
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer
    @Operation(description = "Start new process", operationId = "startProcess")
    public StartProcessResponse start(@Parameter(schema = @Schema(type = "object", implementation = Object.class)) MultipartInput input,
                                      @Parameter(hidden = true) @Deprecated @QueryParam("parentId") UUID parentInstanceId,
                                      @Parameter(hidden = true) @Deprecated @DefaultValue("false") @QueryParam("sync") boolean sync,
                                      @Parameter(hidden = true) @Deprecated @QueryParam("out") String[] out,
                                      @Context HttpServletRequest request) {

        try {
            boolean sync2 = MultipartUtils.getBoolean(input, Constants.Multipart.SYNC, false);
            if (sync || sync2) {
                throw syncIsForbidden();
            }

            Payload payload;
            try {
                payload = payloadManager.createPayload(input, request);

                // TODO remove after deprecating the old endpoints
                payload = PayloadBuilder.basedOn(payload)
                        .parentInstanceId(parentInstanceId)
                        .mergeOutExpressions(out)
                        .build();
            } catch (IOException e) {
                log.error("start -> error creating a payload: {}", e.getMessage());
                throw new ConcordApplicationException("Error creating a payload", e);
            }

            return toResponse(processManager.start(payload));
        } finally {
            input.close();
        }
    }

    /**
     * Starts a new process instance using the specified entry point and multipart request data.
     *
     * @deprecated use {@link #start(MultipartInput, UUID, boolean, String[], HttpServletRequest)}
     */
    @POST
    @jakarta.ws.rs.Path("/{entryPoint}")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer(suffix = "_with_entrypoint")
    @Deprecated
    public StartProcessResponse start(@PathParam("entryPoint") String entryPoint,
                                      MultipartInput input,
                                      @QueryParam("parentId") UUID parentInstanceId,
                                      @Deprecated @DefaultValue("false") @QueryParam("sync") boolean sync,
                                      @QueryParam("out") String[] out) {

        throw new ConcordApplicationException("This API endpoint is no longer supported.");
    }

    /**
     * Starts a new process instance using the specified entry point and payload archive.
     *
     * @deprecated use {@link #start(MultipartInput, UUID, boolean, String[], HttpServletRequest)}
     */
    @POST
    @jakarta.ws.rs.Path("/{entryPoint}")
    @Consumes(MediaType.APPLICATION_OCTET_STREAM)
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer(suffix = "_octetstream_and_entrypoint")
    @Deprecated
    public StartProcessResponse start(@PathParam("entryPoint") String entryPoint,
                                      InputStream in,
                                      @QueryParam("parentId") UUID parentInstanceId,
                                      @Deprecated @DefaultValue("false") @QueryParam("sync") boolean sync,
                                      @QueryParam("out") String[] out) {

        throw new ConcordApplicationException("This API endpoint is no longer supported.");
    }

    @POST
    @jakarta.ws.rs.Path("/{id}/restart")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(description = "Restart process", operationId = "restartProcess")
    public StartProcessResponse restart(@PathParam("id") UUID instanceId) {
        ProcessKey processKey = assertProcessKey(instanceId);
        processManager.restart(processKey);
        return new StartProcessResponse(instanceId);
    }

    /**
     * Resumes an existing process.
     */
    @POST
    @jakarta.ws.rs.Path("/{id}/resume/{eventName}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer
    @Operation
    public ResumeProcessResponse resume(@PathParam("id") UUID instanceId,
                                        @PathParam("eventName") @NotNull String eventName,
                                        @QueryParam("saveAs") String saveAs,
                                        Map<String, Object> req) {

        ProcessEntry entry = assertProcess(PartialProcessKey.from(instanceId));
        ProcessKey processKey = new ProcessKey(entry.instanceId(), entry.createdAt());

        assertProcessAccess(entry, ResourceAccessLevel.WRITER, Constants.Files.SUSPEND_MARKER_FILE_NAME);

        processManager.assertResumeEvents(processKey, Set.of(eventName));

        if (saveAs != null && !saveAs.isEmpty() && req != null) {
            req = ConfigurationUtils.toNested(saveAs, req);
        }

        req = ExpressionUtils.escapeMap(req);

        Payload payload;
        try {
            payload = payloadManager.createResumePayload(processKey, eventName, req);
        } catch (IOException e) {
            log.error("resume ['{}', '{}'] -> error creating a payload: {}", instanceId, eventName, e.getMessage());
            throw new ConcordApplicationException("Error creating a payload", e);
        }

        processManager.resume(payload);
        return new ResumeProcessResponse();
    }

    /**
     * Starts a new child process by forking the start of the specified parent process.
     */
    @POST
    @jakarta.ws.rs.Path("/{id}/fork")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer
    @Operation(description = "Starts a new child process by forking the start of the specified parent process.")
    public StartProcessResponse fork(@PathParam("id") UUID parentInstanceId,
                                     Map<String, Object> req,
                                     @Deprecated @DefaultValue("false") @QueryParam("sync") boolean sync,
                                     @QueryParam("out") String[] out) {

        if (sync) {
            throw syncIsForbidden();
        }

        ProcessEntry parent = processQueueManager.get(PartialProcessKey.from(parentInstanceId));
        if (parent == null) {
            throw new ValidationErrorsException("Unknown parent instance ID: " + parentInstanceId);
        }

        assertForkAccess(parent);

        PartialProcessKey processKey = PartialProcessKey.from(uuidGenerator.generate());
        ProcessKey parentProcessKey = new ProcessKey(parent.instanceId(), parent.createdAt());

        UUID projectId = parent.projectId();
        UserPrincipal userPrincipal = UserPrincipal.assertCurrent();
        Set<String> handlers = parent.handlers();
        Imports imports = queueDao.getImports(parentProcessKey);

        Payload payload;
        try {
            payload = payloadManager.createFork(processKey, parentProcessKey, ProcessKind.DEFAULT,
                    userPrincipal.getId(), userPrincipal.getUsername(), projectId, req, out, handlers, imports);
        } catch (IOException e) {
            log.error("fork ['{}', '{}'] -> error creating a payload: {}", processKey, parentProcessKey, e.getMessage());
            throw new ConcordApplicationException("Error creating a payload", e);
        }

        return toResponse(processManager.startFork(payload));
    }

    /**
     * Waits for completion of a process.
     */
    @GET
    @Produces(MediaType.APPLICATION_JSON)
    @jakarta.ws.rs.Path("/{id}/waitForCompletion")
    @Operation
    public ProcessEntry waitForCompletion(@PathParam("id") UUID instanceId,
                                          @QueryParam("timeout") @DefaultValue("-1") long timeout) {

        log.info("waitForCompletion ['{}', {}] -> waiting...", instanceId, timeout);

        long t1 = System.currentTimeMillis();

        ProcessEntry r;
        while (true) {
            r = get(instanceId);

            ProcessStatus s = r.status();
            if (s == ProcessStatus.FINISHED ||
                s == ProcessStatus.FAILED ||
                s == ProcessStatus.CANCELLED ||
                s == ProcessStatus.TIMED_OUT) {
                return r;
            }

            if (timeout > 0) {
                long t2 = System.currentTimeMillis();
                if (t2 - t1 >= timeout) {
                    log.warn("waitForCompletion ['{}', {}] -> timeout, last status: {}", instanceId, timeout, s);
                    throw new ConcordApplicationException(Response.status(Status.REQUEST_TIMEOUT).entity(r).build());
                }
            }

            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) { // NOSONAR
                throw new ConcordApplicationException(Response.status(Status.INTERNAL_SERVER_ERROR)
                        .entity("Request was interrputed")
                        .build());
            }
        }
    }

    /**
     * Disable a process.
     */
    @POST
    @jakarta.ws.rs.Path("/{id}/disable/{disabled}")
    @WithTimer
    @Operation
    public void disable(@PathParam("id") UUID instanceId,
                        @PathParam("disabled") boolean disabled) {
        ProcessKey processKey = assertProcessKey(instanceId);
        processManager.disable(processKey, disabled);
    }

    /**
     * Forcefully stops a process.
     */
    @DELETE
    @jakarta.ws.rs.Path("/{id}")
    @WithTimer
    @Operation
    public void kill(@PathParam("id") UUID instanceId) {
        ProcessKey processKey = assertProcessKey(instanceId);
        processManager.kill(processKey);
    }

    /**
     * Forcefully stops list of processes.
     */
    @DELETE
    @jakarta.ws.rs.Path("/bulk")
    @WithTimer
    @Operation(description = "Forcefully stop processes")
    public void batchKill(List<UUID> instanceIdList) {
        instanceIdList.forEach(this::kill);
    }

    /**
     * Forcefully stops a process and all its children.
     */
    @DELETE
    @jakarta.ws.rs.Path("/{id}/cascade")
    @WithTimer
    @Operation(description = "Forcefully stops a process and its all children")
    public void killCascade(@PathParam("id") UUID instanceId) {
        PartialProcessKey processKey = PartialProcessKey.from(instanceId);
        processManager.killCascade(processKey);
    }

    /**
     * Returns a process instance details.
     *
     * @deprecated use {@link ProcessResourceV2#get(UUID, Set)}
     */
    @GET
    @jakarta.ws.rs.Path("/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer
    @Deprecated
    public ProcessEntry get(@PathParam("id") UUID instanceId) {
        return v2.get(instanceId, Set.of());
    }

    /**
     * Returns a process status history.
     */
    @GET
    @jakarta.ws.rs.Path("/{instanceId}/history")
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer
    @Operation(description = "Get process status history")
    public List<ProcessStatusHistoryEntry> getStatusHistory(@PathParam("instanceId") UUID instanceId) throws IOException {
        ProcessKey pk = processKeyCache.assertKey(instanceId);
        return queueDao.getStatusHistory(pk);
    }

    /**
     * Returns current process' wait conditions.
     */
    @GET
    @jakarta.ws.rs.Path("/{instanceId}/waits")
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer
    @Operation(description = "Get process' wait conditions")
    public ProcessWaitEntry getWait(@PathParam("instanceId") UUID instanceId) {
        ProcessKey pk = processKeyCache.assertKey(instanceId);
        return processWaitManager.getWait(pk);
    }

    /**
     * Returns a process' attachment file.
     */
    @GET
    @jakarta.ws.rs.Path("/{id}/attachment/{name:.*}")
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    @Validate
    @Operation(description = "Download a process' attachment")
    @ApiResponse(responseCode = "200", description = "File content",
            content = @Content(mediaType = "application/octet-stream",
                    schema = @Schema(type = "string", format = "binary"))
    )
    public Response downloadAttachment(@PathParam("id") UUID instanceId,
                                       @PathParam("name") @NotNull @Size(min = 1)
                                       @Pattern(regexp = "(?s).*[^/]", message = "Invalid attachment name") String attachmentName) {

        ProcessEntry processEntry = processManager.assertProcess(instanceId);
        assertProcessAccessOwner(processEntry, "attachment");
        PartialProcessKey processKey = new ProcessKey(processEntry.instanceId(), processEntry.createdAt());

        String resource = path(Constants.Files.JOB_ATTACHMENTS_DIR_NAME, attachmentName);
        assertResourceAccess(processEntry, resource);

        Optional<Path> o = stateManager.get(processKey, resource, src -> {
            try {
                Path tmp = PathUtils.createTempFile("attachment", ".bin");
                try (OutputStream dst = Files.newOutputStream(tmp)) {
                    src.transferTo(dst);
                }
                return Optional.of(tmp);
            } catch (IOException e) {
                throw new ConcordApplicationException("Error while exporting an attachment: " + attachmentName, e);
            }
        });

        if (!o.isPresent()) {
            return Response.status(Status.NOT_FOUND).build();
        }

        Path tmp = o.get();

        return Response.ok((StreamingOutput) out -> {
            try (InputStream in = Files.newInputStream(tmp)) {
                in.transferTo(out);
            } finally {
                Files.delete(tmp);
            }
        }).build();
    }

    /**
     * Lists process attachments.
     */
    @GET
    @jakarta.ws.rs.Path("/{id}/attachment")
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer
    @Operation(description = "List attachments")
    public List<String> listAttachments(@PathParam("id") UUID instanceId) {

        ProcessEntry processEntry = processManager.assertProcess(instanceId);
        assertProcessAccessOwner(processEntry, "attachments");

        PartialProcessKey processKey = new ProcessKey(processEntry.instanceId(), processEntry.createdAt());

        String resource = Constants.Files.JOB_ATTACHMENTS_DIR_NAME + "/";
        List<String> l = stateManager.list(processKey, resource);
        return l.stream()
                .map(s -> s.substring(resource.length()))
                .collect(Collectors.toList());
    }

    /**
     * List processes for all user's organizations
     *
     * @deprecated use {@link ProcessResourceV2#list(UUID, String, UUID, String, UUID, String, OffsetDateTimeParam, OffsetDateTimeParam, Set, ProcessStatus, String, UUID, Set, int, int, UriInfo)}
     */
    @GET
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer
    @Deprecated
    public List<ProcessEntry> list(@QueryParam("org") String orgName,
                                   @QueryParam("project") String projectName,
                                   @QueryParam("projectId") UUID projectId,
                                   @QueryParam("afterCreatedAt") OffsetDateTimeParam afterCreatedAt,
                                   @QueryParam("beforeCreatedAt") OffsetDateTimeParam beforeCreatedAt,
                                   @QueryParam("tags") Set<String> tags,
                                   @QueryParam("status") ProcessStatus processStatus,
                                   @QueryParam("initiator") String initiator,
                                   @QueryParam("parentInstanceId") UUID parentId,
                                   @QueryParam("limit") @DefaultValue("30") int limit,
                                   @QueryParam("offset") @DefaultValue("0") int offset,
                                   @Context UriInfo uriInfo) {

        return v2.list(null, orgName, projectId, projectName, null, null, afterCreatedAt, beforeCreatedAt, tags,
                processStatus, initiator, parentId, Collections.singleton(ProcessDataInclude.CHILDREN_IDS),
                limit, offset, uriInfo);
    }

    /**
     * Returns a list of subprocesses for a given parent process.
     */
    @GET
    @jakarta.ws.rs.Path("/{id}/subprocess")
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer
    @Operation(description = "List subprocesses of a parent process")
    public List<ProcessEntry> listSubprocesses(@PathParam("id") UUID parentInstanceId,
                                               @QueryParam("tags") Set<String> tags) {

        assertPartialKey(parentInstanceId);
        return queueDao.list(ProcessFilter.builder()
                .parentId(parentInstanceId)
                .tags(tags)
                .build());
    }

    @GET
    @jakarta.ws.rs.Path("/{id}/root")
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer
    @Operation(description = "Get super parent for a process")
    public ProcessEntry getRoot(@PathParam("id") UUID instanceId) {
        PartialProcessKey processKey = assertPartialKey(instanceId);

        ProcessKey rootId = queueDao.getRootId(processKey);
        if (rootId == null) {
            return null;
        }

        return queueDao.get(rootId, Set.of());
    }

    /**
     * Updates a process' status
     */
    @POST
    @jakarta.ws.rs.Path("{id}/status")
    @Consumes(MediaType.TEXT_PLAIN)
    @WithTimer
    @Operation(description = "Update process status")
    public void updateStatus(@PathParam("id") UUID instanceId,
                             @Parameter(required = true) @QueryParam("agentId") String agentId,
                             @Parameter(required = true) ProcessStatus status) {

        ProcessKey processKey = assertProcessKey(instanceId);
        processManager.updateStatus(processKey, agentId, status);
    }

    /**
     * Retrieves a process' log.
     */
    @GET
    @jakarta.ws.rs.Path("/{id}/log")
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    @WithTimer
    @Operation(description = "Retrieves a process' log", operationId = "getProcessLog")
    @ApiResponse(description = "Process log content",
            content = @Content(mediaType = MediaType.APPLICATION_OCTET_STREAM,
                    schema = @Schema(type = "string", format = "binary"))
    )
    public Response getLog(@PathParam("id") UUID instanceId,
                           @HeaderParam("range") String rangeHeader) {

        // check the permissions, logs can contain sensitive data
        ProcessKey processKey = logAccessManager.assertLogAccess(instanceId);

        HttpUtils.Range range = HttpUtils.parseRangeHeaderValue(rangeHeader);

        ProcessLog l = logManager.get(processKey, range.start(), range.end());
        return ProcessLogResourceV2.toResponse(instanceId, 0, l, range);
    }

    /**
     * Appends a process' log.
     *
     * @deprecated in favor of the /api/v2/process/{id}/log* endpoints. The endpoint is still used for the runtime-v1.
     */
    @POST
    @jakarta.ws.rs.Path("{id}/log")
    @Consumes(MediaType.APPLICATION_OCTET_STREAM)
    @WithTimer
    @Deprecated()
    @Operation(description = "Appends a process' log", operationId = "appendProcessLog")
    @RequestBody(description = "Log content", required = true,
            content = @Content(mediaType = MediaType.APPLICATION_OCTET_STREAM,
                    schema = @Schema(type = "string", format = "binary")
            )
    )
    public void appendLog(@PathParam("id") UUID instanceId, InputStream data) {
        ProcessKey processKey = assertProcessKey(instanceId);

        try {
            byte[] ab = data.readAllBytes();
            int upper = logManager.log(processKey, ab);

            // whenever we accept logs from an external source (e.g. from an Agent) we need to check
            // the log size limits
            int logSizeLimit = processCfg.getLogSizeLimit();
            if (upper >= logSizeLimit) {
                logManager.error(processKey, "Maximum log size reached: {}. Process cancelled.", logSizeLimit);
                processManager.kill(processKey);
            }
        } catch (IOException e) {
            throw new ConcordApplicationException("Error while appending a log: " + e.getMessage());
        }
    }

    /**
     * Downloads the current state snapshot of a process.
     */
    @GET
    @jakarta.ws.rs.Path("/{id}/state/snapshot")
    @Produces("application/zip")
    @Operation(description = "Download a process state snapshot")
    @ApiResponse(responseCode = "200", description = "File content",
            content = @Content(mediaType = "application/zip",
                    schema = @Schema(type = "string", format = "binary"))
    )
    public Response downloadState(@PathParam("id") UUID instanceId) {
        ProcessEntry entry = assertProcess(PartialProcessKey.from(instanceId));
        ProcessKey processKey = new ProcessKey(entry.instanceId(), entry.createdAt());

        assertProcessAccessOwner(entry, "state");

        StreamingOutput out = output -> {
            try (ZipArchiveOutputStream dst = new ZipArchiveOutputStream(output)) {
                stateManager.export(processKey, new ProcessStateManager.FilteringConsumer(zipTo(dst), s -> {
                    if (!isSessionResource(s)) {
                        return true;
                    }
                    return isSessionKeyAccess(instanceId);
                }));
            }
        };

        return Response.ok(out, "application/zip")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + instanceId + ".zip\"")
                .build();
    }

    /**
     * Downloads a single file from the current state snapshot of a process.
     */
    @GET
    @jakarta.ws.rs.Path("/{id}/state/snapshot/{name:.*}")
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    @Validate
    @Operation(description = "Download a single file from a process state snapshot")
    @ApiResponse(responseCode = "200", description = "File content",
            content = @Content(mediaType = "application/octet-stream",
                    schema = @Schema(type = "string", format = "binary"))
    )
    public Response downloadStateFile(@PathParam("id") UUID instanceId,
                                      @PathParam("name") @NotNull @Size(min = 1) String fileName) {

        ProcessEntry p = assertProcess(PartialProcessKey.from(instanceId));
        ProcessKey processKey = new ProcessKey(p.instanceId(), p.createdAt());

        assertProcessAccessOwner(p, "state");
        assertResourceAccess(p, fileName);

        StreamingOutput out = output -> {
            Path tmp = stateManager.get(processKey, fileName, ProcessResource::copyToTmp)
                    .orElseThrow(() -> new ConcordApplicationException("State file not found: " + fileName, Status.NOT_FOUND));

            try (InputStream in = Files.newInputStream(tmp)) {
                in.transferTo(output);
            } finally {
                Files.delete(tmp);
            }
        };

        return Response.ok(out)
                .build();
    }

    /**
     * Upload process attachments.
     */
    @POST
    @jakarta.ws.rs.Path("{id}/attachment")
    @Consumes(MediaType.APPLICATION_OCTET_STREAM)
    @Operation(description = "Upload process attachments", operationId = "uploadProcessAttachments")
    @RequestBody(description = "Attachment content", required = true,
            content = @Content(mediaType = MediaType.APPLICATION_OCTET_STREAM,
                    schema = @Schema(type = "string", format = "binary")
            )
    )

    public void uploadAttachments(@PathParam("id") UUID instanceId, InputStream data) {
        ProcessEntry entry = assertProcess(PartialProcessKey.from(instanceId));
        processAccessManager.assertWriteAccess(entry);
        ProcessKey processKey = new ProcessKey(entry.instanceId(), entry.createdAt());

        Path tmpIn = null;
        Path tmpDir = null;
        try {
            tmpIn = PathUtils.createTempFile("attachments", ".zip");
            Files.copy(data, tmpIn, StandardCopyOption.REPLACE_EXISTING);

            tmpDir = PathUtils.createTempDir("attachments");
            zipService.unzip(tmpIn, tmpDir);

            assertAttachmentsPolicy(tmpDir, entry);

            Path finalTmpDir = tmpDir;
            stateManager.tx(tx -> {
                stateManager.deleteDirectory(tx, processKey, path(Constants.Files.JOB_ATTACHMENTS_DIR_NAME, Constants.Files.JOB_STATE_DIR_NAME));
                stateManager.importPath(tx, processKey, Constants.Files.JOB_ATTACHMENTS_DIR_NAME, finalTmpDir, (p, attrs) -> true);
            });

            Map<String, Object> out = OutVariablesUtils.read(tmpDir);
            if (out.isEmpty()) {
                queueDao.removeMeta(processKey, "out");
            } else {
                queueDao.updateMeta(processKey, Collections.singletonMap("out", out));
            }
        } catch (PolicyException e) {
            throw new ConcordApplicationException(e.getMessage(), Status.FORBIDDEN);
        } catch (IOException e) {
            log.error("uploadAttachments ['{}'] -> error", processKey, e);
            throw new ConcordApplicationException("upload error: " + e.getMessage());
        } finally {
            if (tmpDir != null) {
                try {
                    PathUtils.deleteRecursively(tmpDir);
                } catch (IOException e) {
                    log.warn("uploadAttachments -> cleanup error: {}", e.getMessage());
                }
            }
            if (tmpIn != null) {
                try {
                    Files.delete(tmpIn);
                } catch (IOException e) {
                    log.warn("uploadAttachments -> cleanup error: {}", e.getMessage());
                }
            }
        }
    }

    /**
     * Decrypt a base64 string previosly encrypted with the process' project key.
     */
    @POST
    @jakarta.ws.rs.Path("{id}/decrypt")
    @Consumes(MediaType.APPLICATION_OCTET_STREAM)
    @Produces(MediaType.APPLICATION_OCTET_STREAM)
    @WithTimer
    @Operation(description = "Decrypt a base64 string previously encrypted with the process' project key", operationId = "decryptString")
    @ApiResponse(responseCode = "200", description = "Decrypted value",
            content = @Content(mediaType = MediaType.APPLICATION_OCTET_STREAM,
                    schema = @Schema(type = "string", format = "byte")
            )
    )
    public Response decrypt(@PathParam("id") UUID instanceId,
                            @Parameter(schema = @Schema(type = "string", format = "byte"))
                            InputStream data) {
        ProcessEntry entry = assertProcess(PartialProcessKey.from(instanceId));
        assertProcessAccess(entry, ResourceAccessLevel.READER, "project encrypted string");
        if (entry.projectId() == null) {
            throw new ConcordApplicationException("Project is required", Status.BAD_REQUEST);
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream(1024);
        try {
            int read;
            byte[] buf = new byte[1024];
            while ((read = data.read(buf)) > 0) {
                baos.write(buf, 0, read);

                if (baos.size() > secretStoreCfg.getMaxEncryptedStringLength()) {
                    throw new ConcordApplicationException("Value too big, limit: " + secretStoreCfg.getMaxEncryptedStringLength(),
                            Status.BAD_REQUEST);
                }
            }
        } catch (IOException e) {
            throw new ConcordApplicationException("Error while reading encrypted data: " + e.getMessage(), e);
        }

        try {
            UUID projectId = entry.projectId();
            byte[] result = encryptedValueManager.decrypt(projectId, baos.toByteArray());
            return Response.ok((StreamingOutput) output -> output.write(result))
                    .build();
        } catch (SecurityException e) {
            throw new ConcordApplicationException(e.getMessage(), Status.BAD_REQUEST);
        } catch (Exception e) {
            throw new ConcordApplicationException("Decrypt error: " + e.getMessage());
        }
    }

    /**
     * Update process metadata.
     */
    @POST
    @jakarta.ws.rs.Path("{id}/meta")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer
    @Operation(description = "Update process metadata")
    public Response updateMetadata(@PathParam("id") UUID instanceId, Map<String, Object> meta) {
        ProcessKey processKey = assertProcessKey(instanceId);

        if (!queueDao.updateMeta(processKey, meta)) {
            throw new ConcordApplicationException("Process instance not found", Status.NOT_FOUND);
        }

        return Response.ok().build();
    }

    /**
     * Set the process' wait condition.
     */
    @POST
    @jakarta.ws.rs.Path("{id}/wait")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer
    @Operation(description = "Set the process' wait condition")
    public Response setWaitCondition(@PathParam("id") UUID instanceId, Map<String, Object> waitCondition) {
        ProcessKey processKey = assertProcessKey(instanceId);
        AbstractWaitCondition condition = assertWaitCondition(waitCondition);

        if (condition instanceof ProcessExternalEventCondition extCond) {
            // do some extra sanitizing
            condition = assertExternalWaitCondition(extCond);
        }

        ProcessWaitEntry entry = processWaitManager.getWait(processKey);
        List<?> currentWaits = entry != null ? entry.waits() : null;
        if (currentWaits != null && currentWaits.size() >= processCfg.waitLimitProcessExternalEventCount()) {
            String msg = "Too many process external event waits: cannot exceed " + processCfg.waitLimitProcessExternalEventCount();
            throw new ConcordApplicationException(msg, Status.BAD_REQUEST);
        }

        // Attempt to add the wait with database-level enforcement of the max limit
        int rowsUpdated = processWaitManager.addWait(processKey, condition, processCfg.waitLimitProcessExternalEventCount());
        if (rowsUpdated == 0) {
            // This should not happen if the soft check above is correctly enforced,
            // but it indicates a race condition where the limit was exceeded
            String msg = "Too many process external event waits: cannot exceed " + processCfg.waitLimitProcessExternalEventCount();
            throw new ConcordApplicationException(msg, Status.BAD_REQUEST);
        }
        return Response.ok().build();
    }

    /**
     * Deserializes a "raw" {@link AbstractWaitCondition} to a concrete instance.
     * Throws a {@link ConcordApplicationException} if the condition is null.
     */
    private AbstractWaitCondition assertWaitCondition(Map<String, Object> waitCondition) {
        try {
            AbstractWaitCondition condition = objectMapper.convertValue(waitCondition, AbstractWaitCondition.class);
            if (condition == null) {
                throw new ConcordApplicationException("Wait condition is required", Status.BAD_REQUEST);
            }
            return condition;
        } catch (IllegalArgumentException e) {
            throw new ConcordApplicationException("Unable to construct WaitCondition from given payload.", Status.BAD_REQUEST);
        }
    }

    private ProcessExternalEventCondition assertExternalWaitCondition(ProcessExternalEventCondition condition) {
        if (condition.expiresAt() == null) {
            condition = ProcessExternalEventCondition.builder()
                    .from(condition)
                    // TODO make default configurable by server config or policy?
                    .expiresAt(OffsetDateTime.now().plusHours(2))
                    .build();
        }

        // not in past
        if (OffsetDateTime.now().isAfter(condition.expiresAt())) {
            throw new ConcordApplicationException("Expiration time must be in the future for external event wait condition", Status.BAD_REQUEST);
        }

        // not too far in the future
        if (OffsetDateTime.now().plusDays(2).isBefore(condition.expiresAt())) {
            throw new ConcordApplicationException("Expiration time is too far in the future for external event wait condition", Status.BAD_REQUEST);
        }

        if (condition.externalEvent() == null || condition.externalEvent().isBlank()) {
            throw new ConcordApplicationException("External event name is required for external event wait condition", Status.BAD_REQUEST);
        }

        if (condition.externalEvent().length() > 128) {
            throw new ConcordApplicationException("externalEvent value is too long", Status.BAD_REQUEST);
        }

        if (condition.resumeEvent().length() > 128) {
            throw new ConcordApplicationException("resumeEvent value is too long", Status.BAD_REQUEST);
        }

        String saveAs = condition.saveAs();
        if (saveAs != null && saveAs.length() > 128) {
            throw new ConcordApplicationException("saveAs value is too long", Status.BAD_REQUEST);
        }

        return condition;
    }

    /**
     * Clears an external event wait condition for a process.
     */
    @POST
    @javax.ws.rs.Path("/{id}/wait/external/{eventId}/clear")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @WithTimer
    @Operation(description = "Clears a process' wait condition for an external event with optional variables payload")
    public Response clearExternalWaitCondition(
            @PathParam("id") UUID instanceId,
            @PathParam("eventId") String externalEvent,
            InputStream body
    ) {

        // Find the process and its wait condition(s)
        ProcessKey pk = assertProcessKey(instanceId);
        ProcessWaitEntry waitEntry = processWaitManager.getWait(pk);

        if (waitEntry == null || waitEntry.waits() == null) {
            return Response.status(Status.NOT_FOUND).entity("No wait conditions found").build();
        }

        Map<String, Serializable> variables = readWaitResumeVars(body);

        AtomicBoolean updated = new AtomicBoolean(false);

        List<AbstractWaitCondition> waits = Objects.requireNonNull(waitEntry.waits()).stream()
                .map(this::assertWaitCondition)
                .map(condition -> {
                    if (condition instanceof ProcessExternalEventCondition extCond
                            && extCond.externalEvent().equals(externalEvent)
                            && extCond.waiting()) {

                        updated.set(true);
                        return ProcessExternalEventCondition.builder()
                                .from(extCond)
                                .waiting(false)
                                .variables(variables)
                                .build();
                    } else {
                        return condition;
                    }
                })
                .toList();

        if (!updated.get()) {
            return Response.status(Status.NOT_FOUND)
                    .entity("No matching external event wait condition found or already cleared")
                    .build();
        }

        // Persist the updated wait conditions
        processWaitManager.tx(tx -> {
            processWaitManager.setWait(tx, pk, waits, true, waitEntry.version());
        });

        return Response.ok().build();
    }

    private Map<String, Serializable> readWaitResumeVars(InputStream is) {
        if (is == null) {
            return Map.of();
        }

        // Read body in chunks to avoid loading large payloads into memory
        // Enforce a maximum size limit to prevent abuse
        final int maxBodySize = processCfg.waitLimitProcessExternalEventVarsSize();
        final int chunkSize = 2046;
        ByteArrayOutputStream baos = new ByteArrayOutputStream(maxBodySize);

        try {
            byte[] buffer = new byte[chunkSize];
            int bytesRead;
            while ((bytesRead = is.read(buffer)) > 0) {
                baos.write(buffer, 0, bytesRead);
                if (baos.size() > maxBodySize) {
                    throw new ConcordApplicationException(
                            "Request body too large: exceeds " + maxBodySize + " bytes limit",
                            Status.BAD_REQUEST);
                }
            }

            if (baos.size() == 0) {
                return Map.of();
            }

            return objectMapper.readValue(baos.toByteArray(), new TypeReference<>() {});
        } catch (IOException e) {
            throw new ConcordApplicationException("Error parsing request body: " + e.getMessage(), Status.BAD_REQUEST);
        }
    }

    private ProcessKey assertProcessKey(UUID instanceId) {
        ProcessKey processKey = processKeyCache.get(instanceId);
        if (processKey == null) {
            throw new ConcordApplicationException("Process instance not found: " + instanceId, Status.NOT_FOUND);
        }
        return processKey;
    }

    private void assertProcessAccessOwner(ProcessEntry pe, String downloadEntity) {
        assertProcessAccess(pe, ResourceAccessLevel.OWNER, downloadEntity);
    }

    private void assertProcessAccess(ProcessEntry pe, ResourceAccessLevel accessLevel, String entity) {
        UserPrincipal principal = UserPrincipal.assertCurrent();

        UUID initiatorId = pe.initiatorId();
        if (principal.getId().equals(initiatorId)) {
            // process owners should be able to download the process' state
            return;
        }

        if (Roles.isAdmin() || Roles.isGlobalReader()) {
            return;
        }

        if (pe.projectId() != null) {
            projectAccessManager.assertAccess(pe.projectId(), accessLevel, true);
            return;
        }

        throw new UnauthorizedException("The current user (" + principal.getUsername() + ") doesn't have " +
                "the necessary permissions to download " + entity + " : " + pe.instanceId());
    }

    private void assertForkAccess(ProcessEntry parent) {
        UserPrincipal principal = UserPrincipal.assertCurrent();

        if (Roles.isAdmin() || principal.getId().equals(parent.initiatorId())) {
            return;
        }

        throw new UnauthorizedException("The current user (" + principal.getUsername() + ") doesn't have " +
                "the necessary permissions to fork the process: " + parent.instanceId());
    }

    private void assertResourceAccess(ProcessEntry pe, String resource) {
        if (!isSessionResource(resource)) {
            return;
        }

        if (isSessionKeyAccess(pe.instanceId())) {
            return;
        }

        throw new UnauthorizedException("Resource accessible with session process key only");
    }

    private boolean isSessionResource(String resource) {
        return resource.startsWith(path(Constants.Files.JOB_ATTACHMENTS_DIR_NAME, Constants.Files.JOB_SESSION_FILES_DIR_NAME));
    }

    private boolean isSessionKeyAccess(UUID instanceId) {
        SessionKeyPrincipal principal = SessionKeyPrincipal.getCurrent();
        return principal != null && principal.getProcessKey().getInstanceId().equals(instanceId);
    }

    private ProcessEntry assertProcess(PartialProcessKey processKey) {
        ProcessEntry p = processQueueManager.get(processKey);
        if (p == null) {
            throw new ConcordApplicationException("Process instance not found", Status.NOT_FOUND);
        }
        return p;
    }

    private StartProcessResponse toResponse(ProcessResult r) {
        return new StartProcessResponse(r.getInstanceId());
    }

    private PartialProcessKey assertPartialKey(UUID id) {
        if (id == null) {
            return null;
        }

        PartialProcessKey k = PartialProcessKey.from(id);
        if (!queueDao.exists(k)) {
            throw new ValidationErrorsException("Unknown instance ID: " + id);
        }

        return k;
    }

    private static Optional<Path> copyToTmp(InputStream in) {
        try {
            Path p = PathUtils.createTempFile("state", ".bin");
            try (OutputStream out = Files.newOutputStream(p)) {
                in.transferTo(out);
            }
            return Optional.of(p);
        } catch (IOException e) {
            throw new ConcordApplicationException("Error while copying a state file: " + e.getMessage(), e);
        }
    }

    private static RuntimeException syncIsForbidden() {
        return new ConcordApplicationException("The 'sync' mode is no longer available. " +
                                               "Please use sync=false and poll for the status updates.", Status.BAD_REQUEST);
    }

    private void assertAttachmentsPolicy(Path tmpDir, ProcessEntry entry) throws IOException {
        PolicyEngine policy = policyManager.get(entry.orgId(), entry.projectId(), UserPrincipal.assertCurrent().getUser().getId());
        if (policy == null) {
            return;
        }

        CheckResult<AttachmentsRule, Long> checkResult = policy.getAttachmentsPolicy().check(tmpDir);
        if (!checkResult.getDeny().isEmpty()) {
            String errorMessage = buildErrorMessage(checkResult.getDeny());
            processLogManager.error(new ProcessKey(entry.instanceId(), entry.createdAt()), errorMessage);
            throw new PolicyException("Found forbidden policy: " + errorMessage);
        }
    }

    private String buildErrorMessage(List<CheckResult.Item<AttachmentsRule, Long>> errors) {
        String defaultMessage = "Attachments too big: current {0} bytes, limit {1} bytes";

        StringBuilder sb = new StringBuilder();
        for (CheckResult.Item<AttachmentsRule, Long> e : errors) {
            AttachmentsRule r = e.getRule();

            String msg = r.msg() != null ? r.msg() : defaultMessage;
            long actualSize = e.getEntity();
            long limit = r.maxSizeInBytes();

            sb.append(MessageFormat.format(requireNonNull(msg), actualSize, limit)).append(';');
        }
        return sb.toString();
    }
}
