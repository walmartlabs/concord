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
import com.walmartlabs.concord.dependencymanager.DependencyManager;
import com.walmartlabs.concord.imports.Import;
import com.walmartlabs.concord.imports.Imports;
import com.walmartlabs.concord.repository.FetchRequest;
import com.walmartlabs.concord.repository.Repository;
import com.walmartlabs.concord.sdk.Constants;
import com.walmartlabs.concord.sdk.Secret;
import com.walmartlabs.concord.server.cfg.CustomFormConfiguration;
import com.walmartlabs.concord.server.org.OrganizationDao;
import com.walmartlabs.concord.server.org.project.RepositoryDao;
import com.walmartlabs.concord.server.org.project.RepositoryEntry;
import com.walmartlabs.concord.server.org.secret.SecretManager;
import com.walmartlabs.concord.server.process.ProcessEntry;
import com.walmartlabs.concord.server.process.form.CustomFormsState;
import com.walmartlabs.concord.server.process.queue.ProcessQueueDao;
import com.walmartlabs.concord.server.process.state.ProcessStateManager;
import com.walmartlabs.concord.server.repository.RepositoryManager;
import com.walmartlabs.concord.server.sdk.ProcessKey;

import javax.inject.Inject;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Serves custom form files of processes whose forms are not stored in the process state.
 * <p/>
 * The files are rebuilt from the immutable source identities saved in the process state
 * ({@link CustomFormsState}), never from the current state of the project or its imports.
 * The reusable cache is looked up using only those identities, so a cache hit doesn't
 * touch the sources. If the sources can't be reached the form is not served, a different
 * version is never substituted.
 */
public class CustomFormFilesManager {

    private static final String FORMS_DIR = "forms";
    private static final String SHARED_DIR = "shared";
    private static final int MAX_PARENTS = 16;

    private final CustomFormConfiguration cfg;
    private final ProcessQueueDao queueDao;
    private final RepositoryDao repositoryDao;
    private final RepositoryManager repositoryManager;
    private final DependencyManager dependencyManager;
    private final ZipService zipService;
    private final OrganizationDao organizationDao;
    private final SecretManager secretManager;
    private final ProcessStateManager stateManager;

    @Inject
    public CustomFormFilesManager(CustomFormConfiguration cfg,
                                  ProcessQueueDao queueDao,
                                  RepositoryDao repositoryDao,
                                  RepositoryManager repositoryManager,
                                  DependencyManager dependencyManager,
                                  ZipService zipService,
                                  OrganizationDao organizationDao,
                                  SecretManager secretManager,
                                  ProcessStateManager stateManager) {
        this.cfg = cfg;
        this.queueDao = queueDao;
        this.repositoryDao = repositoryDao;
        this.repositoryManager = repositoryManager;
        this.dependencyManager = dependencyManager;
        this.zipService = zipService;
        this.organizationDao = organizationDao;
        this.secretManager = secretManager;
        this.stateManager = stateManager;
    }

    /**
     * Copies the form's files from the source cache.
     * <p>
     * Forms retained in the process state are not served from the cache, but their
     * {@code shared} files are still loaded from the pinned sources, unless those are in the process state too.
     *
     * @return {@code false} if the form's files are not managed by the cache (e.g. stored in the process state)
     * @throws CustomFormSourceUnavailableException if the form's sources are required but can't be reached
     */
    public boolean copyFormFiles(ProcessKey processKey, String formName, Path formDir, Path wizardDir) throws Exception {
        CustomFormsState state = stateManager.get(processKey, Constants.Files.CUSTOM_FORMS,
                in -> Optional.of(CustomFormsState.read(in))).orElse(null);
        if (state == null || !state.hasForm(formName) || state.sources().isEmpty()) {
            return false;
        }

        if (state.isRetained(formName)) {
            if (state.hasForm(SHARED_DIR) && !state.isRetained(SHARED_DIR)) {
                useCache(processKey, state, cache -> copySharedFiles(cache, wizardDir));
            }
            return false;
        }

        boolean copied = useCache(processKey, state, cache -> copyFormFiles(cache, formName, formDir, wizardDir));
        if (!copied) {
            throw new CustomFormSourceUnavailableException("Custom form '" + formName
                    + "' was not found in the sources the process was started with");
        }
        return true;
    }

