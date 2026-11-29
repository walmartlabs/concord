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

import com.walmartlabs.concord.common.PathUtils;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

final class SourceFormCache {

    private static final int STRIPES = 64;
    private static final ReentrantLock[] LOCAL_LOCKS = new ReentrantLock[STRIPES + 1];

    static {
        for (int i = 0; i < LOCAL_LOCKS.length; i++) {
            LOCAL_LOCKS[i] = new ReentrantLock();
        }
    }

    private final Path root;
    private final long maxSize;

    SourceFormCache(Path root, long maxSize) {
        this.root = root;
        this.maxSize = maxSize;
    }

    interface Builder {
        boolean build(Path workspace, Path result) throws Exception;
    }

    interface Reader {
        boolean read(Path result) throws Exception;
    }

    boolean use(String key, Builder builder, Reader reader) throws Exception {
        int stripe = stripe(key);
        Files.createDirectories(root.resolve(".locks"));
        try (Lock ignored = lock(stripe, false)) {
            cleanAbandonedWork(stripe);
            Path entry = root.resolve(key);
            if (complete(entry)) {
                touch(entry);
                return reader.read(entry);
            }
            if (Files.exists(entry, LinkOption.NOFOLLOW_LINKS)) {
                delete(entry);
            }

            Path temp = Files.createTempDirectory(root, workPrefix(stripe));
            try {
                Path workspace = Files.createDirectory(temp.resolve("workspace"));
                Path result = Files.createDirectory(temp.resolve("result"));
                if (!builder.build(workspace, result)) {
                    return false;
                }
                long size = size(result);
                boolean admitted = false;
                try (Lock catalog = lock(STRIPES, false)) {
                    if (makeRoom(size, stripe)) {
                        Files.move(result, entry, StandardCopyOption.ATOMIC_MOVE);
                        touch(entry);
                        admitted = true;
                    }
                }
                return reader.read(admitted ? entry : result);
            } finally {
                PathUtils.deleteRecursively(temp);
            }
        }
    }

    private boolean makeRoom(long incoming, int currentStripe) throws IOException {
        if (incoming > maxSize) {
            return false;
        }
        List<Entry> entries = new ArrayList<>();
        long total = 0;
        try (var paths = Files.list(root)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                String name = path.getFileName().toString();
                if (!name.matches("[0-9a-f]{64}") || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                long entrySize = size(path);
                total = Math.addExact(total, entrySize);
                entries.add(new Entry(path, entrySize, Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS)));
            }
        }
        entries.sort(Comparator.comparing(Entry::modified).thenComparing(e -> e.path().toString()));
        for (Entry entry : entries) {
            if (total <= maxSize && incoming <= maxSize - total) {
                break;
            }
            int entryStripe = stripe(entry.path().getFileName().toString());
            if (entryStripe == currentStripe) {
                delete(entry.path());
                total -= entry.size();
            } else {
                try (Lock candidate = lock(entryStripe, true)) {
                    if (candidate != null) {
                        PathUtils.deleteRecursively(entry.path());
                        total -= entry.size();
                    }
                }
            }
        }
        return total <= maxSize && incoming <= maxSize - total;
    }

    private void cleanAbandonedWork(int stripe) throws IOException {
        try (var paths = Files.list(root)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                if (path.getFileName().toString().startsWith(workPrefix(stripe))) {
                    delete(path);
                }
            }
        }
    }

    private static String workPrefix(int stripe) {
        return "form-work-" + stripe + "-";
    }

    private static void delete(Path path) throws IOException {
        if (Files.isSymbolicLink(path)) {
            Files.delete(path);
        } else {
            PathUtils.deleteRecursively(path);
        }
    }

    private static boolean complete(Path entry) throws IOException {
        Path forms = entry.resolve("forms");
        if (!Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)
                || !Files.isDirectory(forms, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        try (var paths = Files.list(forms)) {
            return paths.findAny().isPresent();
        }
    }

    private static long size(Path root) throws IOException {
        long size = 0;
        try (var paths = Files.walk(root)) {
            for (Path path : (Iterable<Path>) paths::iterator) {
                if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    size = Math.addExact(size, Files.size(path));
                }
            }
        }
        return size;
    }

    private static void touch(Path entry) throws IOException {
        Files.setLastModifiedTime(entry, FileTime.fromMillis(System.currentTimeMillis()));
    }

    private static int stripe(String key) {
        return Integer.parseInt(key.substring(0, 2), 16) % STRIPES;
    }

    private Lock lock(int index, boolean tryOnly) throws IOException {
        ReentrantLock local = LOCAL_LOCKS[index];
        if (tryOnly) {
            if (!local.tryLock()) {
                return null;
            }
        } else {
            local.lock();
        }
        FileChannel channel = null;
        try {
            channel = FileChannel.open(root.resolve(".locks").resolve(Integer.toString(index)),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            FileLock fileLock = tryOnly ? channel.tryLock() : channel.lock();
            if (fileLock == null) {
                channel.close();
                local.unlock();
                return null;
            }
            return new Lock(local, channel, fileLock);
        } catch (IOException | RuntimeException e) {
            if (channel != null) {
                try {
                    channel.close();
                } catch (IOException closeError) {
                    e.addSuppressed(closeError);
                }
            }
            local.unlock();
            throw e;
        }
    }

    private record Entry(Path path, long size, FileTime modified) {
    }

    private record Lock(ReentrantLock local, FileChannel channel, FileLock fileLock) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            try {
                try {
                    fileLock.close();
                } finally {
                    channel.close();
                }
            } finally {
                local.unlock();
            }
        }
    }
}
