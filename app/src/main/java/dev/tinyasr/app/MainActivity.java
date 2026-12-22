package dev.tinyasr.app;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

import androidx.core.app.ActivityCompat;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class MainActivity extends androidx.activity.ComponentActivity {

    private static final String TAG = "tinyasr";

    private static final int REQ_PICK = 1001;
    private static final int REQ_MIC = 1002;
    private static final int REQ_MIC_LIVE = 1005;
    private static final int REQ_IMPORT = 1003;
    private static final int REQ_SAVE = 1004;
    private static final int REQ_MIC_SETUP = 1006;

    /** "Auto": let the engine pick among the pack's languages. */
    private static final String AUTO_CODE = "auto";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService capture = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final WavRecorder recorder = new WavRecorder();
    private final MicCapture mic = new MicCapture();
    private final List<File> packFiles = new ArrayList<>();

    private Dropdown packView;
    private Dropdown langView;
    private Button pickView;
    private com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton recView;
    private com.google.android.material.button.MaterialButton liveView;
    private Button importView;
    private Button saveView;
    private Button shareView;
    private Button copyView;
    private android.view.Menu menu;
    private View modelsEmpty;
    private Button enableView;
    private ProgressBar progress;
    private TextView statusView, percentView;
    private TextView outView;
    private TextView partialView;
    private TextView metaView;

    private volatile boolean live;
    private volatile boolean liveStopping;
    private volatile long liveSession, liveGeneration;
    private final StringBuilder liveCommitted = new StringBuilder();
    private final AtomicInteger liveQueued = new AtomicInteger();

    private Prefs prefs;
    private SharedPreferences.OnSharedPreferenceChangeListener resultObserver, modelObserver;
    private boolean captureInterrupted, pendingLiveStart, pendingSaveDisposable;
    private boolean busy, requestedBusy;
    private boolean sharePending;
    private long liveWatch;
    // UI projections; the ViewModel owns file I/O, native work and completion.
    private FileTask files;
    private Transcriber.Cancellation fileJob, shownFile;
    private volatile boolean visible;
    private volatile boolean recordPending, recordStopping;
    private boolean languagesReady, vadReady, catalogReady, languageLoading;
    private long engineOwner, shownLiveVersion;
    private File pendingAudio, languagePack;
    private int languageRequest, micAction;
    private String restorePack, restoreLanguage, pendingSave, pendingAudioSave;

    private final androidx.activity.result.ActivityResultLauncher<Intent> pickResult = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
            result -> handleDocumentResult(REQ_PICK, result.getResultCode(), result.getData()));
    private final androidx.activity.result.ActivityResultLauncher<Intent> importResult = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
            result -> handleDocumentResult(REQ_IMPORT, result.getResultCode(), result.getData()));
    private final androidx.activity.result.ActivityResultLauncher<Intent> saveResult = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
            result -> handleDocumentResult(REQ_SAVE, result.getResultCode(), result.getData()));
    private final androidx.activity.result.ActivityResultLauncher<String> saveAudio = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.CreateDocument("audio/wav"), uri -> {
                String source = pendingAudioSave; pendingAudioSave = null;
                if (uri != null && source != null) saveRecording(new File(source), uri);
            });
    private final androidx.activity.result.ActivityResultLauncher<String> micPermission = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.RequestPermission(), granted -> {
                if (!visible) return;
                if (!granted) {
                    fail(getString(R.string.mic_denied));
                    if (!shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO)) {
                        new MaterialAlertDialogBuilder(this).setMessage(R.string.voice_permission)
                                .setNegativeButton(android.R.string.cancel, null)
                                .setPositiveButton(R.string.voice_setup, (d, w) -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", getPackageName(), null)))).show();
                    }
                    return;
                }
                if (micAction == REQ_MIC) startRecording();
                else if (micAction == REQ_MIC_LIVE) { pendingLiveStart = true; resumePendingWork(); }
                else openVoiceSettings();
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        com.google.android.material.color.DynamicColors.applyToActivityIfAvailable(this);
        engineOwner = Engine.get().attachActivity();
        setContentView(R.layout.activity_main);

        prefs = new Prefs(this);
        files = new androidx.lifecycle.ViewModelProvider(this).get(FileTask.class);
        fileChanged();
        if (savedInstanceState != null) {
            restorePack = savedInstanceState.getString("selected_pack");
            restoreLanguage = savedInstanceState.getString("selected_language");
            pendingSave = savedInstanceState.getString("pending_save");
            pendingAudioSave = savedInstanceState.getString("pending_audio_save");
            pendingSaveDisposable = savedInstanceState.getBoolean("pending_save_disposable", false);
            micAction = savedInstanceState.getInt("mic_action", REQ_MIC_SETUP);
            if (savedInstanceState.getBoolean("capture_interrupted")) toast(R.string.capture_interrupted);
        }
        androidx.activity.EdgeToEdge.enable(this);
        // Bars draw over the app bar and content; only the inset areas are padded.
        View appBar = findViewById(R.id.appBar), scroll = findViewById(R.id.scroll);
        final int fab = (int) (96 * getResources().getDisplayMetrics().density);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (view, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()
                    | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            appBar.setPadding(bars.left, bars.top, bars.right, 0);
            scroll.setPadding(bars.left, 0, bars.right, bars.bottom);
            ((android.view.ViewGroup.MarginLayoutParams) recView.getLayoutParams()).bottomMargin = bars.bottom + fab / 6;
            recView.requestLayout();
            return androidx.core.view.WindowInsetsCompat.CONSUMED;
        });
        androidx.core.view.ViewCompat.requestApplyInsets(findViewById(R.id.root));

        packView = new Dropdown(ActivityCompat.requireViewById(this, R.id.packLayout), ActivityCompat.requireViewById(this, R.id.pack), position -> {
            if (position >= 0 && position < packFiles.size()) showLanguagesFor(packFiles.get(position));
        });
        langView = new Dropdown(ActivityCompat.requireViewById(this, R.id.langLayout), ActivityCompat.requireViewById(this, R.id.lang), position -> {
            File pack = selectedPack();
            if (!languageLoading && languagesReady && pack != null) prefs.setChoice(pack, selectedLang());
        });
        modelsEmpty = ActivityCompat.requireViewById(this, R.id.modelsEmpty);
        pickView = ActivityCompat.requireViewById(this, R.id.pick);
        recView = ActivityCompat.requireViewById(this, R.id.rec);
        liveView = ActivityCompat.requireViewById(this, R.id.live);
        importView = ActivityCompat.requireViewById(this, R.id.importBtn);
        saveView = ActivityCompat.requireViewById(this, R.id.saveBtn);
        shareView = ActivityCompat.requireViewById(this, R.id.shareBtn);
        copyView = ActivityCompat.requireViewById(this, R.id.copy);
        enableView = ActivityCompat.requireViewById(this, R.id.enableBtn);
        progress = ActivityCompat.requireViewById(this, R.id.prog);
        progress.setSaveEnabled(false); // The retained task, not stale hierarchy state, owns progress.
        statusView = ActivityCompat.requireViewById(this, R.id.status);
        percentView = ActivityCompat.requireViewById(this, R.id.filePercent);
        for (int id : new int[]{R.id.modelsHeading, R.id.transcribeHeading, R.id.transcriptHeading}) {
            androidx.core.view.ViewCompat.setAccessibilityHeading(findViewById(id), true);
        }
        outView = ActivityCompat.requireViewById(this, R.id.out);
        partialView = ActivityCompat.requireViewById(this, R.id.partial);
        metaView = ActivityCompat.requireViewById(this, R.id.meta);
        outView.setSaveEnabled(false);
        partialView.setSaveEnabled(false);

        if (prefs.lastText().isEmpty()) {
            outView.setText(getString(R.string.empty_state));
        } else {
            outView.setText(prefs.lastText());
        }
        metaView.setText(prefs.lastMeta());

        pickView.setOnClickListener(v -> pickAudio());
        recView.setOnClickListener(v -> toggleRecording());
        liveView.setOnClickListener(v -> toggleLive());
        importView.setOnClickListener(v -> importModels());
        saveView.setOnClickListener(v -> saveText());
        shareView.setOnClickListener(v -> shareText());
        copyView.setOnClickListener(v -> copyResult());
        enableView.setOnClickListener(v -> enableModels());
        findViewById(R.id.voiceSetup).setOnClickListener(v -> openVoiceSettings());
        View banner = findViewById(R.id.voiceBanner);
        banner.setVisibility(prefs.voiceBannerDismissed() ? View.GONE : View.VISIBLE);
        findViewById(R.id.voiceDismiss).setOnClickListener(v -> { prefs.dismissVoiceBanner(); banner.setVisibility(View.GONE); });
        com.google.android.material.appbar.MaterialToolbar toolbar = findViewById(R.id.toolbar);
        menu = toolbar.getMenu();
        toolbar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.menuRecordings) savedRecordings();
            else if (id == R.id.menuExports) pendingExports();
            else if (id == R.id.menuVoice) openVoiceSettings();
            else if (id == R.id.menuStt) openSttSettings();
            else if (id == R.id.menuLog) copyLog();
            else if (id == R.id.menuRemove) confirmRemoveModels();
            else if (id == R.id.menuAbout) new MaterialAlertDialogBuilder(this).setTitle(R.string.how_it_works)
                    .setMessage(getText(R.string.about_text)).setPositiveButton(R.string.close, null).show();
            else return false;
            return true;
        });

        if (prefs.safeMode()) {
            setStatus(R.string.safe_mode_status);
            enableView.setVisibility(View.VISIBLE);
        } else if (prefs.lastCrash() != null) {
            setStatus(getString(R.string.crashed_before, prefs.lastCrash()));
        }

        updateButtons();
        final Context app = getApplicationContext();
        ModelStore.submit(app, () -> {
            try {
                NativeWatch.awaitReady();
                ModelStore.installBundled(app);
            } catch (Throwable t) {
                Log.e(TAG, "bundled model install failed", t);
            }
        });
        if (savedInstanceState == null) handleShareIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShareIntent(intent);
    }

    // --- model management ----------------------------------------------------

    /** UI thread: rebuild the pack list. Never touches the engine. */
    private void refreshModels() {
        if (isDestroyed() || io.isShutdown()) return;
        catalogReady = false;
        updateButtons();
        final File selected = selectedPack();
        final String wanted = selected != null ? selected.getAbsolutePath() : restorePack;
        io.execute(() -> {
            List<File> packs = ModelStore.packs(this);
            boolean vad = ModelStore.hasVad(this);
            String description = ModelStore.describe(this);
            List<String> labels = new ArrayList<>();
            for (File f : packs) labels.add(f.getName() + "  (" + String.format(Locale.US, "%.1f MB", f.length() / 1048576.0) + ")");
            ui.post(() -> {
                if (isDestroyed()) return;
                catalogReady = true; vadReady = vad; languagesReady = false;
                packFiles.clear(); packFiles.addAll(packs);
                packView.setItems(labels);
                int index = 0;
                for (int i = 0; i < packs.size(); i++) if (packs.get(i).getAbsolutePath().equals(wanted)) index = i;
                if (!packs.isEmpty()) { packView.setSelection(index); showLanguagesFor(packs.get(index)); }
                else { languagePack = null; languageLoading = false; langView.setItems(new ArrayList<>()); }
                modelsEmpty.setVisibility(packs.isEmpty() ? View.VISIBLE : View.GONE);
                if (!files.busy() && !files.finished && !files.drainingLive && files.drainedText == null) setStatus(prefs.safeMode() ? getString(R.string.safe_mode_status)
                        : prefs.hasUnsavedResult() ? getString(R.string.result_unsaved) : !vad ? getString(R.string.status_no_vad) : packs.isEmpty() ? getString(R.string.status_no_packs) : description);
                updateButtons(); resumePendingWork();
            });
        });
    }

    /**
     * Language list from the pack's small header, without loading its weights.
     * A fixed language comes first and is the default: with several languages the
     * engine runs a pass in each and readily settles on "en".
     */
    private void showLanguagesFor(File pack) {
        if (pack == null) {
            return;
        }
        if (io.isShutdown() || isDestroyed()) return;
        final int request = ++languageRequest;
        languageLoading = true; languagesReady = false; updateButtons();
        io.execute(() -> {
            List<String> codes = new ArrayList<>();
            try { codes.addAll(ModelCatalog.read(pack).languages); }
            catch (IOException error) { Log.w(TAG, "cannot read model languages", error); }
            String saved = restorePack != null && restorePack.equals(pack.getAbsolutePath()) && restoreLanguage != null
                    ? restoreLanguage : prefs.choiceFor(pack);
            codes.add(0, getString(R.string.auto_detect));
            ui.post(() -> {
                if (isDestroyed() || request != languageRequest) return;
                langView.setItems(codes);
                langView.setSelection(languageIndex(codes, saved));
                restorePack = null; restoreLanguage = null; languagePack = pack;
                languageLoading = false; languagesReady = codes.size() > 1;
                updateButtons(); resumePendingWork();
            });
        });
    }

    static int languageIndex(List<String> codes, String saved) {
        for (int i = 0; i < codes.size(); i++)
            if ((i == 0 ? AUTO_CODE : codes.get(i)).equalsIgnoreCase(saved)) return i;
        return codes.size() > 1 ? 1 : 0;
    }

    private void confirmRemoveModels() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.remove_models)
                .setMessage(R.string.remove_models_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.remove, (d, w) -> {
                    setBusy(true, getString(R.string.remove_models));
                    Engine.get().unload(null);
                    final Context app = getApplicationContext();
                    ModelStore.submit(app, () -> {
                        ModelStore.clear(app); new Prefs(app).clearCrashState();
                        ui.post(() -> { if (!isDestroyed()) { setBusy(false, null); toast(R.string.models_removed); } });
                    });
                })
                .show();
    }

    private void enableModels() {
        prefs.clearCrashState();
        enableView.setVisibility(View.GONE);
        setStatus(R.string.models_enabled);
        updateButtons();
    }

    private void importModels() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        importResult.launch(intent);
    }

    private void savedRecordings() {
        if (busy || recorder.isRecording() || live || liveStopping) return;
        File[] files = new File(getFilesDir(), "recordings").listFiles(f -> f.isFile() && f.getName().endsWith(".wav"));
        if (files == null || files.length == 0) {
            toast(R.string.no_saved_recordings);
            return;
        }
        java.util.Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        String[] names = new String[files.length];
        java.text.DateFormat date = java.text.DateFormat.getDateTimeInstance();
        for (int i = 0; i < files.length; i++) names[i] = date.format(new java.util.Date(files[i].lastModified()))
                + " · " + (files[i].length() / 1024) + " KB";
        Sheet.show(this, getString(R.string.saved_recordings), names, index -> {
            File file = files[index];
            Sheet.show(this, names[index], new String[]{getString(R.string.retry_transcription), getString(R.string.save_audio),
                    getString(R.string.share_audio), getString(R.string.remove)}, action -> {
                if (action == 0) transcribe(file);
                else if (action == 1) {
                    pendingAudioSave = file.getAbsolutePath();
                    saveAudio.launch(new java.text.SimpleDateFormat("'mumli-'yyyy-MM-dd-HHmm'.wav'", java.util.Locale.US)
                            .format(new java.util.Date(file.lastModified())));
                }
                else if (action == 2) shareRecording(file);
                else new MaterialAlertDialogBuilder(this)
                        .setMessage(R.string.delete_recording).setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.remove, (confirm, which) -> {
                            if (!file.delete()) fail("could not remove recording");
                        }).show();
            });
        });
    }

    /** Copies a kept recording to a file the user picked; the private copy stays. */
    private void saveRecording(File source, Uri destination) {
        setBusy(true, getString(R.string.save_audio));
        io.execute(() -> {
            String failure = null;
            try {
                WavRecorder.recover(source);
                try (java.io.InputStream in = new java.io.FileInputStream(source);
                     java.io.OutputStream out = getContentResolver().openOutputStream(destination)) {
                    if (out == null) throw new java.io.IOException("cannot open the chosen file");
                    byte[] buffer = new byte[65536]; int count;
                    while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                }
            } catch (Exception error) { failure = messageOf(error); }
            String error = failure;
            ui.post(() -> {
                if (isDestroyed()) return;
                setBusy(false, null);
                if (error != null) fail(error); else toast(R.string.saved);
            });
        });
    }

    private void shareRecording(File source) {
        setBusy(true, getString(R.string.share_audio));
        io.execute(() -> {
            try {
                WavRecorder.recover(source);
                File copy = ShareFiles.newRecording(this, source);
                ui.post(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    setBusy(false, null);
                    Uri uri = ShareFiles.shareUri(this, copy);
                    Intent share = new Intent(Intent.ACTION_SEND).setType("audio/wav")
                            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    share.setClipData(ClipData.newRawUri("recording", uri));
                    startActivity(Intent.createChooser(share, getString(R.string.share_audio)));
                });
            } catch (Exception error) {
                ui.post(() -> { if (!isDestroyed()) fail(messageOf(error)); });
            }
        });
    }

    // --- audio in ------------------------------------------------------------

    private void pickAudio() {
        if (busy || recorder.isRecording() || live || liveStopping) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("audio/*");
        pickResult.launch(intent);
    }

    private void toggleRecording() {
        if (recorder.isRecording() || recordPending) { stopRecording(true, null); return; }
        if (busy || live || liveStopping) return;
        if (!hasMic(this)) { requestMic(REQ_MIC); return; }
        startRecording();
    }

    private void requestMic(int action) {
        micAction = action;
        micPermission.launch(android.Manifest.permission.RECORD_AUDIO);
    }

    private void openVoiceSettings() {
        if (!hasMic(this)) { requestMic(REQ_MIC_SETUP); return; }
        startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
    }

    private void startRecording() {
        if (!visible || busy || sharePending || fileJob != null || live || liveStopping || recordPending || recorder.isRecording()) return;
        recordPending = true;
        setBusy(true, getString(R.string.live_starting));
        capture.execute(() -> {
            String failure = null;
            try {
                if (visible && !recordStopping) {
                    File dir = new File(getFilesDir(), "recordings");
                    if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot create recording directory");
                    recorder.start(File.createTempFile("recording-", ".wav", dir),
                            error -> ui.post(() -> stopRecording(false, messageOf(error))));
                }
            } catch (Exception error) { failure = messageOf(error); }
            final String error = failure;
            ui.post(() -> {
                if (isDestroyed() || recordStopping) return;
                recordPending = false;
                if (error != null) { fail(error); return; }
                if (!recorder.isRecording()) { setBusy(false, null); return; }
                files.consume();
                outView.setText(""); partialView.setText(""); metaView.setText("");
                setBusy(false, getString(R.string.recording));
            });
        });
    }

    private void stopRecording(boolean transcribe, String reason) {
        if (recordStopping || (!recordPending && !recorder.isRecording())) return;
        recordStopping = true;
        setBusy(true, getString(R.string.capture_stopping));
        capture.execute(() -> {
            File file = null; String failure = reason;
            try { file = recorder.stop(); }
            catch (Exception error) { failure = messageOf(error); }
            final File wav = file; final String error = failure;
            ui.post(() -> {
                recordPending = false; recordStopping = false;
                if (isDestroyed()) return;
                setBusy(false, null);
                if (error != null) fail(error + " — audio kept in Saved recordings");
                else if (transcribe && visible && wav != null && wav.length() > 44) transcribe(wav);
                else setStatus(R.string.recording_retained);
            });
        });
    }

    // --- live streaming ------------------------------------------------------

    private void toggleLive() {
        if (live) {
            stopLive();
            return;
        }
        if (!hasMic(this)) {
            requestMic(REQ_MIC_LIVE);
            return;
        }
        startLive();
    }

    private void startLive() {
        if (!visible || busy || sharePending || fileJob != null || isFinishing() || isDestroyed() || recorder.isRecording() || live || liveStopping) return;
        final File pack = selectedPack();
        if (pack == null || prefs.safeMode()) {
            fail(getString(prefs.safeMode() ? R.string.err_safe_mode : R.string.err_no_pack));
            return;
        }
        files.consume();
        final long generation = ++liveGeneration;
        outView.setText("");
        partialView.setText("");
        liveCommitted.setLength(0);
        live = true;
        setBusy(true, getString(R.string.live_starting));
        final String wanted = selectedLang();
        Engine.get().submit(pack.getAbsolutePath(), h -> {
            liveWatch = NativeWatch.begin("Live session " + pack.getName());
            final String langs = ModelCatalog.recognizeLangs(wanted, h.langs());
            prefs.setChoice(pack, wanted);
            TinyAsr.nativePinFast();
            liveSession = TinyAsr.nativeSessionNew(h.models(), langs,
                    AUTO_CODE.equals(wanted) ? null : wanted, 0);
            if (liveSession == 0) {
                throw new IllegalStateException(getString(R.string.err_session));
            }
            Engine.get().retainLive();
            ui.post(() -> {
                if (generation != liveGeneration || !live || liveStopping || !visible) return;
                setStatus(getString(R.string.live_running,
                        AUTO_CODE.equals(wanted) ? getString(R.string.live_detecting) : wanted));
                outView.setText(liveCommitted.length() == 0
                        ? getString(R.string.empty_state) : liveCommitted.toString());
                if (liveCommitted.length() == 0) {
                    setStatus(R.string.live_silent);
                }
                capture.execute(() -> {
                    if (generation != liveGeneration || !visible || !live || liveStopping) return;
                    try {
                        mic.start(null, (pcm, length, level) -> onLiveChunk(generation, pcm, length, level),
                                error -> ui.post(() -> { if (generation == liveGeneration && live) stopLive(messageOf(error)); }));
                    } catch (RuntimeException error) {
                        ui.post(() -> { if (generation == liveGeneration && live) stopLive(messageOf(error)); });
                    }
                });
                updateButtons();
            });
        }, error -> {
            if (generation != liveGeneration) return;
            if (!live) {
                if (!liveStopping) NativeWatch.end(liveWatch);
                return;
            }
            if (error != null) {
                NativeWatch.end(liveWatch);
                live = false;
                liveSession = 0;
                ui.post(() -> {
                    if (generation != liveGeneration) return;
                    files.liveResult("", error);
                    updateButtons();
                });
            }
        });
        updateButtons();
    }

    /** Called on the mic thread; the engine calls are queued and may drop. */
    private void onLiveChunk(long generation, byte[] pcm, int length, float level) {
        final long session = liveSession;
        if (generation != liveGeneration || !live || session == 0) {
            return;
        }
        // Drop the chunk instead of queueing without bound: if the recognizer
        // falls behind real time, old audio is worth less than staying live.
        if (liveQueued.get() > 8) {
            return;
        }
        liveQueued.incrementAndGet();
        final float[] f = Engine.pcm16ToFloat(pcm, length);
        Engine.get().submit(null, h -> {
            if (generation != liveGeneration || liveSession != session) {
                return;
            }
            String json = TinyAsr.nativeSessionPush(session, f, f.length);
            if (json != null && json.length() > 2) {
                handleEvents(json);
            }
        }, error -> {
            liveQueued.decrementAndGet();
            if (error != null) {
                Log.e(TAG, "live chunk failed: " + error);
                ui.post(() -> {
                    if (generation == liveGeneration && live && liveSession == session) {
                        stopLive(error);
                    }
                });
            }
        });
    }

    private void stopLive() {
        stopLive(null);
    }

    private void stopLive(String failure) {
        if (liveStopping) {
            return;
        }
        liveStopping = true; live = false;
        files.drainingLive = true;
        updateButtons();
        capture.execute(() -> {
        String captureError = failure;
        try { mic.stop(); }
        catch (RuntimeException error) { captureError = messageOf(error); }
        final String stopError = captureError;
        // Queue behind startup too: its native session may not exist yet.
        Engine.get().submit(null, h -> {
            final long session = liveSession;
            if (session != 0) {
                try {
                    String json = TinyAsr.nativeSessionFinish(session);
                    if (json != null && json.length() > 2) {
                        handleEvents(json);
                    }
                } finally {
                    liveSession = 0; // Reject a late mic callback even if its device failed to join.
                    try { TinyAsr.nativeSessionFree(session); }
                    finally { Engine.get().releaseLive(); }
                }
            }
        }, error -> {
            NativeWatch.end(liveWatch);
            final String text = liveCommitted.toString().trim();
            final boolean saved = text.isEmpty() || prefs.saveResult(text, getString(R.string.meta_live));
            if (error == null && stopError == null) prefs.clearCrashState();
            ui.post(() -> {
            liveSession = 0;
            liveStopping = false;
            files.drainingLive = false;
            files.liveResult(text, !saved ? getString(R.string.result_unsaved) : stopError != null ? stopError : error);
            if (!isDestroyed()) resumePendingWork();
        });
        });
        });
    }

    /** Applies one JSON event array. Called on the engine thread. */
    private void handleEvents(String json) {
        try {
            final String[] partial = {null};
            final boolean[] changed = {false};
            Transcript.dispatch(json, new Transcript.Sink() {
                @Override
                public void commit(String text) {
                    if (liveCommitted.length() > 0) {
                        liveCommitted.append(' ');
                    }
                    liveCommitted.append(text);
                    changed[0] = true;
                }

                @Override
                public void partial(String text) {
                    partial[0] = text;
                }

            });
            final String committed = liveCommitted.toString();
            final String tail = partial[0];
            if (changed[0] || tail != null) {
                ui.post(() -> {
                    // Painted even after Stop: the last commits and finish
                    // arrive while the session is winding down.
                    outView.setText(committed.isEmpty() ? getString(R.string.empty_state) : committed);
                    partialView.setText(tail == null ? "" : tail);
                });
            }
        } catch (Exception e) {
            Log.w(TAG, "bad events: " + json, e);
        }
    }

    // --- transcription -------------------------------------------------------

    private File selectedPack() {
        if (packFiles.isEmpty()) {
            return null;
        }
        int pos = Math.max(0, Math.min(packFiles.size() - 1, packView.selectedPosition()));
        return packFiles.get(pos);
    }

    private String selectedLang() {
        String item = langView.selectedItem();
        String s = item == null ? "en" : item;
        return getString(R.string.auto_detect).equals(s) ? AUTO_CODE : s;
    }

    private void resumePendingWork() {
        if (!visible || isDestroyed() || ModelStore.isBusy() || files.drainingLive || live || liveStopping || !catalogReady || languageLoading) return;
        if (pendingAudio != null) {
            File audio = pendingAudio; pendingAudio = null;
            transcribe(audio);
        } else if (pendingLiveStart) {
            pendingLiveStart = false;
            if (!vadReady) fail(getString(R.string.status_no_vad));
            else if (!languagesReady) fail(getString(R.string.err_no_pack));
            else startLive();
        }
    }

    private void transcribe(File audio) {
        if (!visible || isFinishing() || isDestroyed()) {
            sharePending = false;
            if (audio.getParentFile().equals(getCacheDir())) audio.delete();
            busy = false;
            if (!isDestroyed()) setBusy(false, getString(R.string.work_cancelled));
            return;
        }
        if (files.pending != audio) {
            if (files.busy()) {
                if (!audio.equals(files.source) && audio.getParentFile().equals(getCacheDir())) audio.delete();
                return;
            }
            files.queue(audio);
            return;
        }
        if (files.drainingLive || live || liveStopping || ModelStore.isBusy() || !catalogReady || languageLoading) {
            pendingAudio = audio; sharePending = true;
            if (live && !liveStopping) stopLive();
            return;
        }
        if (prefs.safeMode()) { files.reject(getString(R.string.err_safe_mode)); return; }
        final File pack = selectedPack();
        if (pack == null) { files.reject(getString(R.string.err_no_pack)); return; }
        files.start(pack, selectedLang());
    }

    private void fileChanged() {
        fileJob = files.busy() ? files.job : null;
        pendingAudio = files.pending; sharePending = files.waiting();
        if (!visible || isDestroyed()) return;
        if (files.drainedText != null && shownLiveVersion != files.liveResultVersion) {
            shownLiveVersion = files.liveResultVersion;
            String text = files.drainedText, error = files.drainedError;
            onResult(text, getString(R.string.meta_live));
            if (error != null) fail(error);
        }
        if (files.busy()) {
            setBusy(true, files.status());
            if (pendingAudio != null && live && !liveStopping) stopLive();
            resumePendingWork();
        } else if (files.finished && shownFile != files.job) {
            shownFile = files.job; fileJob = files.job;
            finishFile(files.job, files.source, files.result, files.meta, files.error);
        } else {
            setBusy(requestedBusy, files.drainingLive ? getString(R.string.capture_stopping) : null);
        }
    }

    private void finishFile(Transcriber.Cancellation cancel, File audio, Transcriber.Result result, String meta, String error) {
        if (fileJob != cancel) return;
        fileJob = null;
        if (isDestroyed()) return;
        if (cancel.cancelled) { setBusy(false, getString(R.string.work_cancelled)); return; }
        if (error != null) {
            if (result != null) onResult(result.text, meta);
            fail(error + (audio != null && audio.exists() ? " — audio kept in Saved recordings" : ""));
        } else onResult(result.text, meta);
    }

    void onResult(String text, String meta) {
        boolean empty = text == null || text.trim().isEmpty();
        outView.setText(empty ? getString(R.string.empty_state) : text);
        partialView.setText("");
        metaView.setText(meta);
        setStatus(empty ? R.string.status_nothing : R.string.status_done);
        setBusy(false, sharePending ? getString(R.string.copying_audio)
                : prefs.hasUnsavedResult() ? getString(R.string.result_unsaved) : null);
    }

    // --- share / view intake -------------------------------------------------

    private void handleShareIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_VIEW.equals(action)) {
            return;
        }
        Uri uri;
        try { uri = androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri.class); }
        catch (android.os.BadParcelableException | ClassCastException error) {
            snack(getString(R.string.invalid_audio_share), Snackbar.LENGTH_LONG); return;
        }
        if (uri == null) {
            uri = intent.getData();
        }
        if (uri == null) {
            return;
        }
        if (sharePending || (busy && !live && !liveStopping) || recorder.isRecording() || fileJob != null) {
            snack("Finish the current operation before opening another clip", Snackbar.LENGTH_LONG);
            return;
        }
        copyAndTranscribe(uri, "shared.dat");
    }

    // --- results -------------------------------------------------------------

    private void handleDocumentResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_SAVE && resultCode != RESULT_OK) {
            String snapshot = pendingSave; pendingSave = null;
            if (snapshot != null && pendingSaveDisposable) ShareFiles.discardSnapshot(this, new File(snapshot));
            updateButtons();
            return;
        }
        if (resultCode != RESULT_OK || data == null) {
            return;
        }

        if (requestCode == REQ_PICK && data.getData() != null) {
            if (busy || recorder.isRecording() || live || liveStopping) return;
            copyAndTranscribe(data.getData(), "input.dat");
            return;
        }

        if (requestCode == REQ_IMPORT) {
            if (busy || recorder.isRecording() || live || liveStopping) return;
            final List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    uris.add(clip.getItemAt(i).getUri());
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            if (uris.isEmpty()) {
                return;
            }
            setBusy(true, getString(R.string.importing, uris.size()));
            final Context app = getApplicationContext();
            ModelStore.submit(app, () -> {
                int ok = 0;
                String error = null;
                for (Uri uri : uris) {
                    try {
                        File f = ModelStore.importUri(app, uri);
                        ModelStore.log(app, "imported " + f.getName() + " " + f.length());
                        ok++;
                    } catch (Throwable t) {
                        Log.e(TAG, "import failed: " + uri, t);
                        error = messageOf(t);
                    }
                }
                final int imported = ok;
                final String err = error;
                ui.post(() -> {
                    String summary = app.getString(R.string.imported, imported) + (err != null ? " · " + err : "");
                    Toast.makeText(app, summary, Toast.LENGTH_LONG).show();
                    if (!isDestroyed()) setBusy(false, summary);
                });
            });
            return;
        }

        if (requestCode == REQ_SAVE && data.getData() != null) {
            final Uri uri = data.getData();
            final String snapshot = pendingSave;
            pendingSave = null; updateButtons();
            if (snapshot == null) { fail(getString(R.string.export_snapshot_missing)); return; }
            final Context app = getApplicationContext();
            final Handler main = ui;
            ShareFiles.exportSnapshot(app, new File(snapshot), uri, error -> main.post(() ->
                    Toast.makeText(app, error == null ? R.string.saved : R.string.export_failed, Toast.LENGTH_LONG).show()));
        }
    }

    private void saveText() {
        if (pendingSave != null) { toast(R.string.export_picker_pending); return; }
        if (hasNoResult()) {
            toast(R.string.nothing_to_save);
            return;
        }
        final String text = outView.getText().toString();
        setBusy(true, getString(R.string.preparing_export));
        io.execute(() -> {
            try {
                File snapshot = ShareFiles.newSnapshot(this, text);
                ui.post(() -> {
                    if (isDestroyed()) return;
                    setBusy(false, null);
                    if (visible) launchSaveSnapshot(snapshot, true);
                });
            } catch (Exception error) { ui.post(() -> fail(messageOf(error))); }
        });
    }

    private void launchSaveSnapshot(File snapshot, boolean discardOnCancel) {
        if (pendingSave != null) { toast(R.string.export_picker_pending); return; }
        if (!snapshot.isFile()) { fail(getString(R.string.export_snapshot_missing)); return; }
        pendingSave = snapshot.getAbsolutePath(); pendingSaveDisposable = discardOnCancel;
        updateButtons();
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain").putExtra(Intent.EXTRA_TITLE, "transcript.txt");
        saveResult.launch(intent);
    }

    private void pendingExports() {
        if (pendingSave != null) { toast(R.string.export_picker_pending); return; }
        io.execute(() -> {
            File[] files = ShareFiles.pendingSnapshots(this);
            String[] labels = new String[files.length];
            java.text.DateFormat date = java.text.DateFormat.getDateTimeInstance();
            for (int i = 0; i < files.length; i++) labels[i] = date.format(new java.util.Date(files[i].lastModified()))
                    + " · " + files[i].length() / 1024 + " KB";
            ui.post(() -> {
                if (isDestroyed() || !visible) return;
                if (files.length == 0) { toast(R.string.no_pending_exports); return; }
                Sheet.show(this, getString(R.string.pending_exports), labels, index ->
                    Sheet.show(this, labels[index], new String[]{getString(R.string.retry_export), getString(R.string.remove)}, action -> {
                        if (action == 0) launchSaveSnapshot(files[index], false);
                        else new MaterialAlertDialogBuilder(this)
                                .setMessage(R.string.delete_export).setNegativeButton(android.R.string.cancel, null)
                                .setPositiveButton(R.string.remove, (confirm, button) -> {
                                    if (!ShareFiles.discardSnapshot(this, files[index])) fail(getString(R.string.export_snapshot_missing));
                                }).show();
                    }));
            });
        });
    }

    /** Writes the transcript to shared storage and hands it to any app. */
    private void shareText() {
        if (hasNoResult()) {
            toast(R.string.nothing_to_share);
            return;
        }
        final String text = outView.getText().toString();
        io.execute(() -> {
            try {
                File f = ShareFiles.newTranscript(this, text);
                final Uri uri = ShareFiles.shareUri(this, f);
                ui.post(() -> {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_TEXT, text);
                    if (uri != null) {
                        send.putExtra(Intent.EXTRA_STREAM, uri);
                        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    }
                    startActivity(Intent.createChooser(send, getString(R.string.share_transcript)));
                });
            } catch (Throwable t) {
                Log.e(TAG, "share failed", t);
                ui.post(() -> fail(messageOf(t)));
            }
        });
    }

    private void copyResult() {
        CharSequence text = outView.getText();
        if (hasNoResult()) {
            return;
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("transcript", text));
        toast(R.string.copied);
    }

    private void copyLog() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        String log = ModelStore.readLog(this);
        cm.setPrimaryClip(ClipData.newPlainText("tinyasr log", log.isEmpty() ? "(empty)" : log));
        toast(R.string.log_copied);
    }

    /** Opens the system speech-recognition picker, where this app can be chosen. */
    private void openSttSettings() {
        Intent intent = new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS);
        try {
            startActivity(intent);
            toast(R.string.stt_hint);
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
                toast(R.string.stt_hint);
            } catch (Throwable t2) {
                fail(getString(R.string.stt_manual));
            }
        }
    }

    // --- helpers -------------------------------------------------------------

    private boolean hasNoResult() {
        String s = outView.getText().toString().trim();
        return s.isEmpty() || s.equals(getString(R.string.empty_state));
    }

    private void copyAndTranscribe(Uri uri, String name) {
        pendingLiveStart = false;
        files.copy(uri, name);
        fileChanged();
    }

    private static String messageOf(Throwable t) {
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }

    private static boolean hasMic(Context context) {
        return context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private void setStatus(int resource) { setStatus(getText(resource)); }

    private void setStatus(CharSequence status) {
        // Repeated percentages and preference notifications must not repeat TalkBack speech.
        if (!android.text.TextUtils.equals(statusView.getText(), status)) statusView.setText(status);
    }

    private void setBusy(boolean isBusy, String status) {
        requestedBusy = isBusy;
        isBusy = isBusy || files.busy() || files.drainingLive || ModelStore.isBusy() || sharePending || live || liveStopping || recordPending || recordStopping || recorder.isRecording() || fileJob != null;
        busy = isBusy;
        int percent = files.busy() ? files.percent : -1;
        if (progress.isIndeterminate() != (percent < 0)) {
            progress.setVisibility(View.GONE);
            progress.setIndeterminate(percent < 0);
        }
        progress.setMax(100);
        if (percent >= 0) progress.setProgress(percent);
        percentView.setVisibility(percent >= 0 ? View.VISIBLE : View.GONE);
        if (percent >= 0) percentView.setText(getString(R.string.file_progress, percent));
        progress.setVisibility(isBusy ? View.VISIBLE : View.GONE);
        importView.setEnabled(!isBusy);
        packView.setEnabled(!isBusy);
        boolean enabled = !isBusy && !hasNoResult();
        shareView.setEnabled(enabled);
        copyView.setEnabled(enabled);
        menuEnable(R.id.menuRemove, !isBusy);
        menuEnable(R.id.menuLog, !isBusy);
        menuEnable(R.id.menuStt, !isBusy);
        if (status != null) {
            setStatus(status);
        }
        updateButtons();
    }

    void updateButtons() {
        saveView.setEnabled(!busy && pendingSave == null && !hasNoResult());
        boolean canStart = visible && catalogReady && !languageLoading && !ModelStore.isBusy() && languagesReady && !recordPending && !recordStopping && !busy && !sharePending && fileJob == null && !isFinishing() && !isDestroyed() && !prefs.safeMode() && !packFiles.isEmpty()
                && vadReady && !recorder.isRecording() && !live && !liveStopping && liveSession == 0;
        pickView.setEnabled(canStart && progress.getVisibility() != View.VISIBLE);
        recView.setEnabled(!recordStopping && !recordPending && (canStart || recorder.isRecording()));
        recView.setText(recorder.isRecording() ? R.string.stop_recording : R.string.record);
        recView.setIconResource(recorder.isRecording() ? R.drawable.ic_stop : R.drawable.ic_mic);
        recView.setContentDescription(getString(recorder.isRecording() ? R.string.stop_recording_description : R.string.record_audio));
        liveView.setEnabled(!liveStopping && (live || canStart));
        liveView.setText(live ? R.string.stop_live : R.string.live);
        liveView.setContentDescription(getString(live ? R.string.stop_live_description : R.string.start_live_description));
        langView.setEnabled(!busy && languagesReady && !languageLoading);
        enableView.setVisibility(prefs.safeMode() ? View.VISIBLE : View.GONE);
        menuEnable(R.id.menuExports, !busy && pendingSave == null);
        menuEnable(R.id.menuRecordings, !busy && !recorder.isRecording() && !live && !liveStopping);
    }

    private void menuEnable(int id, boolean enabled) {
        android.view.MenuItem item = menu == null ? null : menu.findItem(id);
        if (item != null) item.setEnabled(enabled);
    }

    /** Test hook: the language dropdown. */
    Dropdown languageDropdown() { return langView; }

    /** Test hook: the retained file-transcription state. */
    FileTask fileTask() { return files; }

    void fail(String message) {
        setBusy(false, getString(R.string.error_prefix, message == null ? "" : message));
        snack(message == null ? "" : message, Snackbar.LENGTH_LONG);
    }

    private void toast(int res) { snack(getString(res), Snackbar.LENGTH_SHORT); }

    private void snack(CharSequence text, int length) {
        Snackbar.make(findViewById(R.id.root), text, length).setAnchorView(recView).show();
    }

    @Override protected void onStart() {
        visible = true; super.onStart();
        if (prefs != null) {
            boolean drainedLive = files.drainedText != null;
            files.changed = this::fileChanged;
            fileChanged();
            modelObserver = prefs.observeModels(() -> {
                if (!isDestroyed()) { setBusy(requestedBusy, null); refreshModels(); }
            });
            setBusy(requestedBusy, null);
            refreshModels();
            resultObserver = prefs.observeResults(() -> {
                if (visible && !busy && !isDestroyed() && !prefs.lastText().isEmpty()) {
                    files.consume();
                    onResult(prefs.lastText(), prefs.lastMeta());
                }
            });
            if (!drainedLive && !files.finished && !busy && !prefs.safeMode() && !prefs.lastText().isEmpty()) onResult(prefs.lastText(), prefs.lastMeta());
            updateButtons();
        }
    }

    @Override protected void onStop() {
        visible = false; pendingLiveStart = false;
        if (resultObserver != null) { prefs.stopObservingResults(resultObserver); resultObserver = null; }
        if (modelObserver != null) { prefs.stopObservingResults(modelObserver); modelObserver = null; }
        if (recorder.isRecording() || recordPending || recordStopping || live || liveStopping) captureInterrupted = true;
        files.changed = null;
        if (!isChangingConfigurations()) {
            boolean hadFile = files.busy();
            files.cancel(); fileJob = null; pendingAudio = null; sharePending = false;
            if (hadFile) setBusy(false, getString(R.string.work_cancelled));
        }
        if (recorder.isRecording() || recordPending) stopRecording(false, null);
        if (live || liveStopping) stopLive();
        super.onStop();
    }

    private String languageForState(File selected) {
        if (selected != null && selected.equals(languagePack) && languagesReady && !languageLoading) return selectedLang();
        return selected == null || selected.getAbsolutePath().equals(restorePack) ? restoreLanguage : null;
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        File selected = selectedPack();
        state.putString("selected_pack", selected == null ? restorePack : selected.getAbsolutePath());
        state.putString("selected_language", languageForState(selected));
        state.putString("pending_save", pendingSave);
        state.putString("pending_audio_save", pendingAudioSave);
        state.putBoolean("pending_save_disposable", pendingSaveDisposable);
        state.putInt("mic_action", micAction);
        state.putBoolean("capture_interrupted", captureInterrupted || recorder.isRecording() || recordPending || live || liveStopping);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        capture.execute(() -> Engine.get().unloadForActivity(engineOwner));
        capture.shutdown();
        io.shutdownNow();
    }
}
