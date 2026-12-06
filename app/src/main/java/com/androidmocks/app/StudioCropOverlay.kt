package com.androidmocks.app

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.androidmocks.model.StillAspect
import com.androidmocks.model.StillCrop

/** Draws only; the SurfaceView retains its full size and receives touch events. */
@Composable internal fun StudioCropOverlay(aspect: StillAspect, longEdge: Int, modifier: Modifier = Modifier) {
    val output = aspect.size(longEdge) ?: return
    Canvas(modifier) {
        val w = size.width.toInt()
        val h = size.height.toInt()
        if (w <= 0 || h <= 0) return@Canvas
        val crop = StillCrop.fit(w,h,output)
        val x = crop.left.toFloat(); val y = crop.top.toFloat()
        val cw = crop.width.toFloat(); val ch = crop.height.toFloat()
        val scrim = Color(0xFF0D0F12).copy(alpha = .55f)
        if (y > 0f) {
            drawRect(scrim, Offset.Zero, Size(size.width,y))
            drawRect(scrim, Offset(0f,y+ch), Size(size.width,y))
        }
        if (x > 0f) {
            drawRect(scrim, Offset(0f,y), Size(x,ch))
            drawRect(scrim, Offset(x+cw,y), Size(x,ch))
        }
        drawRect(Color.White.copy(alpha=.22f),Offset(x,y),Size(cw,ch),style=Stroke(1.dp.toPx()))
    }
}