    private boolean useCache(ProcessKey processKey, CustomFormsState state, SourceFormCache.Reader reader) throws Exception {
        List<CustomFormsState.Source> sources = state.sources();
        SourceFormCache cache = new SourceFormCache(cfg.getCacheDir(), cfg.getCacheMaxSize());
        return cache.use(sha256(cacheIdentity(sources)), (workspace, result) -> {
            for (CustomFormsState.Source source : sources) {
                export(processKey, source, workspace);
            }
            Path forms = Files.createDirectory(result.resolve(FORMS_DIR));
            collectFormDirectories(workspace, forms);
            return hasEntries(forms);
        }, reader);
    }

    private boolean copyFormFiles(Path cache, String formName, Path formDir, Path wizardDir) throws IOException {
        Path formsRoot = cache.resolve(FORMS_DIR);
        Path source = formsRoot.resolve(formName).normalize();
        if (!formsRoot.equals(source.getParent())) {
            throw new IllegalArgumentException("Invalid custom form name: " + formName);
        }
        if (!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }

        copyDirectory(source, formDir);
        copySharedFiles(cache, wizardDir);
        return true;
    }

    private static boolean copySharedFiles(Path cache, Path wizardDir) throws IOException {
        Path sharedSource = cache.resolve(FORMS_DIR).resolve(SHARED_DIR);
        if (Files.isDirectory(sharedSource, LinkOption.NOFOLLOW_LINKS)) {
            copyDirectory(sharedSource, wizardDir.resolve(SHARED_DIR));
        }
        return true;
    }

    private static String cacheIdentity(List<CustomFormsState.Source> sources) {
        // the order of the sources is significant: later sources override the earlier ones
        List<String> identities = new ArrayList<>();
        for (int i = 0; i < sources.size(); i++) {
            CustomFormsState.Source s = sources.get(i);
            boolean mvn = CustomFormsState.TYPE_MVN.equals(s.type());
            identities.add(sourceIdentity("ordered-source", List.of(
                    Integer.toString(i),
                    sourceIdentity(s.type() + (s.main() ? ":main" : ":import"), List.of(
                            mvn ? normalizeMavenUrl(s.url()) : normalizeRepositoryUrl(s.url()),
                            optional(s.revision()).toLowerCase(Locale.ROOT),
                            optional(s.digest()),
                            normalizePath(s.path()),
                            normalizePath(s.dest()),
                            normalizeExcludes(s.exclude()))))));
        }
        return String.join("", identities);
    }

    private void export(ProcessKey processKey, CustomFormsState.Source source, Path destination) throws Exception {
        try {
            if (CustomFormsState.TYPE_MVN.equals(source.type())) {
                exportMaven(processKey, source, destination);
            } else if (source.main()) {
                exportMainGit(processKey, source, destination);
            } else {
                exportGitImport(processKey, source, destination);
            }
        } catch (CustomFormSourceUnavailableException e) {
            throw e;
        } catch (Exception e) {
            throw new CustomFormSourceUnavailableException("Source '" + source.url() + "' is not available: "
                    + e.getMessage(), e);
        }
    }

    private void exportMainGit(ProcessKey processKey, CustomFormsState.Source source, Path destination) {
        ProcessEntry process = mainProcess(processKey);
        RepositoryEntry entry = mainRepository(process, source);
        RepositoryEntry pinned = new RepositoryEntry(entry, null, source.revision());
        repositoryManager.withLock(pinned.getUrl(), () -> {
            repositoryManager.fetch(process.projectId(), pinned, false).export(destination);
            return null;
        });
    }

