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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SourceFormCacheTest {

    @TempDir
    Path root;

    @Test
    void enforcesExactBoundaryAndEvictsLeastRecentlyUsed() throws Exception {
        var cache = new SourceFormCache(root, 6);
        var builds = new AtomicInteger();
        assertTrue(use(cache, key(1), "aaa", builds));
        assertTrue(use(cache, key(2), "bbb", builds));
        Files.setLastModifiedTime(root.resolve(key(1)), FileTime.fromMillis(1));
        Files.setLastModifiedTime(root.resolve(key(2)), FileTime.fromMillis(2));
        assertTrue(use(cache, key(3), "ccc", builds));
        assertFalse(Files.exists(root.resolve(key(1))));
        assertTrue(Files.exists(root.resolve(key(2))));
        assertTrue(Files.exists(root.resolve(key(3))));
        assertEquals(3, builds.get());
    }

    @Test
    void servesOversizedResultWithoutEvictingOrRetainingIt() throws Exception {
        var cache = new SourceFormCache(root, 3);
        var builds = new AtomicInteger();
        assertTrue(use(cache, key(1), "aaa", builds));
        assertTrue(use(cache, key(2), "bbbb", builds));
        assertTrue(use(cache, key(2), "bbbb", builds));
        assertEquals(3, builds.get());
        assertTrue(Files.exists(root.resolve(key(1))));
        assertFalse(Files.exists(root.resolve(key(2))));
        assertNoWork();
    }

    @Test
    void cleansWorkOnFailureAndAfterInterruptedBuild() throws Exception {
        var cache = new SourceFormCache(root, 10);
        Files.createDirectory(root.resolve("form-work-1-abandoned"));
        Files.createSymbolicLink(root.resolve(key(1)), root.resolve("missing-target"));
        assertThrows(IOException.class, () -> cache.use(key(1), (workspace, result) -> {
            throw new IOException("export failed");
        }, result -> true));
        assertNoWork();
        assertTrue(use(cache, key(1), "ok", new AtomicInteger()));
    }

    @Test
    void cleansUncachedResultWhenReaderFails() throws Exception {
        var cache = new SourceFormCache(root, 0);
        assertThrows(IOException.class, () -> cache.use(key(1), (workspace, result) -> {
            write(result, "x");
            return true;
        }, result -> {
            throw new IOException("copy failed");
        }));
        assertNoWork();
        assertFalse(Files.exists(root.resolve(key(1))));
    }

    @Test
    void evictsEntriesOnSameStripeWithoutDeletingUnrelatedFiles() throws Exception {
        var cache = new SourceFormCache(root, 3);
        var builds = new AtomicInteger();
        var unrelated = Files.writeString(root.resolve("unrelated"), "keep");
        assertTrue(use(cache, key(1), "aaa", builds));
        assertTrue(use(cache, key(65), "bbb", builds));
        assertFalse(Files.exists(root.resolve(key(1))));
        assertEquals("keep", Files.readString(unrelated));
    }

    @Test
    void trimsExistingEntriesAfterLimitIsReduced() throws Exception {
        var builds = new AtomicInteger();
        var initial = new SourceFormCache(root, 6);
        assertTrue(use(initial, key(1), "aaa", builds));
        assertTrue(use(initial, key(2), "bbb", builds));
        var reduced = new SourceFormCache(root, 3);
        assertTrue(use(reduced, key(3), "ccc", builds));
        assertFalse(Files.exists(root.resolve(key(1))));
        assertFalse(Files.exists(root.resolve(key(2))));
        assertTrue(Files.exists(root.resolve(key(3))));
    }

    @Test
    void zeroLimitBypassesNonemptyEntries() throws Exception {
        var builds = new AtomicInteger();
        var cache = new SourceFormCache(root, 0);
        assertTrue(use(cache, key(1), "x", builds));
        assertTrue(use(cache, key(1), "x", builds));
        assertEquals(2, builds.get());
        assertFalse(Files.exists(root.resolve(key(1))));
        assertNoWork();
    }

    @Test
    void sharesBuildsAcrossManagersAndProtectsReadersFromEviction() throws Exception {
        var cache1 = new SourceFormCache(root, 3);
        var cache2 = new SourceFormCache(root, 3);
        var builds = new AtomicInteger();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> cache1.use(key(1), (workspace, result) -> {
                builds.incrementAndGet();
                write(result, "aaa");
                return true;
            }, result -> {
                entered.countDown();
                assertTrue(release.await(10, TimeUnit.SECONDS));
                assertEquals("aaa", Files.readString(result.resolve("forms/form/file")));
                return true;
            }));
            try {
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                assertTrue(use(cache2, key(2), "bbb", builds));
                assertFalse(Files.exists(root.resolve(key(2))));
                assertTrue(Files.exists(root.resolve(key(1))));
            } finally {
                release.countDown();
            }
            assertTrue(first.get(10, TimeUnit.SECONDS));
            assertTrue(use(cache2, key(1), "aaa", builds));
            assertEquals(2, builds.get());
        }
    }

    @Test
    void differentStripesBuildConcurrentlyAndSameStripeReusesResult() throws Exception {
        var cache1 = new SourceFormCache(root, 100);
        var cache2 = new SourceFormCache(root, 100);
        var entered = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var builds = new AtomicInteger();
        try (var executor = Executors.newFixedThreadPool(3)) {
            var first = executor.submit(() -> cache1.use(key(1), (workspace, result) -> {
                builds.incrementAndGet();
                entered.countDown();
                assertTrue(release.await(10, TimeUnit.SECONDS));
                write(result, "a");
                return true;
            }, result -> true));
            var second = executor.submit(() -> cache2.use(key(2), (workspace, result) -> {
                builds.incrementAndGet();
                entered.countDown();
                assertTrue(release.await(10, TimeUnit.SECONDS));
                write(result, "b");
                return true;
            }, result -> true));
            try {
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                var duplicate = executor.submit(() -> use(cache2, key(1), "a", builds));
                release.countDown();
                assertTrue(first.get(10, TimeUnit.SECONDS));
                assertTrue(second.get(10, TimeUnit.SECONDS));
                assertTrue(duplicate.get(10, TimeUnit.SECONDS));
                assertEquals(2, builds.get());
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void protectsReadersInAnotherJvm() throws Exception {
        var cache = new SourceFormCache(root, 3);
        var builds = new AtomicInteger();
        assertTrue(use(cache, key(1), "aaa", builds));
        var ready = root.resolveSibling(root.getFileName() + "-ready");
        var release = root.resolveSibling(root.getFileName() + "-release");
        var java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        var classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var process = new ProcessBuilder(java, "-cp", classpath, SourceFormCacheTest.class.getName(),
                root.toString(), ready.toString(), release.toString())
                .redirectErrorStream(true).start();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (!Files.exists(ready) && process.isAlive() && System.nanoTime() < deadline) {
                Thread.sleep(25);
            }
            assertTrue(Files.exists(ready), "child process failed to acquire the cache entry");
            assertTrue(use(cache, key(2), "bbb", builds));
            assertTrue(Files.exists(root.resolve(key(1))));
            assertFalse(Files.exists(root.resolve(key(2))));
        } finally {
            Files.writeString(release, "release");
            if (!process.waitFor(15, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor();
                fail("child process did not exit");
            }
        }
        assertEquals(0, process.exitValue(), new String(process.getInputStream().readAllBytes()));
        assertTrue(use(cache, key(2), "bbb", builds));
        assertFalse(Files.exists(root.resolve(key(1))));
        Files.deleteIfExists(ready);
        Files.deleteIfExists(release);
    }

    public static void main(String[] args) throws Exception {
        var cache = new SourceFormCache(Path.of(args[0]), 3);
        cache.use(key(1), (workspace, result) -> {
            throw new AssertionError("entry should already exist");
        }, result -> {
            Files.writeString(Path.of(args[1]), "ready");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (!Files.exists(Path.of(args[2])) && System.nanoTime() < deadline) {
                Thread.sleep(25);
            }
            if (!Files.exists(Path.of(args[2])) || !Files.readString(result.resolve("forms/form/file")).equals("aaa")) {
                throw new AssertionError("entry was removed while in use");
            }
            return true;
        });
    }

    private boolean use(SourceFormCache cache, String key, String content, AtomicInteger builds) throws Exception {
        return cache.use(key, (workspace, result) -> {
            builds.incrementAndGet();
            write(result, content);
            return true;
        }, result -> {
            assertEquals(content, Files.readString(result.resolve("forms/form/file")));
            return true;
        });
    }

    private static void write(Path result, String content) throws IOException {
        Files.createDirectories(result.resolve("forms/form"));
        Files.writeString(result.resolve("forms/form/file"), content);
    }

    private void assertNoWork() throws IOException {
        try (var paths = Files.list(root)) {
            assertTrue(paths.noneMatch(p -> p.getFileName().toString().startsWith("form-work-")));
        }
    }

    private static String key(int value) {
        return String.format("%02x", value) + "0".repeat(62);
    }
}
