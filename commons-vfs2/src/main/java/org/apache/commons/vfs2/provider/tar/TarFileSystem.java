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

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.zip.GZIPInputStream;

import org.apache.commons.compress.archivers.ArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.apache.commons.vfs2.Capability;
import org.apache.commons.vfs2.FileName;
import org.apache.commons.vfs2.FileNotFoundException;
import org.apache.commons.vfs2.FileObject;
import org.apache.commons.vfs2.FileSystemException;
import org.apache.commons.vfs2.FileSystemOptions;
import org.apache.commons.vfs2.Selectors;
import org.apache.commons.vfs2.VfsLog;
import org.apache.commons.vfs2.provider.AbstractFileName;
import org.apache.commons.vfs2.provider.AbstractFileSystem;
import org.apache.commons.vfs2.provider.UriParser;
import org.apache.commons.vfs2.provider.bzip2.Bzip2FileObject;

/**
 * A read-only file system for Tar files.
 */
public class TarFileSystem extends AbstractFileSystem {
    private static final Log LOG = LogFactory.getLog(TarFileSystem.class);

    private static final char[] ENC = {'!'};

    private final File file;

    private TarArchiveInputStream tarFile;

    /**
     * Cache doesn't need to be synchronized since it is read-only.
     */
    private final Map<FileName, FileObject> cache = new HashMap<>();

    /**
     * Constructs a new instance.
     *
     * @param rootName The root file name of this file system.
     * @param parentLayer The parent layer of this file system.
     * @param fileSystemOptions Options to build this file system.
     * @throws FileSystemException if a file system error occurs.
     */
    protected TarFileSystem(final AbstractFileName rootName, final FileObject parentLayer,
        final FileSystemOptions fileSystemOptions) throws FileSystemException {
        super(rootName, parentLayer, fileSystemOptions);

        // Make a local copy of the file
        file = parentLayer.getFileSystem().replicateFile(parentLayer, Selectors.SELECT_SELF);

        // Open the Tar file
        if (!file.exists()) {
            // Don't need to do anything
            tarFile = null;
        }

        // tarFile = createTarFile(this.file);
    }

    /**
     * Returns the capabilities of this file system.
     */
    @Override
    protected void addCapabilities(final Collection<Capability> caps) {
        caps.addAll(TarFileProvider.capabilities);
    }

    /**
     * Creates a file object.
     */
    @Override
    protected FileObject createFile(final AbstractFileName name) throws FileSystemException {
        // This is only called for files which do not exist in the Tar file
        return new TarFileObject(name, null, this, false);
    }

    private static void closeOnFailure(final InputStream stream, final Throwable failure) {
        if (stream != null) {
            try {
                stream.close();
            } catch (final IOException | RuntimeException | Error closeException) {
                if (closeException != failure) {
                    failure.addSuppressed(closeException);
                }
            }
        }
    }

    /**
     * Creates a new TarArchiveInputStream.
     *
     * @param file The file.
     * @return A new TarArchiveInputStream.
     * @throws FileSystemException if a file system error occurs.
     */
    protected TarArchiveInputStream createTarFile(final File file) throws FileSystemException {
        InputStream streamToClose = null;
        try {
            final InputStream inputStream = openInputStream(file);
            streamToClose = inputStream;
            final InputStream tarInputStream;
            if ("tgz".equalsIgnoreCase(getRootName().getScheme())) {
                tarInputStream = new GZIPInputStream(inputStream);
            } else if ("tbz2".equalsIgnoreCase(getRootName().getScheme())) {
                tarInputStream = Bzip2FileObject.wrapInputStream(file.getAbsolutePath(), inputStream);
            } else {
                tarInputStream = inputStream;
            }
            streamToClose = tarInputStream;
            return new TarArchiveInputStream(tarInputStream);
        } catch (final IOException ioe) {
            closeOnFailure(streamToClose, ioe);
            throw new FileSystemException("vfs.provider.tar/open-tar-file.error", file, ioe);
        } catch (final RuntimeException | Error e) {
            closeOnFailure(streamToClose, e);
            throw e;
        }
    }

    /**
     * Opens the underlying file input stream for {@link #createTarFile(File)}.
     *
     * @param file The file to open.
     * @return A new input stream for the file.
     * @throws IOException if an I/O error occurs.
     */
    InputStream openInputStream(final File file) throws IOException {
        return Files.newInputStream(file.toPath());
    }

