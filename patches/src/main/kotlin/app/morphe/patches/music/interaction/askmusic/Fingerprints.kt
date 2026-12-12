/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.interaction.askmusic

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.methodCall
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral

internal object AskMusicOnCreateOptionsMenuFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/music/activities/MusicActivity;",
    name = "onCreateOptionsMenu",
    returnType = "Z",
    parameters = listOf("Landroid/view/Menu;"),
    filters = listOf(
        resourceLiteral(ResourceType.MENU, "main_menu"),
        methodCall(
            smali = "Landroid/view/MenuInflater;->inflate(ILandroid/view/Menu;)V",
            location = MatchAfterWithin(5)
        ),
        resourceLiteral(ResourceType.ID, "action_search")
    )
)

internal object AskMusicToolbarServerButtonsFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        methodCall(smali = "Ljava/util/List;->isEmpty()Z"),
        methodCall(smali = "Landroid/view/Menu;->clear()V"),
        methodCall(
            name = "forEach",
            location = MatchAfterWithin(10)
        )
    )
)
