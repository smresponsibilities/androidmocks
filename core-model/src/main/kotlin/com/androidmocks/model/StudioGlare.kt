package com.androidmocks.model

/** Bounded artistic screen reflection approximation, not optical transmission. */
enum class StudioGlare(val roughness:Float,val alpha:Float) {
    OFF(.22f,0f), SUBTLE(.22f,.16f), CRISP(.04f,.24f);
    val visible:Boolean get() = this != OFF
}
