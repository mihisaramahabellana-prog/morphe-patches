package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.askmusic.AskMusicPatch;

@SuppressWarnings({"deprecation", "unused"})
public class AskMusicStudioPreference extends Preference {

    public AskMusicStudioPreference(Context context, @Nullable AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        setPersistent(false);
    }

    public AskMusicStudioPreference(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setPersistent(false);
    }

    public AskMusicStudioPreference(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setPersistent(false);
    }

    public AskMusicStudioPreference(Context context) {
        super(context);
        setPersistent(false);
    }

    @Override
    protected void onClick() {
        AskMusicPatch.openStudio(getContext());
    }
}