    private void exportMaven(ProcessKey processKey, CustomFormsState.Source source, Path destination) throws IOException {
        String url = source.main() ? source.url() + ":" + source.revision() : source.url();
        Path archive = resolveMavenArtifact(url);
        if (!optional(source.digest()).equals(sha256File(archive))) {
            throw new CustomFormSourceUnavailableException("Maven artifact '" + url
                    + "' no longer matches the one the process was started with");
        }

        Path target = normalizePath(source.dest()).isEmpty()
                ? destination
                : destination.resolve(normalizePath(source.dest()));
        if (source.main()) {
            ProcessEntry process = mainProcess(processKey);
            RepositoryEntry pinned = new RepositoryEntry(mainRepository(process, source), null, source.revision());
            repositoryManager.fetch(process.projectId(), pinned, false).export(destination);
        } else {
            zipService.unzip(archive, target, false, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void exportGitImport(ProcessKey processKey, CustomFormsState.Source source, Path destination) {
        String path = normalizePath(source.path());
        String dest = normalizePath(source.dest());
        Secret secret = resolveSecret(processKey, source.secret());
        repositoryManager.withLock(source.url(), () -> {
            Repository repository = repositoryManager.fetch(source.url(), null, source.revision(),
                    emptyToNull(path), secret, false);
            Path target = dest.isEmpty() ? destination : destination.resolve(dest);
            repository.export(target, source.exclude());
            return null;
        });
    }

    private ProcessEntry mainProcess(ProcessKey processKey) {
        ProcessEntry process = queueDao.get(processKey, Collections.emptySet());
        if (process != null && process.repoUrl() == null && process.parentInstanceId() != null) {
            ProcessKey parentKey = queueDao.getKey(process.parentInstanceId());
            ProcessEntry parent = parentKey == null ? null : queueDao.get(parentKey, Collections.emptySet());
            if (parent != null) {
                process = parent;
            }
        }
        if (process == null || process.projectId() == null || process.repoId() == null) {
            throw new CustomFormSourceUnavailableException("The process' repository is not available");
        }
        return process;
    }

    private RepositoryEntry mainRepository(ProcessEntry process, CustomFormsState.Source source) {
        RepositoryEntry entry = repositoryDao.get(process.projectId(), process.repoId());
        if (entry == null) {
            throw new CustomFormSourceUnavailableException("The process' repository no longer exists");
        }
        if (!normalizeRepositoryUrlOrMaven(entry.getUrl()).equals(normalizeRepositoryUrlOrMaven(source.url()))
                || !normalizePath(entry.getPath()).equals(normalizePath(source.path()))) {
            throw new CustomFormSourceUnavailableException("The process' repository '" + source.url()
                    + "' is no longer configured the way the process was started");
        }
        return entry;
    }

    private static String normalizeRepositoryUrlOrMaven(String url) {
        return optional(url).startsWith("mvn://") ? normalizeMavenUrl(url) : normalizeRepositoryUrl(url);
    }

    private Path resolveMavenArtifact(String url) throws IOException {
        try {
            return dependencyManager.resolveSingle(new URI(url)).getPath();
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Invalid Maven import URL: " + url, e);
        }
    }

    private static String normalizeMavenUrl(String url) {
        return optional(url).trim();
    }

    /**
     * Looks up the Secret reference. A password-protected Secret needs the password from
     * the import definition, which is only available in the process' (or its parents') imports.
     */
    private Secret resolveSecret(ProcessKey processKey, CustomFormsState.SecretRef ref) {
        if (ref == null) {
            return null;
        }

        UUID orgId = organizationDao.getId(ref.org());
        if (orgId == null) {
            throw new IllegalStateException("Organization not found for import secret: "
                    + optional(ref.org()) + "/" + ref.name());
        }

        SecretManager.DecryptedSecret decrypted = secretManager.getSecret(
                null, orgId, ref.name(), findSecretPassword(processKey, ref), null);
        if (decrypted == null) {
            throw new IllegalStateException("Secret not found for repository import: "
                    + optional(ref.org()) + "/" + ref.name());
        }
        return decrypted.getSecret();
    }

    private String findSecretPassword(ProcessKey processKey, CustomFormsState.SecretRef ref) {
        ProcessKey key = processKey;
        for (int i = 0; i < MAX_PARENTS && key != null; i++) {
            Imports imports = queueDao.getImports(key);
            if (imports != null) {
                for (Import item : imports.items()) {
                    if (item instanceof Import.GitDefinition git
                            && git.secret() != null
                            && optional(git.secret().org()).equals(optional(ref.org()))
                            && optional(git.secret().name()).equals(optional(ref.name()))
                            && git.secret().password() != null) {
                        return git.secret().password();
                    }
                }
            }

            ProcessEntry process = queueDao.get(key, Collections.emptySet());
            key = process == null || process.parentInstanceId() == null ? null
                    : queueDao.getKey(process.parentInstanceId());
        }
        return null;
    }

    private static boolean hasEntries(Path dir) throws IOException {
        try (var entries = Files.list(dir)) {
            return entries.findAny().isPresent();
        }
    }

    private static void collectFormDirectories(Path workspace, Path forms) throws IOException {
        try (var paths = Files.walk(workspace)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                        || !FORMS_DIR.equals(path.getFileName().toString())) {
                    continue;
                }

                try (var entries = Files.list(path)) {
                    for (Path entry : (Iterable<Path>) entries::iterator) {
                        Path target = forms.resolve(entry.getFileName().toString());
                        if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
                            copyDirectory(entry, target);
                        } else if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                            Files.copy(entry, target, StandardCopyOption.REPLACE_EXISTING);
                        }
                    }
                }
            }
        }
    }

    private static void copyDirectory(Path source, Path target) throws IOException {
        try (var paths = Files.walk(source)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                Path destination = target.resolve(source.relativize(path).toString());
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(destination);
                } else if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(destination.getParent());
                    Files.copy(path, destination, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static String sha256File(Path file) throws IOException {
        MessageDigest digest = newSha256();
        try (InputStream in = new DigestInputStream(Files.newInputStream(file), digest)) {
            in.transferTo(java.io.OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String optional(String value) {
        return value == null ? "" : value;
    }

    private static String normalizeRepositoryUrl(String value) {
        String result = optional(value).trim();
        URI uri = URI.create(result);
        if (uri.getScheme() != null && uri.getHost() != null) {
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            if (("http".equals(scheme) && port == 80)
                    || ("https".equals(scheme) && port == 443)) {
                port = -1;
            }
            String portPart = port < 0 ? "" : ":" + port;
            result = scheme + "://" + host + portPart + optional(uri.getRawPath());
        }
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        if (result.endsWith(".git")) {
            result = result.substring(0, result.length() - 4);
        }
        return result;
    }

    private static String normalizePath(String value) {
        String result = optional(value).trim().replace('\\', '/');
        if (result.isEmpty()) {
            return "";
        }
        return Path.of(result).normalize().toString().replace('\\', '/');
    }

    private static String normalizeExcludes(List<String> excludes) {
        return normalizeExcludeList(excludes).stream()
                .map(CustomFormFilesManager::part)
                .collect(Collectors.joining());
    }

    private static List<String> normalizeExcludeList(List<String> excludes) {
        return excludes.stream()
                .map(CustomFormFilesManager::normalizePath)
                .distinct()
                .sorted()
                .toList();
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }

    private static String sourceIdentity(String type, List<String> values) {
        StringBuilder result = new StringBuilder(part(type)).append(part(Integer.toString(values.size())));
        values.forEach(value -> result.append(part(value)));
        return result.toString();
    }

    private static String part(String value) {
        return value.length() + ":" + value;
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

}
