package com.androidmocks.app

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.androidmocks.model.StudioDevice

/** Original offline demo, never stored as user media. */
internal object FieldNotesDemo {
    fun create(device:StudioDevice):Bitmap {
        val tablet=device==StudioDevice.TABLET
        val width=if(tablet) kotlin.math.round(1536*StudioDevice.TABLET.screenAspect).toInt() else 708
        val image=createBitmap(width,1536,Bitmap.Config.ARGB_8888)
        try {
            val canvas=Canvas(image)
            val paint=Paint(Paint.ANTI_ALIAS_FLAG)
            fun rect(x:Float,y:Float,w:Float,h:Float,color:Int,r:Float=0f) {
                paint.color=color
                canvas.drawRoundRect(x,y,x+w,y+h,r,r,paint)
            }
            fun text(value:String,x:Float,y:Float,size:Float,color:Int,bold:Boolean=false) {
                paint.color=color
                paint.textSize=size
                paint.typeface=Typeface.create("sans-serif",if(bold) Typeface.BOLD else Typeface.NORMAL)
                canvas.drawText(value,x,y,paint)
            }
            val ink=Color.rgb(28,46,40)
            val muted=Color.rgb(90,110,100)
            val paper=Color.rgb(244,241,232)
            val green=Color.rgb(32,83,66)
            canvas.drawColor(paper)
            text("9:41",48f,70f,30f,ink,true)
            text("FIELD NOTES",48f,170f,24f,muted,true)
            text("A quieter day.",48f,244f,58f,ink,true)
            text("Saturday, December 5",48f,298f,29f,muted)
            rect(40f,360f,628f,430f,green,36f)
            text("TODAY",78f,432f,24f,Color.WHITE,true)
            text("Make space",78f,535f,54f,Color.WHITE,true)
            text("for the good things.",78f,595f,34f,Color.WHITE)
            rect(78f,665f,252f,66f,Color.rgb(218,230,181),33f)
            text("Start a note",110f,710f,28f,ink,true)
            text("Your plans",48f,890f,42f,ink,true)
            val rows=listOf("Morning walk","Read a chapter","Water the plants")
            rows.forEachIndexed { index,label ->
                val y=940f+index*138f
                rect(40f,y,628f,112f,Color.WHITE,24f)
                rect(62f,y+24f,64f,64f,Color.rgb(215,226,207),18f)
                text(label,154f,y+68f,34f,ink,true)
            }
            text("Today       Notes       Library",85f,1490f,29f,muted,true)
            if(tablet) {
                rect(704f,136f,width-744f,1280f,Color.WHITE,28f)
                text("THIS WEEK",732f,200f,23f,muted,true)
                text("Small steps",732f,260f,31f,ink,true)
                val notes=listOf("Monday","Tuesday","Wednesday","Thursday","Friday")
                notes.forEachIndexed { i,label ->
                    val y=310f+i*148f
                    rect(728f,y,width-792f,118f,Color.rgb(229,235,219),18f)
                    text(label,748f,y+43f,24f,ink,true)
                    rect(748f,y+64f,(width-840f)*(i+1)/5,12f,green,6f)
                }
                text("Room to grow.",732f,1165f,24f,muted)
            }
            return image
        } catch(failure:Throwable) { image.recycle();throw failure }
    }
}
