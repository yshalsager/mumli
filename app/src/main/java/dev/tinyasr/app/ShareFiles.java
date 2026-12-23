package dev.tinyasr.app;

import android.content.Context;
import android.net.Uri;
import android.util.Log;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Independent, temporary share copies and durable, retryable document snapshots. */
public final class ShareFiles {
    private static final String TAG = "tinyasr";
    static final ExecutorService exports = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tinyasr-exports"); t.setDaemon(true); return t;
    });
    private static final Set<File> exporting = Collections.synchronizedSet(new HashSet<>());
    private static final long SHARE_TTL_MS = 24 * 60 * 60 * 1000L;

    private ShareFiles() {}

    private static File directory(File parent, String name) throws IOException {
        File dir = new File(parent, name);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create " + name);
        return dir;
    }

    private static File shareDirectory(Context context) throws IOException {
        File dir = directory(context.getCacheDir(), "shared-exports");
        File[] files = dir.listFiles();
        long cutoff = System.currentTimeMillis() - SHARE_TTL_MS;
        // shortcut: share URIs are temporary (24 hours); add saved-link management if durable links are needed.
        if (files != null) for (File file : files) {
            if (file.isFile() && file.lastModified() < cutoff) file.delete();
        }
        return dir;
    }

    /** Recordings are Ogg Opus; WAVs remain from before that change. */
    public static String audioMime(File recording) {
        return recording.getName().endsWith(".wav") ? "audio/wav" : "audio/ogg";
    }

    public static File newRecording(Context context, File source) throws Exception {
        File out = File.createTempFile("recording-", source.getName().substring(source.getName().lastIndexOf('.')), shareDirectory(context));
        try (InputStream in = new FileInputStream(source)) { ModelStore.copyBounded(in, out); }
        catch (Exception error) { out.delete(); throw error; }
        return out;
    }

    public static File newTranscript(Context context, String text) throws IOException {
        return writeText(shareDirectory(context), text);
    }

    public static File newSnapshot(Context context, String text) throws IOException {
        return writeText(directory(context.getFilesDir(), "export-snapshots"), text);
    }

    private static File writeText(File dir, String text) throws IOException {
        File out = File.createTempFile("transcript-", ".txt", dir);
        try (FileOutputStream os = new FileOutputStream(out)) {
            os.write(text.getBytes(StandardCharsets.UTF_8)); os.getFD().sync();
        } catch (IOException | RuntimeException error) { out.delete(); throw error; }
        return out;
    }

    public static File[] pendingSnapshots(Context context) {
        File[] files = new File(context.getFilesDir(), "export-snapshots").listFiles(
                f -> f.isFile() && f.getName().endsWith(".txt") && !exporting.contains(f));
        if (files == null) return new File[0];
        Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return files;
    }

    public static boolean discardSnapshot(Context context, File file) {
        try {
            File dir = new File(context.getFilesDir(), "export-snapshots").getCanonicalFile();
            return dir.equals(file.getCanonicalFile().getParentFile()) && !exporting.contains(file) && file.delete();
        } catch (IOException error) { return false; }
    }

    public interface ExportResult { void done(String error); }

    /** Slow document providers must not hold up recognition metadata or microphone startup. */
    public static void exportSnapshot(Context context, File snapshot, Uri destination, ExportResult result) {
        final Context app = context.getApplicationContext();
        if (!exporting.add(snapshot)) { result.done("this export is already running"); return; }
        exports.execute(() -> {
            String failure = null;
            try (InputStream in = new FileInputStream(snapshot);
                 OutputStream out = app.getContentResolver().openOutputStream(destination)) {
                if (out == null) throw new IOException("cannot open export destination");
                byte[] buffer = new byte[8192]; int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            } catch (Exception error) {
                Log.w(TAG, "document export failed; snapshot retained", error);
                failure = error.getMessage() == null ? "export failed" : error.getMessage();
            } finally { exporting.remove(snapshot); }
            if (failure == null) discardSnapshot(app, snapshot);
            result.done(failure);
        });
    }

    public static Uri shareUri(Context context, File file) {
        return androidx.core.content.FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", file);
    }
}
