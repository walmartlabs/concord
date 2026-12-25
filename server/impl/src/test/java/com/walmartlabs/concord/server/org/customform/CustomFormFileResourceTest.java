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

import com.walmartlabs.concord.server.OperationResult;
import com.walmartlabs.concord.policyengine.FormFileStoragePolicy;
import com.walmartlabs.concord.policyengine.FormFileStorageRule;
import com.walmartlabs.concord.server.cfg.CustomFormFileAccessConfiguration;
import com.walmartlabs.concord.server.sdk.ConcordApplicationException;
import com.walmartlabs.concord.server.sdk.validation.ValidationErrorsException;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import org.jboss.resteasy.core.SynchronousDispatcher;
import org.jboss.resteasy.core.providerfactory.ResteasyProviderFactoryImpl;
import org.jboss.resteasy.mock.MockHttpRequest;
import org.jboss.resteasy.mock.MockHttpResponse;
import org.jboss.resteasy.plugins.providers.RegisterBuiltin;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CustomFormFileResourceTest {

    @Test
    void usesContentTypeOfNamedFilePart() throws Exception {
        var manager = mock(CustomFormFileManager.class);
        when(manager.prepareUpload("org", "image.svg", CustomFormFileVisibility.PRIVATE))
                .thenReturn(new FormFileStoragePolicy(FormFileStorageRule.of(null, 100L, null)));
        var data = "<svg/>".getBytes(StandardCharsets.UTF_8);
        when(manager.upsert("org", "image.svg", "image/svg+xml", CustomFormFileVisibility.PRIVATE, data))
                .thenReturn(OperationResult.CREATED);
        var request = part("description", "text/plain", "extra") + part("file", "image/svg+xml", "<svg/>") + "--boundary--\r\n";

        resource(manager).put("org", "image.svg", CustomFormFileVisibility.PRIVATE, headers(), null, stream(request));

        verify(manager).upsert("org", "image.svg", "image/svg+xml", CustomFormFileVisibility.PRIVATE, data);
    }

    @Test
    void rejectsMissingFilePart() {
        var manager = mock(CustomFormFileManager.class);
        when(manager.prepareUpload("org", "image.svg", null))
                .thenReturn(new FormFileStoragePolicy(FormFileStorageRule.of(null, 100L, null)));
        var request = part("other", "text/plain", "extra") + "--boundary--\r\n";

        var error = assertThrows(ConcordApplicationException.class,
                () -> resource(manager).put("org", "image.svg", null, headers(), null, stream(request)));
        assertEquals(400, error.getResponse().getStatus());
        verify(manager, never()).upsert(any(), any(), any(), any(), any());
    }

    @Test
    void checksAccessBeforeReading() throws IOException {
        var manager = mock(CustomFormFileManager.class);
        var input = mock(InputStream.class);
        when(manager.prepareUpload("org", "image.svg", null)).thenThrow(new ValidationErrorsException("denied"));

        assertThrows(ValidationErrorsException.class,
                () -> resource(manager).put("org", "image.svg", null, headers(), null, input));
        verify(input, never()).read(any(byte[].class), anyInt(), anyInt());
    }

    @Test
    void resteasyDispatchDoesNotParseMultipartBeforeAuthorization() throws Exception {
        var manager = mock(CustomFormFileManager.class);
        when(manager.prepareUpload("org", "image.svg", null))
                .thenThrow(new ConcordApplicationException("denied", jakarta.ws.rs.core.Response.Status.FORBIDDEN));
        var input = mock(InputStream.class);
        var providers = new ResteasyProviderFactoryImpl();
        RegisterBuiltin.register(providers);
        var dispatcher = new SynchronousDispatcher(providers);
        dispatcher.getRegistry().addSingletonResource(resource(manager));
        var request = MockHttpRequest.put("/api/v1/org/org/formfiles/image.svg")
                .contentType("multipart/form-data; boundary=boundary").content(input);
        var response = new MockHttpResponse();

        dispatcher.invoke(request, response);

        assertEquals(403, response.getStatus());
        verify(input, never()).read(any(byte[].class), anyInt(), anyInt());
        verify(input, never()).read();
    }

    @Test
    void resteasyDispatchAcceptsMultipartUpload() throws Exception {
        var manager = mock(CustomFormFileManager.class);
        when(manager.prepareUpload("org", "image.svg", null))
                .thenReturn(new FormFileStoragePolicy(FormFileStorageRule.of(null, 100L, null)));
        var data = "<svg/>".getBytes(StandardCharsets.UTF_8);
        when(manager.upsert("org", "image.svg", "image/svg+xml", null, data)).thenReturn(OperationResult.CREATED);
        var providers = new ResteasyProviderFactoryImpl();
        RegisterBuiltin.register(providers);
        var dispatcher = new SynchronousDispatcher(providers);
        dispatcher.getRegistry().addSingletonResource(resource(manager));
        var request = MockHttpRequest.put("/api/v1/org/org/formfiles/image.svg")
                .contentType("multipart/form-data; boundary=boundary")
                .content(stream(part("file", "image/svg+xml", "<svg/>") + "--boundary--\r\n"));
        var response = new MockHttpResponse();

        dispatcher.invoke(request, response);

        assertEquals(200, response.getStatus());
        verify(manager).upsert("org", "image.svg", "image/svg+xml", null, data);
    }

    @Test
    void reservedLookingFilePathsAreServedAsFiles() throws Exception {
        for (var path : java.util.List.of("capacity", "images/access", "images/access/bulk", "images/rename",
                "images/visibility", "access", "access/bulk")) {
            var manager = mock(CustomFormFileManager.class);
            var data = "file contents".getBytes(StandardCharsets.UTF_8);
            when(manager.get("org", path)).thenReturn(
                    new CustomFormFileEntry(path, "text/plain", data.length, CustomFormFileVisibility.PRIVATE, data));
            when(manager.prepareUpload("org", path, null))
                    .thenReturn(new FormFileStoragePolicy(FormFileStorageRule.of(null, 100L, null)));
            when(manager.upsert("org", path, "text/plain;charset=us-ascii", null, data)).thenReturn(OperationResult.CREATED);
            when(manager.delete("org", path)).thenReturn(OperationResult.DELETED);
            var response = dispatch(manager, MockHttpRequest.get("/api/v1/org/org/formfiles/" + path));

            assertEquals(200, response.getStatus(), path);
            assertArrayEquals(data, response.getOutput(), path);
            assertEquals(200, dispatch(manager, MockHttpRequest.put("/api/v1/org/org/formfiles/" + path)
                    .contentType("multipart/form-data; boundary=boundary")
                    .content(stream(part("file", "text/plain", "file contents") + "--boundary--\r\n"))).getStatus(), path);
            assertEquals(200, dispatch(manager, MockHttpRequest.delete("/api/v1/org/org/formfiles/" + path))
                    .getStatus(), path);
            verify(manager).get("org", path);
            verify(manager).prepareUpload("org", path, null);
            verify(manager).upsert("org", path, "text/plain;charset=us-ascii", null, data);
            verify(manager).delete("org", path);
            verifyNoMoreInteractions(manager);
        }
    }

    @Test
    void servesCacheableFilesWithValidator() throws Exception {
        var manager = mock(CustomFormFileManager.class);
        when(manager.get("org", "logo.svg")).thenReturn(entry(CustomFormFileVisibility.PRIVATE, "7"));

        var response = dispatch(manager, cacheConfig(true, Duration.ofHours(1)), MockHttpRequest.get("/api/v1/org/org/formfiles/logo.svg"));

        assertEquals(200, response.getStatus());
        assertEquals("private, max-age=3600", response.getOutputHeaders().getFirst("Cache-Control"));
        assertEquals("\"7-4\"", response.getOutputHeaders().getFirst("ETag"));
        verify(manager, never()).getMetadata(any(), any());
    }

    @Test
    void cachesPublicFilesTheSameWay() throws Exception {
        var manager = mock(CustomFormFileManager.class);
        when(manager.get("org", "logo.svg")).thenReturn(entry(CustomFormFileVisibility.PUBLIC, "7"));

        var response = dispatch(manager, cacheConfig(true, Duration.ofMinutes(5)), MockHttpRequest.get("/api/v1/org/org/formfiles/logo.svg"));

        assertEquals("private, max-age=300", response.getOutputHeaders().getFirst("Cache-Control"));
    }

    @Test
    void returnsNotModifiedWithoutLoadingTheContent() throws Exception {
        var manager = mock(CustomFormFileManager.class);
        when(manager.getMetadata("org", "logo.svg")).thenReturn(entry(CustomFormFileVisibility.PRIVATE, "7", null));

        var request = MockHttpRequest.get("/api/v1/org/org/formfiles/logo.svg").header("If-None-Match", "\"1-1\", W/\"7-4\"");
        var response = dispatch(manager, cacheConfig(true, Duration.ofHours(1)), request);

        assertEquals(304, response.getStatus());
        assertEquals("\"7-4\"", response.getOutputHeaders().getFirst("ETag"));
        assertEquals("private, max-age=3600", response.getOutputHeaders().getFirst("Cache-Control"));
        verify(manager, never()).get(any(), any());
    }

    @Test
    void returnsNewContentWhenTheValidatorDoesNotMatch() throws Exception {
        var manager = mock(CustomFormFileManager.class);
        when(manager.getMetadata("org", "logo.svg")).thenReturn(entry(CustomFormFileVisibility.PRIVATE, "8", null));
        when(manager.get("org", "logo.svg")).thenReturn(entry(CustomFormFileVisibility.PRIVATE, "8"));

        var request = MockHttpRequest.get("/api/v1/org/org/formfiles/logo.svg").header("If-None-Match", "\"7-4\"");
        var response = dispatch(manager, cacheConfig(true, Duration.ofHours(1)), request);

        assertEquals(200, response.getStatus());
        assertEquals("\"8-4\"", response.getOutputHeaders().getFirst("ETag"));
        assertArrayEquals("data".getBytes(StandardCharsets.UTF_8), response.getOutput());
    }

    @Test
    void doesNotRevealFilesTheUserCanNoLongerRead() throws Exception {
        var manager = mock(CustomFormFileManager.class);
        when(manager.getMetadata("org", "logo.svg"))
                .thenThrow(new ConcordApplicationException("denied", jakarta.ws.rs.core.Response.Status.FORBIDDEN));

        var request = MockHttpRequest.get("/api/v1/org/org/formfiles/logo.svg").header("If-None-Match", "\"7-4\"");

        var response = dispatch(manager, cacheConfig(true, Duration.ofHours(1)), request);

        assertEquals(403, response.getStatus());
        assertNull(response.getOutputHeaders().getFirst("ETag"));
        verify(manager, never()).get(any(), any());
    }

    @Test
    void doesNotAllowCachingWhenDisabled() throws Exception {
        var manager = mock(CustomFormFileManager.class);
        when(manager.get("org", "logo.svg")).thenReturn(entry(CustomFormFileVisibility.PRIVATE, "7"));

        var request = MockHttpRequest.get("/api/v1/org/org/formfiles/logo.svg").header("If-None-Match", "\"7-4\"");
        var response = dispatch(manager, cacheConfig(false, Duration.ofHours(1)), request);

        assertEquals(200, response.getStatus());
        assertEquals("no-store", response.getOutputHeaders().getFirst("Cache-Control"));
        assertNull(response.getOutputHeaders().getFirst("ETag"));
        verify(manager, never()).getMetadata(any(), any());
    }

    @Test
    void managementRoutesHandleNestedReservedLookingPaths() throws Exception {
        var manager = mock(CustomFormFileManager.class);
        var path = "folder/access/bulk";
        when(manager.getCapacity("org")).thenReturn(new CustomFormFileCapacity(1, 10, 1, 10));
        when(manager.getAccessLevel("org", path)).thenReturn(java.util.List.of());
        when(manager.updateVisibility("org", path, CustomFormFileVisibility.PUBLIC)).thenReturn(OperationResult.UPDATED);
        when(manager.rename("org", path, "new/path")).thenReturn(OperationResult.UPDATED);
        when(manager.updateAccessLevel(eq("org"), eq(path), anyCollection(), anyBoolean())).thenReturn(OperationResult.UPDATED);

        var base = "/api/v1/org/org/formfiles-management/";
        assertEquals(200, dispatch(manager, MockHttpRequest.get(base + "capacity")).getStatus());
        assertEquals(200, dispatch(manager, MockHttpRequest.get(base + "access/" + path)).getStatus());
        assertEquals(200, dispatch(manager, MockHttpRequest.post(base + "visibility/" + path)
                .contentType(MediaType.APPLICATION_JSON).content(stream("\"PUBLIC\""))).getStatus());
        assertEquals(200, dispatch(manager, MockHttpRequest.post(base + "rename/" + path)
                .contentType(MediaType.APPLICATION_JSON).content(stream("{\"path\":\"new/path\"}"))).getStatus());
        assertEquals(200, dispatch(manager, MockHttpRequest.post(base + "access/" + path)
                .contentType(MediaType.APPLICATION_JSON).content(stream("{\"teamName\":\"team\",\"level\":\"READER\"}"))).getStatus());
        assertEquals(200, dispatch(manager, MockHttpRequest.post(base + "access-bulk/" + path)
                .contentType(MediaType.APPLICATION_JSON).content(stream("[]"))).getStatus());

        verify(manager).getCapacity("org");
        verify(manager).getAccessLevel("org", path);
        verify(manager).updateVisibility("org", path, CustomFormFileVisibility.PUBLIC);
        verify(manager).rename("org", path, "new/path");
        verify(manager).updateAccessLevel(eq("org"), eq(path), anyCollection(), eq(false));
        verify(manager).updateAccessLevel(eq("org"), eq(path), anyCollection(), eq(true));
        verifyNoMoreInteractions(manager);
    }

    @Test
    void rejectsOversizedRequestAndFile() {
        var manager = mock(CustomFormFileManager.class);
        when(manager.prepareUpload("org", "image.svg", null))
                .thenReturn(new FormFileStoragePolicy(FormFileStorageRule.of(null, 4L, null)));
        when(manager.upsert(eq("org"), eq("image.svg"), eq("image/svg+xml"), isNull(), any(byte[].class)))
                .thenThrow(new ValidationErrorsException("storage quota exceeded"));
        var fileTooLarge = part("file", "image/svg+xml", "12345") + "--boundary--\r\n";
        assertThrows(ValidationErrorsException.class,
                () -> resource(manager).put("org", "image.svg", null, headers(), null, stream(fileTooLarge)));
        assertThrows(ValidationErrorsException.class,
                () -> resource(manager).put("org", "image.svg", null, headers(), null,
                        new ByteArrayInputStream(new byte[64 * 1024 + 5])));
        verify(manager, times(1)).upsert(any(), any(), any(), any(), any());
    }

    @Test
    void enforcesMultipartOverheadAtExactBoundary() throws Exception {
        var manager = mock(CustomFormFileManager.class);
        when(manager.prepareUpload("org", "image.svg", null))
                .thenReturn(new FormFileStoragePolicy(FormFileStorageRule.of(null, 100L, null)));
        var data = "123".getBytes(StandardCharsets.UTF_8);
        when(manager.upsert("org", "image.svg", "image/svg+xml", null, data)).thenReturn(OperationResult.CREATED);
        var prefix = part("file", "image/svg+xml", "123")
                + "--boundary\r\nContent-Disposition: form-data; name=\"extra\"\r\nContent-Type: text/plain\r\n\r\n";
        var suffix = "\r\n--boundary--\r\n";
        int padding = 64 * 1024 - (prefix.length() + suffix.length() - data.length);

        resource(manager).put("org", "image.svg", null, headers(), null, stream(prefix + "a".repeat(padding) + suffix));
        verify(manager).upsert("org", "image.svg", "image/svg+xml", null, data);
        assertThrows(ValidationErrorsException.class, () -> resource(manager).put("org", "image.svg", null,
                headers(), null, stream(prefix + "a".repeat(padding + 1) + suffix)));
        verify(manager, times(1)).upsert(any(), any(), any(), any(), any());
    }

    private static CustomFormFileResource resource(CustomFormFileManager manager) {
        return new CustomFormFileResource(manager, mock(CustomFormFileAccessConfiguration.class));
    }

    private static CustomFormFileAccessConfiguration cacheConfig(boolean enabled, Duration maxAge) {
        var cfg = mock(CustomFormFileAccessConfiguration.class);
        when(cfg.isClientCacheEnabled()).thenReturn(enabled);
        when(cfg.getClientCacheMaxAge()).thenReturn(maxAge);
        return cfg;
    }

    private static CustomFormFileEntry entry(CustomFormFileVisibility visibility, String version) {
        return entry(visibility, version, "data".getBytes(StandardCharsets.UTF_8));
    }

    private static CustomFormFileEntry entry(CustomFormFileVisibility visibility, String version, byte[] data) {
        return new CustomFormFileEntry("logo.svg", "image/svg+xml", 4, visibility, data, version);
    }

    private static MockHttpResponse dispatch(CustomFormFileManager manager, MockHttpRequest request) {
        return dispatch(manager, mock(CustomFormFileAccessConfiguration.class), request);
    }

    private static MockHttpResponse dispatch(CustomFormFileManager manager, CustomFormFileAccessConfiguration cfg,
                                             MockHttpRequest request) {
        var providers = new ResteasyProviderFactoryImpl();
        RegisterBuiltin.register(providers);
        var dispatcher = new SynchronousDispatcher(providers);
        dispatcher.getRegistry().addSingletonResource(new CustomFormFileResource(manager, cfg));
        var response = new MockHttpResponse();
        dispatcher.invoke(request, response);
        return response;
    }

    private static HttpHeaders headers() {
        var headers = mock(HttpHeaders.class);
        when(headers.getMediaType()).thenReturn(MediaType.valueOf("multipart/form-data; boundary=boundary"));
        return headers;
    }

    private static String part(String name, String contentType, String body) {
        return "--boundary\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\nContent-Type: "
                + contentType + "\r\n\r\n" + body + "\r\n";
    }

    private static InputStream stream(String value) {
        return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
    }
}
