package com.gravityssh.app.features.hosts

/**
 * Pure layout visibility policy for [ServerEditorSheet].
 *
 * Keeps the sticky bottom "测试连接" action bar visible on all portrait phones (both keyboard closed
 * and keyboard open) and in landscape when the keyboard is closed, hiding it only when the software
 * keyboard is open on a compact landscape viewport (`screenHeightDp < 480`) so the scrollable form
 * never collapses to zero height while typing.
 */
internal fun shouldShowServerEditorBottomBar(
    imeVisible: Boolean,
    screenHeightDp: Int
): Boolean = !(imeVisible && screenHeightDp < 480)
