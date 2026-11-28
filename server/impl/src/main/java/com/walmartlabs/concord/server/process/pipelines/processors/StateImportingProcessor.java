package com.walmartlabs.concord.server.process.pipelines.processors;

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
import com.walmartlabs.concord.server.sdk.metrics.WithTimer;

import javax.inject.Inject;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.ListIterator;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import static com.walmartlabs.concord.server.process.pipelines.processors.RepositoryProcessor.REPOSITORY_INFO_KEY;

/**
 * Stores the workspace in the process state.
 * <p/>
 * Files that can be recreated from a repository or an import are skipped. Custom form files
 * are skipped only when every file of the form comes from an unmodified, immutably identified
 * source (a Git commit or a released Maven artifact); such forms are loaded lazily and the
 * identities are saved in the {@code _custom_forms.json} item. All other forms are stored
 * in the process state as is.
 */
public class StateImportingProcessor implements PayloadProcessor {

    private static final Path FORMS_PATH = Path.of(Constants.Files.JOB_FORMS_DIR_NAME);
    private static final String CUSTOM_FORMS = Constants.Files.CUSTOM_FORMS;

    private final ProcessStateManager stateManager;
    private final DependencyManager dependencyManager;

    @Inject
    public StateImportingProcessor(ProcessStateManager stateManager, DependencyManager dependencyManager) {
        this.stateManager = stateManager;
        this.dependencyManager = dependencyManager;
    }

    @Override
    @WithTimer
    public Payload process(Chain chain, Payload payload) {
        ProcessKey processKey = payload.getProcessKey();
        Path workspace = payload.getHeader(Payload.WORKSPACE_DIR);
        List<Snapshot> snapshots = payload.getHeader(Payload.REPOSITORY_SNAPSHOT);

        // the item is never imported from the workspace: it is user-controlled when a process is started
        // and is only trusted when it comes from the process' own (resume) or its parent's (fork) state
        CustomFormsState previous = readPrevious(payload, processKey, workspace);

        FormScan scan = hasCustomFormSources(payload)
                ? scan(workspace, snapshots, sources(payload, snapshots))
                : FormScan.EMPTY;

        stateManager.replacePath(processKey, workspace,
                (p, attrs) -> filter(p, attrs, snapshots, workspace, scan));

        CustomFormsState current = merge(previous, scan);
        if (current != null) {
            stateManager.replace(processKey, CUSTOM_FORMS, current.toBytes());
        }

        return chain.process(payload);
    }

    private CustomFormsState readPrevious(Payload payload, ProcessKey processKey, Path workspace) {
        Optional<CustomFormsState> own = readState(processKey);
        if (own.isPresent()) {
            return own.get();
        }

        var parentId = payload.getHeader(Payload.PARENT_INSTANCE_ID);
        if (parentId != null && Files.exists(workspace.resolve(CUSTOM_FORMS))) {
            return readState(PartialProcessKey.from(parentId)).orElse(null);
        }
        return null;
    }

    private Optional<CustomFormsState> readState(PartialProcessKey key) {
        return stateManager.get(key, CUSTOM_FORMS, in -> Optional.of(CustomFormsState.read(in)));
    }

    private static CustomFormsState merge(CustomFormsState previous, FormScan scan) {
        if (previous == null && scan.names().isEmpty()) {
            return null;
        }

        Set<String> forms = new TreeSet<>();
        Set<String> retained = new TreeSet<>();
        List<CustomFormsState.Source> sources = new ArrayList<>();
        if (previous != null) {
            forms.addAll(previous.forms());
            retained.addAll(previous.retainedForms());
            sources.addAll(previous.sources());
        }

        forms.addAll(scan.names());
        retained.addAll(scan.retained());
        if (scan.hasLazyForms()) {
            sources.addAll(scan.sources());
        }
        return new CustomFormsState(CustomFormsState.CURRENT_VERSION, List.copyOf(forms), List.copyOf(retained), sources);
    }

    private boolean hasCustomFormSources(Payload payload) {
        if (payload.getHeader(Payload.REPOSITORY) != null) {
            return true;
        }

        Imports imports = payload.getHeader(Payload.IMPORTS);
        return imports != null && imports.items().stream().anyMatch(item ->
                item instanceof Import.GitDefinition || item instanceof Import.MvnDefinition);
    }

    /**
     * Resolves a source identity for each of the snapshots (the main repository's snapshot goes first,
     * followed by one snapshot per import). {@code null} means the source can't be reliably reloaded.
     */
    private List<CustomFormsState.Source> sources(Payload payload, List<Snapshot> snapshots) {
        List<CustomFormsState.Source> result = new ArrayList<>();
        if (snapshots == null) {
            return result;
        }
        for (int i = 0; i < snapshots.size(); i++) {
            result.add(null);
        }

        Repository repository = payload.getHeader(Payload.REPOSITORY);
        int offset = 0;
        if (repository != null && !snapshots.isEmpty()) {
            result.set(0, mainSource(payload, repository));
            offset = 1;
        }

        Imports imports = payload.getHeader(Payload.IMPORTS);
        List<Import> items = imports == null ? List.of() : imports.items();
        if (offset + items.size() != snapshots.size()) {
            return result;
        }

        for (int i = 0; i < items.size(); i++) {
            result.set(offset + i, importSource(items.get(i), snapshots.get(offset + i)));
        }
        return result;
    }