    /**
     * Creates a new TarFileObject.
     *
     * @param fileName The file name.
     * @param entry The archive entry.
     * @return A new TarFileObject.
     */
    protected TarFileObject createTarFileObject(final AbstractFileName fileName, final TarArchiveEntry entry) {
        return new TarFileObject(fileName, entry, this, true);
    }

    @Override
    protected void doCloseCommunicationLink() {
        // Release the tar file
        try {
            if (tarFile != null) {
                tarFile.close();
                tarFile = null;
            }
        } catch (final IOException e) {
            // getLogger().warn("vfs.provider.tar/close-tar-file.error :" + file, e);
            VfsLog.warn(getLogger(), LOG, "vfs.provider.tar/close-tar-file.error :" + file, e);
        }
    }

    /**
     * Returns a cached file.
     */
    @Override
    protected FileObject getFileFromCache(final FileName name) {
        return cache.get(name);
    }

    /**
     * Returns the input stream for the given entry.
     *
     * @param entry The entry to seek.
     * @return The input stream for the given entry.
     * @throws FileSystemException If an I/O error occurs.
     */
    public InputStream getInputStream(final TarArchiveEntry entry) throws FileSystemException {
        Objects.requireNonNull(entry, "entry");
        resetTarFile();
        try {
            ArchiveEntry next;
            while ((next = tarFile.getNextEntry()) != null) {
                if (next.equals(entry)) {
                    return tarFile;
                }
            }
            throw new FileNotFoundException(entry.toString());
        } catch (final IOException e) {
            throw new FileSystemException(e);
        }
    }

    /**
     * Gets the TarArchiveInputStream.
     *
     * @return The TarArchiveInputStream.
     * @throws FileSystemException if a file system error occurs.
     */
    protected TarArchiveInputStream getTarFile() throws FileSystemException {
        if (tarFile == null && file.exists()) {
            recreateTarFile();
        }
        return tarFile;
    }

    @Override
    public void init() throws FileSystemException {
        super.init();

        // Build the index
        try {
            TarArchiveEntry entry;
            while ((entry = getTarFile().getNextTarEntry()) != null) {
                final AbstractFileName name = (AbstractFileName) getFileSystemManager().resolveName(getRootName(),
                    UriParser.encode(entry.getName(), ENC));

                // Create the file
                TarFileObject fileObj;
                if (entry.isDirectory() && getFileFromCache(name) != null) {
                    fileObj = (TarFileObject) getFileFromCache(name);
                    fileObj.setTarEntry(entry);
                    continue;
                }

                fileObj = createTarFileObject(name, entry);
                putFileToCache(fileObj);

                // Make sure all ancestors exist
                // TODO - create these on demand
                TarFileObject parent = null;
                for (AbstractFileName parentName = (AbstractFileName) name
                    .getParent(); parentName != null; fileObj = parent, parentName = (AbstractFileName) parentName
                        .getParent()) {
                    // Locate the parent
                    parent = (TarFileObject) getFileFromCache(parentName);
                    if (parent == null) {
                        parent = createTarFileObject(parentName, null);
                        putFileToCache(parent);
                    }

                    // Attach child to parent
                    parent.attachChild(fileObj.getName());
                }
            }
        } catch (final IOException e) {
            throw new FileSystemException(e);
        } finally {
            closeCommunicationLink();
        }
    }

    /**
     * Adds a file object to the cache.
     */
    @Override
    protected void putFileToCache(final FileObject file) {
        cache.put(file.getName(), file);
    }

    /**
     * will be called after all file-objects closed their streams. protected void notifyAllStreamsClosed() {
     * closeCommunicationLink(); }
     */
    private void recreateTarFile() throws FileSystemException {
        if (tarFile != null) {
            try {
                tarFile.close();
            } catch (final IOException e) {
                throw new FileSystemException("vfs.provider.tar/close-tar-file.error", file, e);
            }
            tarFile = null;
        }
        tarFile = createTarFile(file);
    }

    /**
     * remove a cached file.
     */
    @Override
    protected void removeFileFromCache(final FileName name) {
        cache.remove(name);
    }

    /**
     * Resets the tar file.
     *
     * @throws FileSystemException if a file system error occurs.
     */
    protected void resetTarFile() throws FileSystemException {
        // Reading specific entries requires skipping through the tar file from the beginning
        // Not especially elegant, but we don't have the ability to seek to specific positions
        // with an input stream.
        if (file.exists()) {
            recreateTarFile();
        }
    }
}
