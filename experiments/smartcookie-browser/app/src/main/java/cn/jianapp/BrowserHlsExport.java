// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicBoolean;

/** Package bridge to the same local-only inspection and validated remux used by JianApp. */
public final class BrowserHlsExport {
    private BrowserHlsExport() {}

    public static synchronized void save(File playlist, File target, AtomicBoolean cancelled) throws Exception {
        File segments = playlist.getParentFile().getCanonicalFile();
        File staging = new File(segments.getParentFile(), "export");
        LocalHls.Source source = new LocalHls.Source() {
            private File local(String path) throws IOException {
                File file = new File(segments, path).getCanonicalFile();
                if (!segments.equals(file.getParentFile()) || !file.isFile()) throw new IOException("Invalid segment");
                return file;
            }
            public InputStream open(String path) throws IOException { return new FileInputStream(local(path)); }
            public long size(String path) throws IOException { return local(path).length(); }
        };
        LocalHls.Plan plan = LocalHls.inspect(source, playlist.getName(), cancelled);
        if (!plan.keys.isEmpty()) throw new IOException("Encrypted playlist");
        if (staging.exists()) HlsConverter.clean(staging);
        if (!staging.mkdir()) throw new IOException("Cannot stage conversion");
        try {
            HlsConverter.convert(source, plan, staging, cancelled, (message, percent) -> {});
            LocalHls.check(cancelled);
            Files.move(new File(staging, "output.mp4").toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (LinkageError e) {
            throw new IOException("Video engine unavailable", e);
        } finally {
            HlsConverter.clean(staging);
        }
    }
}
