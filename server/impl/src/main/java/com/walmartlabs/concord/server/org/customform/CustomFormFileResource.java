package com.walmartlabs.concord.server.org.customform;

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

import com.walmartlabs.concord.policyengine.FormFileStoragePolicy;
import com.walmartlabs.concord.server.GenericOperationResult;
import com.walmartlabs.concord.server.MultipartUtils;
import com.walmartlabs.concord.server.OperationResult;
import com.walmartlabs.concord.server.sdk.ConcordApplicationException;
import com.walmartlabs.concord.server.sdk.validation.ValidationErrorsException;
import com.walmartlabs.concord.server.sdk.rest.Resource;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jboss.resteasy.plugins.providers.multipart.InputPart;
import org.jboss.resteasy.plugins.providers.multipart.MultipartInputImpl;

import javax.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Providers;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.List;

@Path("/api/v1/org")
@Tag(name = "Custom Form Files")
public class CustomFormFileResource implements Resource {

    private static final long MULTIPART_OVERHEAD = 64L * 1024;
    private final CustomFormFileManager manager;

    @Inject
    public CustomFormFileResource(CustomFormFileManager manager) {
        this.manager = manager;
    }

    @GET
    @Path("/{orgName}/formfiles")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(description = "List organization Form Files", operationId = "listCustomFormFiles")
    public List<CustomFormFileEntry> list(@PathParam("orgName") String orgName) {
        return manager.list(orgName);
    }

    @GET
    @Path("/{orgName}/formfiles-management/capacity")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(description = "Get organization Form File storage usage and limits", operationId = "getCustomFormFileCapacity")
    public CustomFormFileCapacity getCapacity(@PathParam("orgName") String orgName) {
        return manager.getCapacity(orgName);
    }

    @GET
    @Path("/{orgName}/formfiles/{filePath:.*}")
    public Response get(@PathParam("orgName") String orgName,
                        @PathParam("filePath") String filePath) {
        CustomFormFileEntry entry = manager.get(orgName, filePath);
        return Response.ok(entry.data(), entry.contentType()).build();
    }

    @PUT
    @Path("/{orgName}/formfiles/{filePath:.*}")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(description = "Upload an organization form file", operationId = "uploadCustomFormFile")
    public GenericOperationResult put(@PathParam("orgName") String orgName,
                                      @PathParam("filePath") String filePath,
                                      @QueryParam("visibility") CustomFormFileVisibility visibility,
                                      @Context HttpHeaders headers,
                                      @Context Providers providers,
                                      @Parameter(schema = @Schema(type = "object", implementation = CustomFormFileUploadRequest.class))
                                      InputStream input) throws IOException {
        FormFileStoragePolicy policy = manager.prepareUpload(orgName, filePath, visibility);
        long maxSize = policy.getMaxSizeInBytes();
        long requestLimit = maxSize > Long.MAX_VALUE - MULTIPART_OVERHEAD
                ? Long.MAX_VALUE : Math.max(0, maxSize) + MULTIPART_OVERHEAD;
        java.nio.file.Path requestFile = Files.createTempFile("concord-form-upload-", ".multipart");
        try {
            long total = 0;
            try (OutputStream out = Files.newOutputStream(requestFile)) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer, 0,
                        (int) Math.min(buffer.length, total == requestLimit ? 1 : requestLimit - total))) != -1) {
                    if (count > requestLimit - total) {
                        throw new ValidationErrorsException("Form file multipart request exceeds the permitted size");
                    }
                    out.write(buffer, 0, count);
                    total += count;
                }
            }
            var multipart = new MultipartInputImpl(headers.getMediaType(), providers);
            try (InputStream request = Files.newInputStream(requestFile)) {
                multipart.parse(request);
                InputPart file = multipart.getParts().stream()
                        .filter(p -> "file".equals(MultipartUtils.extractName(p)))
                        .findFirst()
                        .orElseThrow(() -> new ConcordApplicationException("file not specified", Response.Status.BAD_REQUEST));
                try (InputStream in = file.getBody()) {
                    byte[] data = in.readAllBytes();
                    if (total - data.length > MULTIPART_OVERHEAD) {
                        throw new ValidationErrorsException("Form file multipart overhead exceeds the permitted size");
                    }
                    MediaType mediaType = file.getMediaType();
                    String contentType = mediaType != null ? mediaType.toString() : "application/octet-stream";
                    OperationResult result = manager.upsert(orgName, filePath, contentType, visibility, data);
                    return new GenericOperationResult(result);
                }
            } finally {
                multipart.close();
            }
        } finally {
            Files.deleteIfExists(requestFile);
        }
    }

    @POST
    @Path("/{orgName}/formfiles-management/visibility/{filePath:.*}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public GenericOperationResult updateVisibility(@PathParam("orgName") String orgName,
                                                   @PathParam("filePath") String filePath,
                                                   CustomFormFileVisibility visibility) {
        return new GenericOperationResult(manager.updateVisibility(orgName, filePath, visibility));
    }

    @POST
    @Path("/{orgName}/formfiles-management/rename/{filePath:.*}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public GenericOperationResult rename(@PathParam("orgName") String orgName,
                                         @PathParam("filePath") String filePath,
                                         RenameCustomFormFileRequest request) {
        return new GenericOperationResult(manager.rename(orgName, filePath, request.path()));
    }

    @DELETE
    @Path("/{orgName}/formfiles/{filePath:.*}")
    @Produces(MediaType.APPLICATION_JSON)
    @Operation(description = "Delete an organization Form File", operationId = "deleteCustomFormFile")
    public GenericOperationResult delete(@PathParam("orgName") String orgName,
                                         @PathParam("filePath") String filePath) {
        return new GenericOperationResult(manager.delete(orgName, filePath));
    }
}
