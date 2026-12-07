package com.androidmocks.model

/** Optional exact marketing frame sizes, not a promise of Play policy approval. */
enum class PlayPreset(val aspect:StillAspect,val longEdge:Int) {
    PHONE(StillAspect.STORY,1920),
    LANDSCAPE(StillAspect.LANDSCAPE,1920),
    FEATURE(StillAspect.FEATURE,1024),
    FOLD_SQUARE(StillAspect.SQUARE,1440),
    FOLD_INNER_LANDSCAPE(StillAspect.CLASSIC_LANDSCAPE,1920),
    FOLD_INNER_PORTRAIT(StillAspect.CLASSIC,1920),
    FOLD_OUTER_PORTRAIT(StillAspect.FOLD_OUTER,1920),
    FOLD_OUTER_LANDSCAPE(StillAspect.FOLD_OUTER_LANDSCAPE,1920);
    val size:StillSize get()=requireNotNull(aspect.size(longEdge))
}
