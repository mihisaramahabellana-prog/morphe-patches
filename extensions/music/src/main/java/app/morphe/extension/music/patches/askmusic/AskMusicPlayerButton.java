package app.morphe.extension.music.patches.askmusic;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.widget.ImageButton;

import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.Settings;

@SuppressLint("AppCompatCustomView")
@SuppressWarnings("unused")
public final class AskMusicPlayerButton extends ImageButton {

    public AskMusicPlayerButton(Context context) {
        super(context);
        init(context);
    }

    public AskMusicPlayerButton(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public AskMusicPlayerButton(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        int pad = Math.round(11f * context.getResources().getDisplayMetrics().density);
        setPadding(pad, pad, pad, pad);
        setScaleType(ScaleType.FIT_CENTER);
        setImageDrawable(new AskMusicGlowViews.SparkleDrawable(Color.WHITE));
        setContentDescription("Ask Music");

        refreshVisibility();

        setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            AskMusicPatch.openStudioForCurrentTrack(v.getContext());
        });

        setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            AskMusicToolbar.showSavedPlaylistsDialog(v.getContext());
            return true;
        });
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        refreshVisibility();
    }

    public void refreshVisibility() {
        boolean show = Settings.ASK_MUSIC_ENABLED.get() && Settings.ASK_MUSIC_PLAYER_BUTTON.get();
        setVisibility(show ? VISIBLE : GONE);
    }
}
