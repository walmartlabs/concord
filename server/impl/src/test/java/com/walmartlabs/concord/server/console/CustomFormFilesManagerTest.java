package com.walmartlabs.concord.server.console;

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

import com.walmartlabs.concord.common.ZipService;
import com.walmartlabs.concord.dependencymanager.DependencyEntity;
import com.walmartlabs.concord.dependencymanager.DependencyManager;
import com.walmartlabs.concord.imports.Import;
import com.walmartlabs.concord.imports.Imports;
import com.walmartlabs.concord.repository.Repository;
import com.walmartlabs.concord.sdk.Constants;
import com.walmartlabs.concord.sdk.Secret;
import com.walmartlabs.concord.server.cfg.CustomFormConfiguration;
import com.walmartlabs.concord.server.org.OrganizationDao;
import com.walmartlabs.concord.server.org.project.RepositoryDao;
import com.walmartlabs.concord.server.org.project.RepositoryEntry;
import com.walmartlabs.concord.server.org.secret.SecretManager;
import com.walmartlabs.concord.server.process.ImmutableProcessEntry;
import com.walmartlabs.concord.server.process.ProcessEntry;
import com.walmartlabs.concord.server.process.ProcessKind;
import com.walmartlabs.concord.server.process.form.CustomFormsState;
import com.walmartlabs.concord.server.process.queue.ProcessQueueDao;
import com.walmartlabs.concord.server.process.state.ProcessStateManager;
import com.walmartlabs.concord.server.repository.RepositoryManager;
import com.walmartlabs.concord.server.sdk.ProcessKey;
import com.walmartlabs.concord.server.sdk.ProcessStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomFormFilesManagerTest {

    private static final String REPO_URL = "https://example.test/repo.git";
    private static final String COMMIT = "0123456789abcdef";

    @TempDir
    Path tempDir;

    private final UUID projectId = UUID.randomUUID();
    private final UUID repoId = UUID.randomUUID();

    private final ProcessQueueDao queueDao = mock(ProcessQueueDao.class);
    private final RepositoryDao repositoryDao = mock(RepositoryDao.class);
    private final RepositoryManager repositoryManager = mock(RepositoryManager.class);
    private final DependencyManager dependencyManager = mock(DependencyManager.class);
    private final ZipService zipService = mock(ZipService.class);
    private final OrganizationDao organizationDao = mock(OrganizationDao.class);
    private final SecretManager secretManager = mock(SecretManager.class);
    private final ProcessStateManager stateManager = mock(ProcessStateManager.class);

    @Test
    void cacheHitDoesNotTouchSources() throws Exception {
        ProcessKey processKey = process(mainSource(COMMIT));
        Repository repository = repositoryWithForms("custom-form", "branding");
        when(repositoryManager.fetch(eq(projectId), any(RepositoryEntry.class), eq(false))).thenReturn(repository);

        CustomFormFilesManager manager = manager(1024L * 1024);
        assertTrue(load(manager, processKey, "custom-form", "first"));
        assertEquals("branding", Files.readString(tempDir.resolve("first/form/custom-form.txt")));
        assertEquals("branding", Files.readString(tempDir.resolve("first/shared/shared.txt")));

        // a new manager and a different process pinned to the same commit: no Git activity at all
        ProcessKey other = process(mainSource(COMMIT));
        assertTrue(load(manager(1024L * 1024), other, "custom-form", "second"));
        assertEquals("branding", Files.readString(tempDir.resolve("second/form/custom-form.txt")));

        verify(repository, times(1)).export(any(Path.class));
        verify(repositoryManager, never()).fetch(any(UUID.class), any(RepositoryEntry.class), eq(true));
        verify(repositoryManager, times(1)).fetch(eq(projectId), any(RepositoryEntry.class), eq(false));
        try (var entries = Files.list(tempDir.resolve("forms-root"))) {
            assertTrue(entries.findAny().isEmpty());
        }
    }

    @Test
    void fetchesTheRecordedCommitNotTheCurrentBranchHead() throws Exception {
        ProcessKey processKey = process(mainSource(COMMIT));
        Repository repository = repositoryWithForms("custom-form", "branding");
        when(repositoryManager.fetch(eq(projectId), any(RepositoryEntry.class), eq(false))).thenReturn(repository);

        assertTrue(load(manager(1024L * 1024), processKey, "custom-form", "first"));

        var captor = org.mockito.ArgumentCaptor.forClass(RepositoryEntry.class);
        verify(repositoryManager).fetch(eq(projectId), captor.capture(), eq(false));
        assertEquals(COMMIT, captor.getValue().getCommitId());
        assertEquals(null, captor.getValue().getBranch());
    }

    @Test
    void doesNotHandleFormsWithoutStateOrRetainedInState() throws Exception {
        ProcessKey legacy = new ProcessKey(UUID.randomUUID(), OffsetDateTime.now().truncatedTo(ChronoUnit.MICROS));
        assertFalse(load(manager(1024L * 1024), legacy, "custom-form", "legacy"));

        ProcessKey retained = process(new CustomFormsState(1, List.of("custom-form", "lazy"),
                List.of("custom-form"), List.of(mainSource(COMMIT))));
        assertFalse(load(manager(1024L * 1024), retained, "custom-form", "retained"));
        assertFalse(load(manager(1024L * 1024), retained, "unknown", "unknown"));
        verify(repositoryManager, never()).fetch(any(UUID.class), any(RepositoryEntry.class), any(Boolean.class));
    }

    @Test
    void retainedFormGetsSharedFilesFromThePinnedSources() throws Exception {
        ProcessKey processKey = process(new CustomFormsState(1, List.of("retained", "shared"),
                List.of("retained"), List.of(mainSource(COMMIT))));
        Repository repository = repositoryWithForms("other", "branding");
        when(repositoryManager.fetch(eq(projectId), any(RepositoryEntry.class), eq(false))).thenReturn(repository);

        // the form itself stays in the process state, only shared/ comes from the sources
        assertFalse(load(manager(1024L * 1024), processKey, "retained", "first"));
        assertEquals("branding", Files.readString(tempDir.resolve("first/shared/shared.txt")));
        assertFalse(Files.exists(tempDir.resolve("first/form/custom-form.txt")));

        // and it is cached
        assertFalse(load(manager(1024L * 1024), processKey, "retained", "second"));
        assertEquals("branding", Files.readString(tempDir.resolve("second/shared/shared.txt")));
        verify(repositoryManager, times(1)).fetch(eq(projectId), any(RepositoryEntry.class), eq(false));
    }

    @Test
    void retainedFormFailsWhenItsSharedFilesCanNotBeLoaded() throws Exception {
        ProcessKey processKey = process(new CustomFormsState(1, List.of("retained", "shared"),
                List.of("retained"), List.of(mainSource(COMMIT))));
        when(repositoryManager.fetch(eq(projectId), any(RepositoryEntry.class), eq(false)))
                .thenThrow(new IllegalStateException("connection refused"));

        assertThrows(CustomFormSourceUnavailableException.class,
                () -> load(manager(1024L * 1024), processKey, "retained", "first"));
    }

    @Test
    void retainedFormDoesNotNeedSourcesWhenSharedFilesAreInTheProcessState() throws Exception {
        ProcessKey processKey = process(new CustomFormsState(1, List.of("retained", "shared"),
                List.of("retained", "shared"), List.of(mainSource(COMMIT))));

        assertFalse(load(manager(1024L * 1024), processKey, "retained", "first"));
        verify(repositoryManager, never()).fetch(any(UUID.class), any(RepositoryEntry.class), any(Boolean.class));
    }

    @Test
    void failsWhenSourceIsUnavailableAndDoesNotCacheTheFailure() throws Exception {
        ProcessKey processKey = process(mainSource(COMMIT));
        when(repositoryManager.fetch(eq(projectId), any(RepositoryEntry.class), eq(false)))
                .thenThrow(new IllegalStateException("connection refused"));

        var e = assertThrows(CustomFormSourceUnavailableException.class,
                () -> load(manager(1024L * 1024), processKey, "custom-form", "first"));
        assertTrue(e.getMessage().contains("not available"), e.getMessage());

        // the source is back: the form loads
        Repository repository = repositoryWithForms("custom-form", "branding");
        when(repositoryManager.fetch(eq(projectId), any(RepositoryEntry.class), eq(false))).thenReturn(repository);
        assertTrue(load(manager(1024L * 1024), processKey, "custom-form", "second"));
    }

    @Test
    void failsWhenTheRepositoryIsNoLongerConfiguredTheSameWay() throws Exception {
        ProcessKey processKey = process(mainSource(COMMIT));
        when(repositoryDao.get(projectId, repoId))
                .thenReturn(new RepositoryEntry("repo", "https://example.test/other.git"));

        assertThrows(CustomFormSourceUnavailableException.class,
                () -> load(manager(1024L * 1024), processKey, "custom-form", "first"));
        verify(repositoryManager, never()).fetch(any(UUID.class), any(RepositoryEntry.class), any(Boolean.class));
    }

    @Test
    void failsWhenTheFormIsMissingFromThePinnedSources() throws Exception {
        ProcessKey processKey = process(new CustomFormsState(1, List.of("missing"), List.of(),
                List.of(mainSource(COMMIT))));
        Repository repository = repositoryWithForms("custom-form", "branding");
        when(repositoryManager.fetch(eq(projectId), any(RepositoryEntry.class), eq(false))).thenReturn(repository);

        assertThrows(CustomFormSourceUnavailableException.class,
                () -> load(manager(1024L * 1024), processKey, "missing", "first"));
    }

    @Test
    void authenticatesGitImportsAndSharesCacheWithoutPasswordMaterial() throws Exception {
        UUID orgId = UUID.randomUUID();
        String url = "https://example.test/private.git";
        Secret secret = mock(Secret.class);
        CustomFormsState.Source source = secureGitImport(url, "pinned-commit");
        ProcessKey first = process(state(source));
        ProcessKey second = process(state(source));
        when(queueDao.getImports(first)).thenReturn(Imports.of(List.of(importWithSecret(url, "first-password"))));
        when(queueDao.getImports(second)).thenReturn(Imports.of(List.of(importWithSecret(url, "second-password"))));
        when(organizationDao.getId("example")).thenReturn(orgId);
        when(secretManager.getSecret(null, orgId, "git-secret", "first-password", null))
                .thenReturn(new SecretManager.DecryptedSecret(UUID.randomUUID(), secret));
        when(secretManager.getSecret(null, orgId, "git-secret", "second-password", null))
                .thenReturn(new SecretManager.DecryptedSecret(UUID.randomUUID(), secret));
        Repository repository = repositoryWithForms("custom-form", "authenticated");
        when(repositoryManager.fetch(eq(url), eq(null), eq("pinned-commit"), eq(null), eq(secret), eq(false)))
                .thenReturn(repository);

        assertTrue(load(manager(1024L * 1024), first, "custom-form", "first"));
        assertTrue(load(manager(1024L * 1024), second, "custom-form", "second"));

        assertEquals("authenticated", Files.readString(tempDir.resolve("second/form/custom-form.txt")));
        verify(secretManager).getSecret(null, orgId, "git-secret", "first-password", null);
        verify(secretManager, never()).getSecret(null, orgId, "git-secret", "second-password", null);
        verify(repository, times(1)).export(any(Path.class), any());
    }

    @Test
    void cacheKeyFollowsSourceOrderRevisionAndDestination() throws Exception {
        Repository repository = repositoryWithForms("custom-form", "content");
        when(repositoryManager.fetch(any(String.class), eq(null), anyString(), any(), any(), eq(false)))
                .thenReturn(repository);

        var a = gitImport("https://example.test/a.git", "aaa", "", List.of());
        var b = gitImport("https://example.test/b.git", "bbb", "", List.of());
        var aMoved = gitImport("https://example.test/a.git", "aab", "", List.of());
        var aElsewhere = gitImport("https://example.test/a.git", "aaa", "sub", List.of());
        // same URL spelled differently shares the entry
        var aNormalized = gitImport("HTTPS://Example.test:443/a.git/", "aaa", "", List.of());

        int n = 0;
        for (var sources : List.of(List.of(a, b), List.of(b, a), List.of(aMoved, b), List.of(aElsewhere, b))) {
            assertTrue(load(manager(1024L * 1024), process(state(sources.toArray(
                    CustomFormsState.Source[]::new))), "custom-form", "k" + n++));
        }
        verify(repository, times(8)).export(any(Path.class), any());

        assertTrue(load(manager(1024L * 1024), process(state(aNormalized, b)), "custom-form", "same"));
        verify(repository, times(8)).export(any(Path.class), any());
    }

    @Test
    void laterSourcesOverrideEarlierOnes() throws Exception {
        Repository base = mock(Repository.class);
        Repository override = mock(Repository.class);
        doAnswer(i -> {
            writeForm(i.getArgument(0), "custom-form", "base");
            return null;
        }).when(base).export(any(Path.class), any());
        doAnswer(i -> {
            writeForm(i.getArgument(0), "custom-form", "override");
            return null;
        }).when(override).export(any(Path.class), any());
        when(repositoryManager.fetch(eq("https://example.test/base.git"), eq(null), anyString(), any(), any(), eq(false)))
                .thenReturn(base);
        when(repositoryManager.fetch(eq("https://example.test/override.git"), eq(null), anyString(), any(), any(), eq(false)))
                .thenReturn(override);

        ProcessKey processKey = process(state(
                gitImport("https://example.test/base.git", "1", "", List.of()),
                gitImport("https://example.test/override.git", "2", "", List.of())));
        assertTrue(load(manager(1024L * 1024), processKey, "custom-form", "first"));
        assertEquals("override", Files.readString(tempDir.resolve("first/form/custom-form.txt")));
    }

    @Test
    void mavenSourceMustMatchTheRecordedDigest() throws Exception {
        Path archive = Files.writeString(tempDir.resolve("forms.zip"), "archive");
        DependencyEntity entity = new DependencyEntity(archive, URI.create("mvn://g:a:1.0"));
        when(dependencyManager.resolveSingle(URI.create("mvn://g:a:1.0"))).thenReturn(entity);

        var good = new CustomFormsState.Source(CustomFormsState.TYPE_MVN, false, "mvn://g:a:1.0",
                null, sha256("archive"), null, "", List.of(), null);
        var changed = new CustomFormsState.Source(CustomFormsState.TYPE_MVN, false, "mvn://g:a:1.0",
                null, sha256("other"), null, "", List.of(), null);
        doAnswer(i -> {
            writeForm(i.getArgument(1), "custom-form", "maven");
            return null;
        }).when(zipService).unzip(eq(archive), any(Path.class), eq(false), any());

        assertTrue(load(manager(1024L * 1024), process(state(good)), "custom-form", "good"));
        assertEquals("maven", Files.readString(tempDir.resolve("good/form/custom-form.txt")));

        assertThrows(CustomFormSourceUnavailableException.class,
                () -> load(manager(1024L * 1024), process(state(changed)), "custom-form", "changed"));
    }

    @Test
    void servesOversizedSourcesWithoutRetainingThem() throws Exception {
        ProcessKey processKey = process(mainSource(COMMIT));
        Repository repository = repositoryWithForms("custom-form", "branding");
        when(repositoryManager.fetch(eq(projectId), any(RepositoryEntry.class), eq(false))).thenReturn(repository);

        assertTrue(load(manager(1L), processKey, "custom-form", "first"));
        assertTrue(load(manager(1L), processKey, "custom-form", "second"));

        assertEquals("branding", Files.readString(tempDir.resolve("second/form/custom-form.txt")));
        verify(repository, times(2)).export(any(Path.class));
        try (var entries = Files.list(tempDir.resolve("cache-root"))) {
            assertTrue(entries.allMatch(p -> p.getFileName().toString().equals(".locks")));
        }
    }

    private boolean load(CustomFormFilesManager manager, ProcessKey processKey, String form, String dir) throws Exception {
        Path wizard = Files.createDirectories(tempDir.resolve(dir));
        return manager.copyFormFiles(processKey, form, Files.createDirectories(wizard.resolve("form")), wizard);
    }

    private ProcessKey process(CustomFormsState.Source main) throws Exception {
        return process(state(main));
    }

    private ProcessKey process(CustomFormsState state) throws Exception {
        UUID id = UUID.randomUUID();
        ProcessKey processKey = new ProcessKey(id, OffsetDateTime.now().truncatedTo(ChronoUnit.MICROS));
        ProcessEntry entry = ImmutableProcessEntry.builder()
                .instanceId(id)
                .kind(ProcessKind.DEFAULT)
                .createdAt(OffsetDateTime.now().truncatedTo(ChronoUnit.MICROS))
                .status(ProcessStatus.RUNNING)
                .projectId(projectId)
                .repoId(repoId)
                .repoUrl(REPO_URL)
                .build();
        when(queueDao.get(processKey, Collections.emptySet())).thenReturn(entry);
        when(repositoryDao.get(projectId, repoId)).thenReturn(new RepositoryEntry("repo", REPO_URL));
        when(stateManager.get(eq(processKey), eq(Constants.Files.CUSTOM_FORMS), any())).thenAnswer(i -> {
            Function<InputStream, Optional<?>> reader = i.getArgument(2);
            return reader.apply(new ByteArrayInputStream(state.toBytes()));
        });
        runWithLock();
        return processKey;
    }

    private static CustomFormsState state(CustomFormsState.Source... sources) {
        return new CustomFormsState(1, List.of("custom-form"), List.of(), List.of(sources));
    }

    private static CustomFormsState.Source mainSource(String commit) {
        return new CustomFormsState.Source(CustomFormsState.TYPE_GIT, true, REPO_URL, commit,
                null, null, null, List.of(), null);
    }

    private static CustomFormsState.Source gitImport(String url, String revision, String dest, List<String> exclude) {
        return new CustomFormsState.Source(CustomFormsState.TYPE_GIT, false, url, revision,
                null, null, dest, exclude, null);
    }

    private static CustomFormsState.Source secureGitImport(String url, String revision) {
        return new CustomFormsState.Source(CustomFormsState.TYPE_GIT, false, url, revision,
                null, null, "", List.of(), new CustomFormsState.SecretRef("example", "git-secret"));
    }

    private static Import.GitDefinition importWithSecret(String url, String password) {
        return Import.GitDefinition.builder()
                .url(url)
                .version("main")
                .secret(Import.SecretDefinition.builder().org("example").name("git-secret").password(password).build())
                .build();
    }

    private CustomFormFilesManager manager(long cacheMaxSize) throws Exception {
        return new CustomFormFilesManager(
                new CustomFormConfiguration(tempDir.resolve("forms-root").toString(),
                        tempDir.resolve("cache-root").toString(), cacheMaxSize),
                queueDao, repositoryDao, repositoryManager, dependencyManager, zipService,
                organizationDao, secretManager, stateManager);
    }

    private Repository repositoryWithForms(String formName, String contents) throws Exception {
        Repository repository = mock(Repository.class);
        doAnswer(i -> {
            writeForm(i.getArgument(0), formName, contents);
            return null;
        }).when(repository).export(any(Path.class));
        doAnswer(i -> {
            writeForm(i.getArgument(0), formName, contents);
            return null;
        }).when(repository).export(any(Path.class), any());
        return repository;
    }

    private static void writeForm(Path destination, String formName, String contents) throws Exception {
        Path formDir = Files.createDirectories(destination.resolve("forms").resolve(formName));
        Files.writeString(formDir.resolve("custom-form.txt"), contents);
        Path sharedDir = Files.createDirectories(destination.resolve("forms/shared"));
        Files.writeString(sharedDir.resolve("shared.txt"), contents);
    }

    private void runWithLock() throws Exception {
        doAnswer(i -> ((Callable<?>) i.getArgument(1)).call())
                .when(repositoryManager).withLock(anyString(), any());
    }

    private static String sha256(String value) throws Exception {
        var digest = java.security.MessageDigest.getInstance("SHA-256");
        return java.util.HexFormat.of().formatHex(digest.digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
}
