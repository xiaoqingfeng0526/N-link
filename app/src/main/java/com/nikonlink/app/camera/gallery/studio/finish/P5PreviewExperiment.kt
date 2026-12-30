package com.nikonlink.app.camera.gallery.studio.finish

/** Candidate experiment. Off by default. Never read by original or automatic exports. */
internal object P5PreviewExperiment {
    @Volatile var rawPrefix=false
    @Volatile var forceClassicRawPrefix=false
    @Volatile var rawParallel=false
}