    private CustomFormsState.Source mainSource(Payload payload, Repository repository) {
        RepositoryProcessor.RepositoryInfo info = payload.getHeader(REPOSITORY_INFO_KEY);
        if (info == null || info.getUrl() == null) {
            return null;
        }

        String path = info.getPath();
        if (info.getUrl().startsWith("mvn://")) {
            String version = info.getCommitId() != null ? info.getCommitId() : info.getBranch();
            String digest = mavenDigest(info.getUrl() + ":" + version, version);
            return digest == null ? null : new CustomFormsState.Source(CustomFormsState.TYPE_MVN, true,
                    info.getUrl(), version, digest, path, null, List.of(), null);
        }

        FetchResult result = repository.fetchResult();
        if (result == null || result.head() == null) {
            return null;
        }
        return new CustomFormsState.Source(CustomFormsState.TYPE_GIT, true,
                info.getUrl(), result.head(), null, path, null, List.of(), null);
    }

    private CustomFormsState.Source importSource(Import item, Snapshot snapshot) {
        if (item instanceof Import.GitDefinition git && snapshot instanceof ResolvedGitSnapshot resolved) {
            var secret = git.secret() == null ? null
                    : new CustomFormsState.SecretRef(git.secret().org(), git.secret().name());
            return new CustomFormsState.Source(CustomFormsState.TYPE_GIT, false,
                    git.url(), resolved.revision(), null, git.path(), git.dest(),
                    git.exclude() == null ? List.of() : git.exclude(), secret);
        }

        if (item instanceof Import.MvnDefinition mvn) {
            String digest = mavenDigest(mvn.url(), mvn.url());
            return digest == null ? null : new CustomFormsState.Source(CustomFormsState.TYPE_MVN, false,
                    mvn.url(), null, digest, null, mvn.dest(), List.of(), null);
        }

        // directory imports are mutable, they are always stored in the process state
        return null;
    }

    /**
     * Returns the SHA-256 of the artifact or {@code null} if it is a snapshot or can't be resolved.
     */
    private String mavenDigest(String url, String version) {
        if (version == null || version.toUpperCase(Locale.ROOT).endsWith("-SNAPSHOT")) {
            return null;
        }

        try {
            Path artifact = dependencyManager.resolveSingle(new URI(url)).getPath();
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new DigestInputStream(Files.newInputStream(artifact), digest)) {
                in.transferTo(java.io.OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | java.net.URISyntaxException | NoSuchAlgorithmException e) {
            return null;
        }
    }

    private FormScan scan(Path workspace, List<Snapshot> snapshots, List<CustomFormsState.Source> sourceRefs) {
        Set<String> names = new TreeSet<>();
        Set<String> retained = new TreeSet<>();
        try (var paths = Files.walk(workspace)) {
            for (Path p : (Iterable<Path>) paths::iterator) {
                if (!Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }

                String name = formName(workspace.relativize(p));
                if (name == null) {
                    continue;
                }

                names.add(name);
                if (!isReloadable(p, snapshots, sourceRefs)) {
                    retained.add(name);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Error while detecting custom form names in " + workspace, e);
        }

        List<CustomFormsState.Source> sources = sourceRefs.stream().filter(s -> s != null).toList();
        return new FormScan(names, retained, sources);
    }

    private static boolean isReloadable(Path p, List<Snapshot> snapshots, List<CustomFormsState.Source> sourceRefs) {
        if (snapshots == null) {
            return false;
        }

        BasicFileAttributes attrs;
        try {
            attrs = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException e) {
            return false;
        }

        // the last snapshot containing the file is the one that produced its current content
        for (int i = snapshots.size() - 1; i >= 0; i--) {
            Snapshot s = snapshots.get(i);
            if (s.contains(p)) {
                return sourceRefs.get(i) != null && !s.isModified(p, attrs);
            }
        }
        return false;
    }

    /**
     * Return {@code true} for each {@code p} that must be included into the process state.
     */
    private boolean filter(Path p, BasicFileAttributes attrs, List<Snapshot> snapshots, Path workDir, FormScan scan) {
        Path resolved = p;
        if (!p.isAbsolute()) {
            resolved = workDir.resolve(p).normalize();
        }

        if (workDir.resolve(CUSTOM_FORMS).equals(resolved)) {
            return false;
        }

        // we never store symlinks in the DB
        if (!Files.isRegularFile(resolved, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }

        String formName = formName(workDir.relativize(resolved));
        if (formName != null && scan.names().contains(formName)) {
            return scan.retained().contains(formName);
        }

        if (snapshots != null) {
            ListIterator<Snapshot> it = snapshots.listIterator(snapshots.size());
            while (it.hasPrevious()) {
                Snapshot s = it.previous();
                if (s.contains(p)) {
                    return s.isModified(p, attrs);
                }
            }
        }

        return true;
    }

    /**
     * Returns the name of the custom form the file belongs to, i.e. the directory
     * right below the first {@code forms} directory in the path.
     */
    private static String formName(Path relative) {
        int count = relative.getNameCount();
        for (int i = 0; i < count - 2; i++) {
            if (FORMS_PATH.equals(relative.getName(i))) {
                return relative.getName(i + 1).toString();
            }
        }
        return null;
    }

    private record FormScan(Set<String> names, Set<String> retained, List<CustomFormsState.Source> sources) {

        static final FormScan EMPTY = new FormScan(Set.of(), Set.of(), List.of());

        boolean hasLazyForms() {
            return retained.size() < names.size();
        }
    }
}
