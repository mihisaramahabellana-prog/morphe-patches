/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.interaction.askmusic

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patches.music.misc.extension.sharedExtensionPatch
import app.morphe.patches.music.misc.playservice.is_9_39_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.misc.settings.settingsPatch
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction

private const val TOOLBAR_EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/askmusic/AskMusicToolbar;"

private const val PLAYER_BUTTON_VIEW_TAG =
    "app.morphe.extension.music.patches.askmusic.AskMusicPlayerButton"

private const val SEEK_BAR_PREFERENCE =
    "app.morphe.extension.shared.settings.preference.SeekBarPreference"

private val askMusicResourcePatch = patch(
    description = "Adds Ask Music buttons to the toolbar menu and the player top bar."
) {
    dependsOn(versionCheckPatch)

    execute {
        // 1. Add Ask Music item to main toolbar menu (before avatar)
        resourceXml("res/menu/main_menu.xml").use { menu ->
            val avatarItem = menu.elementByAttribute("android:id", "@id/action_avatar")
            val showAsActionAttribute = avatarItem.attributeNames.single { it.endsWith(":showAsAction") }

            avatarItem.parent!!.insertChild(avatarItem.index, "item") {
                setAttribute("android:id", "@+id/morphe_ask_music_menu_item")
                setAttribute("android:title", "@string/morphe_music_ask_music_title")
                setAttribute("android:orderInCategory", avatarItem.attribute("android:orderInCategory")!!)
                setAttribute("android:visible", "false")
                setAttribute(showAsActionAttribute, "always")
            }
        }

        // 2. Add Ask Music button between Cast and Overflow (More) in the player top bar
        val playerLayouts = mutableListOf("res/layout/watch_while_layout.xml")
        if (is_9_39_or_greater) {
            playerLayouts += "res/layout/watch_while_layout_player.xml"
        }

        playerLayouts.forEach { playerLayout ->
            resourceXml(playerLayout).use { layout ->
                val castButton = layout.elementByAttribute("android:id", "@id/cast_button_container")
                val topBar = castButton.parent!!

                topBar.insertChild(castButton.index + 1, PLAYER_BUTTON_VIEW_TAG) {
                    setAttribute("android:id", "@+id/morphe_ask_music_player_button")
                    setAttribute("android:layout_width", "@dimen/remix_generic_button_size")
                    setAttribute("android:layout_height", "@dimen/remix_generic_button_size")
                    setAttribute("android:scaleType", "center")
                    setAttribute("style", "@style/MusicPlayerButton")
                }
            }
        }
    }
}

@Suppress("unused")
val askMusicPatch = patch(
    name = "Ask Music",
    description = "Adds an AI-powered Ask Music studio with voice commands, image input, "
            + "live track context, verified lyrics & meanings, and YouTube Music playlist generation."
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        askMusicResourcePatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.GENERAL.addPreferences(
            PreferenceScreenPreference(
                key = "morphe_music_ask_music_screen",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = setOf(
                    SwitchPreference("morphe_music_ask_music_enabled", summary = true),
                    SwitchPreference("morphe_music_ask_music_player_button", summary = true),
                    SwitchPreference("morphe_music_ask_music_voice_auto_play", summary = true),
                    NonInteractivePreference(
                        key = "morphe_music_ask_music_open_studio",
                        tag = "app.morphe.extension.music.settings.preference.AskMusicStudioPreference",
                        selectable = true
                    ),
                    NonInteractivePreference(
                        key = "morphe_music_ask_music_config",
                        tag = "app.morphe.extension.music.settings.preference.AskMusicConfigPreference",
                        selectable = true
                    ),
                    NonInteractivePreference(
                        key = "morphe_music_ask_music_default_track_count",
                        tag = SEEK_BAR_PREFERENCE,
                        selectable = true
                    )
                )
            )
        )

        AskMusicOnCreateOptionsMenuFingerprint.let {
            it.method.apply {
                val menuRegister = it.instructionMatches[1].getInstruction<FiveRegisterInstruction>().registerE

                addInstructionsAtControlFlowLabel(
                    it.instructionMatches.last().index,
                    "invoke-static { v$menuRegister }, $TOOLBAR_EXTENSION_CLASS->showToolbarButton(Landroid/view/Menu;)V"
                )
            }
        }

        AskMusicToolbarServerButtonsFingerprint.let {
            it.method.addInstruction(
                it.instructionMatches.last().index + 1,
                "invoke-static { p1 }, $TOOLBAR_EXTENSION_CLASS->showToolbarButton(Landroid/view/Menu;)V"
            )
        }
    }
}
