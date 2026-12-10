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
package org.apache.commons.vfs2.provider.tar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.vfs2.FileObject;
import org.apache.commons.vfs2.FileSystemException;
import org.apache.commons.vfs2.FileSystemOptions;
import org.apache.commons.vfs2.FileType;
import org.apache.commons.vfs2.impl.StandardFileSystemManager;
import org.apache.commons.vfs2.provider.AbstractFileName;
import org.apache.commons.vfs2.provider.LayeredFileName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests that {@link TarFileSystem#createTarFile(File)} closes the underlying input stream
 * when compressed wrapper construction fails.
 */
public class TarFileSystemCloseTest {

    private static final class TrackingInputStream extends ByteArrayInputStream {

        private final AtomicBoolean closed = new AtomicBoolean();
        private final IOException closeException;

        TrackingInputStream(final byte[] buf, final IOException closeException) {
            super(buf);
            this.closeException = closeException;
        }

        @Override
        public void close() throws IOException {
            closed.set(true);
            super.close();
            if (closeException != null) {
                throw closeException;
            }
        }

        boolean isClosed() {
            return closed.get();
        }
    }

    private static TarFileSystem createTarFileSystem(final String scheme, final FileObject parentLayer,
        final InputStream inputStream) throws FileSystemException {
        final AbstractFileName rootName = new LayeredFileName(scheme, parentLayer.getName(), "/", FileType.FOLDER);
        return new TarFileSystem(rootName, parentLayer, new FileSystemOptions()) {
            @Override
            InputStream openInputStream(final File file) {
                return inputStream;
            }
        };
    }

    @Test
    void testInvalidTbz2ClosesInputStream(@TempDir final Path tempDir) throws Exception {
        final Path badFile = tempDir.resolve("corrupt.tbz2");
        final byte[] content = "not a bzip2 stream".getBytes(StandardCharsets.UTF_8);
        Files.write(badFile, content);
        final TrackingInputStream trackingStream = new TrackingInputStream(content, null);

        try (StandardFileSystemManager manager = new StandardFileSystemManager()) {
            manager.init();
            try (FileObject parentLayer = manager.toFileObject(badFile.toFile())) {
                final TarFileSystem fs = createTarFileSystem("tbz2", parentLayer, trackingStream);
                assertThrows(FileSystemException.class, () -> fs.createTarFile(badFile.toFile()));
                assertTrue(trackingStream.isClosed(), "Underlying stream should be closed after BZip2 header failure");
            }
        }
    }

    @Test
    void testInvalidTgzClosesInputStream(@TempDir final Path tempDir) throws Exception {
        final Path badFile = tempDir.resolve("corrupt.tgz");
        final byte[] content = "not a gzip stream".getBytes(StandardCharsets.UTF_8);
        Files.write(badFile, content);
        final TrackingInputStream trackingStream = new TrackingInputStream(content, null);

        try (StandardFileSystemManager manager = new StandardFileSystemManager()) {
            manager.init();
            try (FileObject parentLayer = manager.toFileObject(badFile.toFile())) {
                final TarFileSystem fs = createTarFileSystem("tgz", parentLayer, trackingStream);
                assertThrows(FileSystemException.class, () -> fs.createTarFile(badFile.toFile()));
                assertTrue(trackingStream.isClosed(), "Underlying stream should be closed after GZIP header failure");
            }
        }
    }

    @Test
    void testInvalidTgzPreservesPrimaryExceptionWhenCloseFails(@TempDir final Path tempDir) throws Exception {
        final Path badFile = tempDir.resolve("corrupt-close.tgz");
        final byte[] content = "not a gzip stream".getBytes(StandardCharsets.UTF_8);
        Files.write(badFile, content);
        final IOException closeFailure = new IOException("close failed");
        final TrackingInputStream trackingStream = new TrackingInputStream(content, closeFailure);

        try (StandardFileSystemManager manager = new StandardFileSystemManager()) {
            manager.init();
            try (FileObject parentLayer = manager.toFileObject(badFile.toFile())) {
                final TarFileSystem fs = createTarFileSystem("tgz", parentLayer, trackingStream);
                final FileSystemException ex = assertThrows(FileSystemException.class,
                    () -> fs.createTarFile(badFile.toFile()));
                assertTrue(trackingStream.isClosed());
                assertNotNull(ex.getCause());
                assertEquals(1, ex.getCause().getSuppressed().length);
                assertSame(closeFailure, ex.getCause().getSuppressed()[0]);
            }
        }
    }

    @Test
    void testValidTarKeepsInputStreamOpenUntilClosed(@TempDir final Path tempDir) throws Exception {
        final Path tarFile = tempDir.resolve("empty.tar");
        final byte[] content = new byte[1024];
        Files.write(tarFile, content);
        final TrackingInputStream trackingStream = new TrackingInputStream(content, null);

        try (StandardFileSystemManager manager = new StandardFileSystemManager()) {
            manager.init();
            try (FileObject parentLayer = manager.toFileObject(tarFile.toFile())) {
                final TarFileSystem fs = createTarFileSystem("tar", parentLayer, trackingStream);
                try (TarArchiveInputStream tarInputStream = fs.createTarFile(tarFile.toFile())) {
                    assertNotNull(tarInputStream);
                    assertFalse(trackingStream.isClosed(), "Underlying stream should remain open while TAR stream is active");
                }
                assertTrue(trackingStream.isClosed(), "Underlying stream should close when TAR stream is closed");
            }
        }
    }
}
