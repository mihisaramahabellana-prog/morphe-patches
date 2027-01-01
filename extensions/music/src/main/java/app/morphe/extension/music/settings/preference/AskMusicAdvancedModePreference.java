/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.SwitchPreference;
import android.util.AttributeSet;
import android.view.View;
import android.widget.CompoundButton;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.AccountHistoryClient;
import app.morphe.extension.shared.ui.CustomDialog;

@SuppressWarnings({"deprecation", "unused"})
public class AskMusicAdvancedModePreference extends SwitchPreference {

    public AskMusicAdvancedModePreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        setPersistent(false);
    }

    public AskMusicAdvancedModePreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setPersistent(false);
    }

    public AskMusicAdvancedModePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setPersistent(false);
    }

    public AskMusicAdvancedModePreference(Context context) {
        super(context);
        setPersistent(false);
    }

    @Override
    public boolean isChecked() {
        return Settings.ASK_MUSIC_ADVANCED_MODE.get();
    }

    @Override
    protected void onBindView(View view) {
        setChecked(isChecked());
        super.onBindView(view);
        View widget = view.findViewById(android.R.id.switch_widget);
        if (widget instanceof CompoundButton toggle) {
            toggle.setOnCheckedChangeListener(null);
            toggle.setOnClickListener(v -> {
                toggle.setChecked(isChecked());
                onClick();
            });
        }
    }

    @Override
    protected void onClick() {
        if (isChecked()) {
            Settings.ASK_MUSIC_ADVANCED_MODE.save(false);
            setChecked(false);
            if (!AccountHistoryClient.isSmartDownloadsLikedEnabled()) {
                AccountHistoryClient.clearSession();
            }
            return;
        }
        new CustomDialog.Builder(getContext())
                .setTitle(str("morphe_music_ask_music_advanced_mode_dialog_title"))
                .setMessage(str("morphe_music_ask_music_advanced_mode_dialog_message"))
                .setOkButton(str("morphe_music_ask_music_advanced_mode_enable"), () -> {
                    Settings.ASK_MUSIC_ADVANCED_MODE.save(true);
                    setChecked(true);
                })
                .setCancelButton()
                .show();
    }
}
