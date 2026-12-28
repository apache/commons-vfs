/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.commons.vfs2.cache;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.apache.commons.vfs2.FileName;
import org.apache.commons.vfs2.FileObject;
import org.apache.commons.vfs2.FileSystem;
import org.apache.commons.vfs2.FileSystemException;
import org.apache.commons.vfs2.impl.DefaultFileSystemManager;
import org.apache.commons.vfs2.provider.ram.RamFileProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Tests access to per-file-system maps in {@link LRUFilesCache}.
 */
class LRUFilesCacheAccessTest {

    private final DefaultFileSystemManager manager = new DefaultFileSystemManager();

    @BeforeEach
    void setUp() throws FileSystemException {
        manager.addProvider("ram", new RamFileProvider());
        manager.init();
    }

    @AfterEach
    void tearDown() {
        manager.close();
    }

    @Test
    void testLookupUpdatesAccessOrder() throws FileSystemException {
        final LRUFilesCache cache = new LRUFilesCache(2);
        try (FileObject first = manager.resolveFile("ram:/first");
                FileObject second = manager.resolveFile("ram:/second");
                FileObject third = manager.resolveFile("ram:/third")) {
            final FileSystem fs = first.getFileSystem();
            cache.putFile(first);
            assertTrue(cache.putFileIfAbsent(second));
            assertSame(first, cache.getFile(fs, first.getName()));
            cache.putFile(third);
            assertNull(cache.getFile(fs, second.getName()));
            assertSame(first, cache.getFile(fs, first.getName()));
            assertFalse(cache.putFileIfAbsent(third));
            cache.clear(fs);
            assertNull(cache.getFile(fs, first.getName()));
            assertTrue(cache.putFileIfAbsent(first));
            assertSame(first, cache.getFile(fs, first.getName()));
        }
    }

    @Test
    void testMissDoesNotCreateFileSystemCache() throws FileSystemException {
        final LRUFilesCache cache = new LRUFilesCache() {
            @Override
            protected Map<FileName, FileObject> getOrCreateFilesystemCache(final FileSystem fileSystem) {
                throw new AssertionError("Only an insertion should create a file system cache");
            }
        };
        try (FileObject file = manager.resolveFile("ram:/missing")) {
            final FileSystem fs = file.getFileSystem();
            assertNull(cache.getFile(fs, file.getName()));
            cache.touchFile(file);
            cache.removeFile(fs, file.getName());
            cache.clear(fs);
        }
    }

    @Test
    void testSubclassSuppliedMap() throws FileSystemException {
        final Map<FileName, FileObject> files = new HashMap<>();
        final LRUFilesCache cache = new LRUFilesCache() {
            @Override
            protected Map<FileName, FileObject> getOrCreateFilesystemCache(final FileSystem fileSystem) {
                return files;
            }
        };
        try (FileObject file = manager.resolveFile("ram:/file")) {
            final FileSystem fs = file.getFileSystem();
            cache.putFile(file);
            assertSame(file, cache.getFile(fs, file.getName()));
            cache.removeFile(fs, file.getName());
            assertTrue(files.isEmpty());
            assertTrue(cache.putFileIfAbsent(file));
            assertSame(file, cache.getFile(fs, file.getName()));
            cache.clear(fs);
            assertTrue(files.isEmpty());
        }
    }
}
