package dev.tinyasr.app;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.core.app.NotificationChannelCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import androidx.core.util.Consumer;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Keeps a recording going with the screen off or the app in the background, as
 * a microphone foreground service with an ongoing notification. It owns the one
 * recorder, so a recording outlives screen rotations; the visible screen only
 * shows its state. Start and stop run in order on one worker thread.
 */
public final class RecordingService extends Service {
    interface Listener {
        void onRecordingStarted(String error);
        void onRecordingStopped(File audio, String error, boolean transcribe);
    }

    private static final String ACTION_STOP = "dev.tinyasr.app.action.STOP_RECORDING";
    private static final String EXTRA_TITLE = "title";
    private static final String CHANNEL = "recording";
    private static final int NOTIFICATION = 1;
    private static final OpusRecorder recorder = new OpusRecorder();
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());

    // Main-thread state.
    private static Listener listener;
    private static Consumer<Listener> pending; // the last result no screen was there to receive
    private static RecordingService running;
    /** A recording was requested and has not finished stopping. */
    static boolean active;
    static boolean stopping;

    static boolean isRecording() { return recorder.isRecording(); }

    /** Sends each microphone chunk to sink too (null to stop); used for live captions while the screen is on. */
    static void tap(MicCapture.Sink sink) { recorder.tap = sink; }

    static File dir(Context context) { return new File(context.getFilesDir(), "recordings"); }

    /** The visible screen receives results; one that arrived while none was visible is delivered now. */
    static void attach(Listener screen) {
        listener = screen;
        Consumer<Listener> result = pending;
        pending = null;
        if (result != null) result.accept(screen);
    }

    static void detach(Listener screen) {
        if (listener == screen) listener = null;
    }

    /** Call while the app is on screen: Android only lets a visible app start using the microphone. */
    static void start(Context context, int bitrate, String title) {
        if (active) return;
        Context app = context.getApplicationContext();
        active = true;
        ContextCompat.startForegroundService(app, new Intent(app, RecordingService.class).putExtra(EXTRA_TITLE, title));
        worker.execute(() -> {
            String error = null;
            try {
                File dir = dir(app);
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create recording directory");
                recorder.start(File.createTempFile("recording-", ".ogg", dir), bitrate,
                        failure -> main.post(() -> stop(app, false, FileTask.messageOf(failure))));
            } catch (Exception failure) { error = FileTask.messageOf(failure); }
            String failure = error;
            main.post(() -> {
                if (failure != null) finish();
                deliver(screen -> screen.onRecordingStarted(failure));
            });
        });
    }

    /** Ends the recording; the audio stays in Saved recordings. reason, if set, is reported as the error. */
    static void stop(Context context, boolean transcribe, String reason) {
        if (!active || stopping) return;
        stopping = true;
        worker.execute(() -> {
            File file = null; String error = reason;
            try { file = recorder.stop(); }
            catch (Exception failure) { error = FileTask.messageOf(failure); }
            File audio = file; String failure = error;
            main.post(() -> {
                stopping = false;
                finish();
                deliver(screen -> screen.onRecordingStopped(audio, failure, transcribe));
            });
        });
    }

    private static void deliver(Consumer<Listener> result) {
        if (listener != null) result.accept(listener); else pending = result;
    }

    private static void finish() {
        active = false;
        if (running != null) {
            ServiceCompat.stopForeground(running, ServiceCompat.STOP_FOREGROUND_REMOVE);
            running.stopSelf();
            running = null;
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stop(this, false, null);
            return START_NOT_STICKY;
        }
        // Android requires startForeground() for every startForegroundService(), even if Stop already won.
        try {
            Notification notice = notification(intent == null ? null : intent.getStringExtra(EXTRA_TITLE));
            if (Build.VERSION.SDK_INT >= 30) startForeground(NOTIFICATION, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            else startForeground(NOTIFICATION, notice);
        } catch (RuntimeException refused) {
            stopSelf();
            stop(this, false, FileTask.messageOf(refused));
            return START_NOT_STICKY;
        }
        running = this;
        if (!active) finish(); // the recording ended before Android started this service
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        if (running == this) running = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private Notification notification(String title) {
        NotificationManagerCompat.from(this).createNotificationChannel(new NotificationChannelCompat.Builder(CHANNEL,
                NotificationManagerCompat.IMPORTANCE_LOW).setName(getString(R.string.recording_channel)).build());
        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent open = PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE);
        PendingIntent end = PendingIntent.getService(this, 1, new Intent(this, RecordingService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentTitle(title == null ? getString(R.string.recording) : title)
                .setContentText(getString(R.string.recording_notice))
                .setUsesChronometer(true).setShowWhen(true).setWhen(System.currentTimeMillis())
                .setOngoing(true).setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setContentIntent(open)
                .addAction(R.drawable.ic_stop, getString(R.string.stop_recording), end)
                .build();
    }
}
