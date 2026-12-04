package de.pierelucas.openjobnet.session

/**
 * Compile-time switches. The video-call code (frames, [de.pierelucas.openjobnet.ui.CallScreen],
 * start/accept/decline) stays in the tree; this flag only hides the menu and the incoming
 * ring dialog. Incoming `bbb` frames are turned into a quiet chat line instead.
 */
object Features {
    const val VIDEO_CALL = false
}
