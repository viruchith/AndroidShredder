package com.viruchith.shredder

object FreeSpaceWipeContract {
    const val ACTION_START_FREE_SPACE_WIPE = "com.viruchith.shredder.action.START_FREE_SPACE_WIPE"
    const val ACTION_CANCEL_FREE_SPACE_WIPE = "com.viruchith.shredder.action.CANCEL_FREE_SPACE_WIPE"

    const val EXTRA_MODE = "mode"
    const val EXTRA_SESSION_ID = "sessionId"
    const val EXTRA_TARGET_DIR_PATH = "targetDirPath"
    const val EXTRA_TARGET_TREE_URI = "targetTreeUri"
    const val EXTRA_TARGET_VOLUME_LABEL = "targetVolumeLabel"

    const val MODE_FREE_SPACE_WIPE_ONLY = "FREE_SPACE_WIPE_ONLY"
}
