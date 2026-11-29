package com.walmartlabs.concord.server.process.pipelines.processors;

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

import com.walmartlabs.concord.dependencymanager.DependencyManager;
import com.walmartlabs.concord.imports.Import;
import com.walmartlabs.concord.imports.Imports;
import com.walmartlabs.concord.repository.FetchResult;
import com.walmartlabs.concord.repository.Repository;
import com.walmartlabs.concord.repository.Snapshot;
import com.walmartlabs.concord.sdk.Constants;
import com.walmartlabs.concord.server.process.Payload;
import com.walmartlabs.concord.server.process.ResolvedGitSnapshot;
import com.walmartlabs.concord.server.process.form.CustomFormsState;
import com.walmartlabs.concord.server.process.state.ProcessStateManager;
import com.walmartlabs.concord.server.sdk.PartialProcessKey;
import com.walmartlabs.concord.server.sdk.ProcessKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StateImportingProcessorTest {

    private static final String URL = "https://example.test/repo.git";

    @TempDir
    Path workspace;

    private final ProcessStateManager stateManager = mock(ProcessStateManager.class);
    private final DependencyManager dependencyManager = mock(DependencyManager.class);
    private final ProcessKey processKey = ProcessKey.random();
    private BiFunction<Path, BasicFileAttributes, Boolean> filter;

    @Test
    void unmodifiedFormsFromIdentifiedSourcesAreLoadedLazily() throws Exception {
        Path rootForm = write("forms/root-form/index.html", "root");
        Path importedForm = write("concord/forms/imported-form/index.html", "imported");
        Path regular = write("concord.yml", "flows: {}");

        Snapshot main = snapshot(Set.of(rootForm, regular), p -> false);
        Snapshot imported = new ResolvedGitSnapshot(snapshot(Set.of(importedForm), p -> false), "abc123");
        Imports imports = Imports.of(List.of(git("https://example.test/forms.git")));

        process(payload(main, imported, imports));

        assertFalse(filter(rootForm));
        assertFalse(filter(importedForm));
        assertFalse(filter(regular));

        CustomFormsState state = written();
        assertEquals(List.of("imported-form", "root-form"), state.forms());
        assertEquals(List.of(), state.retainedForms());
        assertEquals(2, state.sources().size());
        assertTrue(state.sources().get(0).main());
        assertEquals("deadbeef", state.sources().get(0).revision());
        assertEquals("abc123", state.sources().get(1).revision());
        assertEquals("https://example.test/forms.git", state.sources().get(1).url());
    }

    @Test
    void modifiedAndUnidentifiedFormsAreRetained() throws Exception {
        Path modified = write("forms/modified/index.html", "changed");
        Path fromDirectory = write("forms/from-dir/index.html", "dir");
        Path lazy = write("forms/lazy/index.html", "lazy");
        Path payloadOnly = write("forms/payload/index.html", "payload");

        Snapshot main = snapshot(Set.of(modified, lazy), p -> p.equals(modified));
        Snapshot directory = snapshot(Set.of(fromDirectory), p -> false);
        Imports imports = Imports.of(List.of(Import.DirectoryDefinition.builder().src("x").build()));

        process(payload(main, directory, imports));

        assertTrue(filter(modified));
        assertTrue(filter(fromDirectory));
        assertTrue(filter(payloadOnly));
        assertFalse(filter(lazy));

        CustomFormsState state = written();
        assertEquals(List.of("from-dir", "lazy", "modified", "payload"), state.forms());
        assertEquals(List.of("from-dir", "modified", "payload"), state.retainedForms());
    }

    @Test
    void itemFromTheWorkspaceIsNeverStoredOrTrusted() throws Exception {
        Path item = write(Constants.Files.CUSTOM_FORMS,
                new String(new CustomFormsState(1, List.of("forged"), List.of(),
                        List.of(new CustomFormsState.Source(CustomFormsState.TYPE_GIT, false,
                                "https://evil.test/x.git", "1", null, null, "", List.of(), null))).toBytes()));
        write("forms/plain/index.html", "plain");

        process(payload(snapshot(Set.of(), p -> true), null, null));

        assertFalse(filter(item));
        CustomFormsState state = written();
        assertEquals(List.of("plain"), state.forms());
        assertEquals(List.of("plain"), state.retainedForms());
        assertTrue(state.sources().isEmpty());
    }

    @Test
    void noFormsNoItem() throws Exception {
        Path regular = write("concord.yml", "flows: {}");

        process(payload(snapshot(Set.of(regular), p -> false), null, null));

        verify(stateManager, never()).replace(any(), eq(Constants.Files.CUSTOM_FORMS), any(byte[].class));
        assertFalse(filter(regular));
    }

    @Test
    void resumeKeepsThePreviousItem() throws Exception {
        CustomFormsState previous = new CustomFormsState(1, List.of("old"), List.of(),
                List.of(new CustomFormsState.Source(CustomFormsState.TYPE_GIT, true, URL, "cafe", null, null, null, List.of(), null)));
        stateReturns(processKey, previous);
        Path regular = write("concord.yml", "flows: {}");

        process(payload(snapshot(Set.of(regular), p -> false), null, null));

        CustomFormsState state = written();
        assertEquals(previous.forms(), state.forms());
        assertEquals(previous.sources(), state.sources());
    }

    @Test
    void forkInheritsTheParentItem() throws Exception {
        UUID parentId = UUID.randomUUID();
        CustomFormsState parent = new CustomFormsState(1, List.of("inherited"), List.of(),
                List.of(new CustomFormsState.Source(CustomFormsState.TYPE_GIT, true, URL, "cafe", null, null, null, List.of(), null)));
        stateReturns(PartialProcessKey.from(parentId), parent);
        write(Constants.Files.CUSTOM_FORMS, "{}");
        Path regular = write("concord.yml", "flows: {}");

        process(payload(snapshot(Set.of(regular), p -> false), null, null).putHeader(Payload.PARENT_INSTANCE_ID, parentId));

        CustomFormsState state = written();
        assertEquals(List.of("inherited"), state.forms());
        assertEquals(parent.sources(), state.sources());
    }

    @Test
    void forkWithoutTheItemInTheWorkspaceDoesNotInherit() throws Exception {
        UUID parentId = UUID.randomUUID();
        stateReturns(PartialProcessKey.from(parentId), new CustomFormsState(1, List.of("inherited"), List.of(), List.of()));
        Path regular = write("concord.yml", "flows: {}");

        process(payload(snapshot(Set.of(regular), p -> false), null, null).putHeader(Payload.PARENT_INSTANCE_ID, parentId));

        verify(stateManager, never()).replace(any(), eq(Constants.Files.CUSTOM_FORMS), any(byte[].class));
    }

    private Payload payload(Snapshot main, Snapshot second, Imports imports) {
        Repository repository = mock(Repository.class);
        when(repository.fetchResult()).thenReturn(FetchResult.builder().head("deadbeef").build());

        List<Snapshot> snapshots = new ArrayList<>();
        snapshots.add(main);
        if (second != null) {
            snapshots.add(second);
        }

        Payload payload = new Payload(processKey)
                .putHeader(Payload.WORKSPACE_DIR, workspace)
                .putHeader(Payload.REPOSITORY, repository)
                .putHeader(Payload.REPOSITORY_SNAPSHOT, snapshots)
                .putHeader(RepositoryProcessor.REPOSITORY_INFO_KEY,
                        new RepositoryProcessor.RepositoryInfo(UUID.randomUUID(), "repo", URL, null, "main", null, null));
        if (imports != null) {
            payload = payload.putHeader(Payload.IMPORTS, imports);
        }
        return payload;
    }

    @SuppressWarnings("unchecked")
    private void process(Payload payload) {
        doAnswer(i -> {
            filter = (BiFunction<Path, BasicFileAttributes, Boolean>) i.getArgument(2);
            return null;
        }).when(stateManager).replacePath(eq(processKey), eq(workspace), any());

        new StateImportingProcessor(stateManager, dependencyManager).process(new Chain(), payload);
    }

    private boolean filter(Path p) throws Exception {
        return filter.apply(p, Files.readAttributes(p, BasicFileAttributes.class));
    }

    private CustomFormsState written() throws Exception {
        var captor = ArgumentCaptor.forClass(byte[].class);
        verify(stateManager).replace(eq(processKey), eq(Constants.Files.CUSTOM_FORMS), captor.capture());
        return CustomFormsState.read(new ByteArrayInputStream(captor.getValue()));
    }

    @SuppressWarnings("unchecked")
    private void stateReturns(PartialProcessKey key, CustomFormsState state) {
        when(stateManager.get(eq(key), eq(Constants.Files.CUSTOM_FORMS), any())).thenAnswer(i -> {
            Function<java.io.InputStream, Object> reader = i.getArgument(2);
            return reader.apply(new ByteArrayInputStream(state.toBytes()));
        });
    }

    private static Import.GitDefinition git(String url) {
        return Import.GitDefinition.builder().url(url).version("main").build();
    }

    private Path write(String path, String content) throws Exception {
        Path p = workspace.resolve(path);
        Files.createDirectories(p.getParent());
        return Files.writeString(p, content);
    }

    private static Snapshot snapshot(Set<Path> files, Predicate<Path> modified) {
        return new Snapshot() {
            @Override
            public boolean isModified(Path path, BasicFileAttributes attrs) {
                return modified.test(path);
            }

            @Override
            public boolean contains(Path path) {
                return files.contains(path);
            }
        };
    }
}
