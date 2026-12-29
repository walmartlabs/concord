package com.walmartlabs.concord.server.process.state;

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

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProcessCheckpointManagerTest {

    private static final Set<String> IGNORED = Set.of(".concord/current_user");
    private static final Path ROOT = Path.of("/tmp/unzipped-checkpoint");

    @Test
    void ignoresIdentityFileByRelativePath() {
        assertTrue(ProcessCheckpointManager.isIgnoredRestorePath(ROOT, ROOT.resolve(".concord/current_user"), IGNORED));
    }

    @Test
    void ignoresNonNormalizedIdentityPath() {
        assertTrue(ProcessCheckpointManager.isIgnoredRestorePath(ROOT, ROOT.resolve("./.concord/./current_user"), IGNORED));
        assertTrue(ProcessCheckpointManager.isIgnoredRestorePath(ROOT, ROOT.resolve("foo/../.concord/current_user"), IGNORED));
    }

    @Test
    void doesNotIgnoreSameNameOutsideSystemDir() {
        assertFalse(ProcessCheckpointManager.isIgnoredRestorePath(ROOT, ROOT.resolve("current_user"), IGNORED));
        assertFalse(ProcessCheckpointManager.isIgnoredRestorePath(ROOT, ROOT.resolve("foo/.concord/current_user"), IGNORED));
    }

    @Test
    void doesNotIgnoreOtherFiles() {
        assertFalse(ProcessCheckpointManager.isIgnoredRestorePath(ROOT, ROOT.resolve(".concord/effective.concord.yml"), IGNORED));
        assertFalse(ProcessCheckpointManager.isIgnoredRestorePath(ROOT, ROOT.resolve("_main.json"), IGNORED));
    }
}
