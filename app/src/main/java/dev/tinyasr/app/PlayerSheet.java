package dev.tinyasr.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.core.content.ContextCompat;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.slider.Slider;
import com.google.android.material.textview.MaterialTextView;

import java.io.File;
import java.io.IOException;

/** A bottom sheet that plays a saved recording; closing it releases the player. */
final class PlayerSheet {
    private static final AudioAttributes SPEECH = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();

    private PlayerSheet() {}

    /** Opens file for playback; call off the UI thread, since long files take a moment. */
    static MediaPlayer prepare(File file) throws IOException {
        MediaPlayer player = new MediaPlayer();
        try {
            player.setAudioAttributes(SPEECH);
            player.setDataSource(file.getAbsolutePath());
            player.prepare();
            return player;
        } catch (IOException | RuntimeException error) {
            player.release();
            throw error;
        }
    }

    /** Shows the player and starts playing; dismissing the sheet releases the player. */
    static BottomSheetDialog show(Context context, CharSequence title, MediaPlayer player) {
        int duration = Math.max(1, player.getDuration());
        MaterialButton toggle = new MaterialButton(context, null, com.google.android.material.R.attr.materialIconButtonFilledStyle);
        Slider slider = new Slider(context);
        slider.setValueTo(duration);
        slider.setContentDescription(title);
        slider.setLabelFormatter(value -> DateUtils.formatElapsedTime((long) value / 1000));
        MaterialTextView time = new MaterialTextView(context, null, com.google.android.material.R.attr.textAppearanceBodyMedium);
        time.setGravity(Gravity.END);

        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(toggle);
        row.addView(slider, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout column = Sheet.column(context, title);
        column.addView(row);
        column.addView(time);

        Runnable showState = () -> {
            boolean playing = player.isPlaying();
            toggle.setIconResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
            toggle.setContentDescription(context.getString(playing ? R.string.pause : R.string.play));
        };
        Handler ui = new Handler(Looper.getMainLooper());
        boolean[] dragging = {false};
        Runnable tick = new Runnable() {
            @Override public void run() {
                int at = Math.min(Math.max(0, player.getCurrentPosition()), duration);
                if (!dragging[0]) slider.setValue(at);
                time.setText(context.getString(R.string.play_time, DateUtils.formatElapsedTime(at / 1000), DateUtils.formatElapsedTime(duration / 1000)));
                ui.postDelayed(this, 250);
            }
        };
        // Audio focus: pause for calls and other apps' audio, resume after a short interruption.
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        boolean[] resumeOnGain = {false};
        AudioManager.OnAudioFocusChangeListener onFocus = change -> {
            if (change == AudioManager.AUDIOFOCUS_GAIN) {
                if (resumeOnGain[0]) player.start();
                resumeOnGain[0] = false;
            } else {
                resumeOnGain[0] = change != AudioManager.AUDIOFOCUS_LOSS && player.isPlaying();
                if (player.isPlaying()) player.pause(); // pause() before any playback is an error state
            }
            showState.run();
        };
        Object focus = Build.VERSION.SDK_INT >= 26 ? focusRequest(onFocus) : null;
        Runnable play = () -> {
            if (requestFocus(audio, focus, onFocus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) player.start(); // after the end, start() replays from the top
            showState.run();
        };
        // Unplugged headphones would otherwise switch a lecture to the loudspeaker.
        BroadcastReceiver noisy = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent intent) { if (player.isPlaying()) player.pause(); showState.run(); }
        };
        ContextCompat.registerReceiver(context, noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED);
        toggle.setOnClickListener(v -> {
            if (player.isPlaying()) { player.pause(); showState.run(); } else play.run();
        });
        player.setOnCompletionListener(done -> showState.run());
        slider.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override public void onStartTrackingTouch(Slider s) { dragging[0] = true; }
            @Override public void onStopTrackingTouch(Slider s) { dragging[0] = false; player.seekTo((int) s.getValue()); }
        });
        // Keyboard and TalkBack adjustments arrive without a touch.
        slider.addOnChangeListener((s, value, fromUser) -> { if (fromUser && !dragging[0]) player.seekTo((int) value); });

        BottomSheetDialog dialog = Sheet.dialog(context, title, column);
        dialog.setVolumeControlStream(AudioManager.STREAM_MUSIC); // volume keys work while paused too
        dialog.setOnDismissListener(d -> {
            ui.removeCallbacks(tick);
            context.unregisterReceiver(noisy);
            abandonFocus(audio, focus, onFocus);
            player.release();
        });
        dialog.show();
        play.run();
        tick.run();
        return dialog;
    }

    /** Speech pauses rather than ducks under other audio. */
    @androidx.annotation.RequiresApi(26)
    private static AudioFocusRequest focusRequest(AudioManager.OnAudioFocusChangeListener listener) {
        return new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(SPEECH)
                .setWillPauseWhenDucked(true).setOnAudioFocusChangeListener(listener).build();
    }

    @SuppressWarnings("deprecation")
    private static int requestFocus(AudioManager audio, Object request, AudioManager.OnAudioFocusChangeListener listener) {
        if (Build.VERSION.SDK_INT >= 26) return audio.requestAudioFocus((AudioFocusRequest) request);
        return audio.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
    }

    @SuppressWarnings("deprecation")
    private static void abandonFocus(AudioManager audio, Object request, AudioManager.OnAudioFocusChangeListener listener) {
        if (Build.VERSION.SDK_INT >= 26) audio.abandonAudioFocusRequest((AudioFocusRequest) request);
        else audio.abandonAudioFocus(listener);
    }
}
