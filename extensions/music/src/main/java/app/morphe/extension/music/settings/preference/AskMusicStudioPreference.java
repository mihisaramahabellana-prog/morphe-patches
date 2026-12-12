package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.Preference;

import app.morphe.extension.music.patches.askmusic.AskMusicPatch;

@SuppressWarnings("unused")
public class AskMusicStudioPreference extends Preference {

    public AskMusicStudioPreference(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        init();
    }

    public AskMusicStudioPreference(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    public AskMusicStudioPreference(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public AskMusicStudioPreference(@NonNull Context context) {
        super(context);
        init();
    }

    private void init() {
        setOnPreferenceClickListener(preference -> {
            AskMusicPatch.openStudio(getContext());
            return true;
        });
    }
}
