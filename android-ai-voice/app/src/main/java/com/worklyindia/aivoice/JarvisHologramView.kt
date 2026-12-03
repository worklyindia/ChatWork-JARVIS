package com.worklyindia.aivoice
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.min
import kotlin.math.sin

/** Native animated holographic JARVIS face. Stylized 2D artwork, not rigged 3D. */
internal class JarvisHologramView(context: Context) : View(context) {
    enum class Mode { IDLE, LISTENING, THINKING, SPEAKING }
    @Volatile private var mode = Mode.IDLE
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val face = Path()
    private val hair = Path()
    private val bounds = RectF()
    private val startedAt = SystemClock.elapsedRealtime()

    fun setMode(next: Mode) { if (mode != next) { mode = next; invalidate() } }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val side = min(width, height).toFloat()
        if (side <= 0f) return
        val save = canvas.save()
        canvas.translate((width-side)/2f, (height-side)/2f)
        canvas.scale(side/360f, side/360f)
        val t = (SystemClock.elapsedRealtime()-startedAt)/1000f
        val current = mode
        val pulse = 0.5f + 0.5f*sin(t * if (current == Mode.LISTENING) 4.4f else 2f)
        p.style=Paint.Style.FILL; p.color=Color.rgb(7,18,34); canvas.drawCircle(180f,180f,174f,p)
        for(i in 0..7) {
            p.style=Paint.Style.STROKE; p.strokeWidth=if(i==0) 1.8f else .7f
            p.color=Color.argb((25-i*2).coerceAtLeast(8),48,205,255); canvas.drawCircle(180f,180f,54f+i*16f,p)
        }
        canvas.save(); canvas.rotate(t*13f,180f,180f)
        p.style=Paint.Style.STROKE; p.strokeWidth=2.1f; p.color=Color.argb(150,48,213,255)
        bounds.set(28f,28f,332f,332f); canvas.drawArc(bounds,202f,46f,false,p); canvas.drawArc(bounds,18f,31f,false,p)
        p.strokeWidth=1f; p.color=Color.argb(95,76,164,255); bounds.inset(8f,8f)
        canvas.drawArc(bounds,105f,30f,false,p); canvas.drawArc(bounds,285f,24f,false,p); canvas.restore()
        val shoulders=Path().apply {
            moveTo(82f,300f); cubicTo(91f,263f,126f,250f,153f,246f); lineTo(207f,246f)
            cubicTo(236f,252f,270f,268f,279f,300f); lineTo(292f,328f); lineTo(68f,328f); close()
        }
        p.style=Paint.Style.FILL; p.color=Color.argb(105,20,118,174); canvas.drawPath(shoulders,p)
        p.style=Paint.Style.STROKE; p.strokeWidth=2f; p.color=Color.argb(210,75,222,255); canvas.drawPath(shoulders,p)
        p.style=Paint.Style.FILL; p.color=Color.argb(150,24,151,203); bounds.set(151f,220f,209f,278f); canvas.drawRoundRect(bounds,18f,18f,p)
        face.reset(); face.moveTo(116f,104f); face.cubicTo(118f,66f,145f,49f,180f,49f)
        face.cubicTo(218f,49f,244f,73f,245f,111f); face.lineTo(239f,188f)
        face.cubicTo(235f,229f,211f,251f,180f,255f); face.cubicTo(149f,251f,125f,229f,121f,188f); face.close()
        p.style=Paint.Style.FILL; p.color=Color.argb(48,48,190,245); canvas.drawPath(face,p)
        p.style=Paint.Style.STROKE; p.strokeWidth=2.2f; p.color=Color.argb(235,91,226,255); canvas.drawPath(face,p)
        hair.reset(); hair.moveTo(113f,132f); hair.cubicTo(102f,79f,127f,39f,178f,39f)
        hair.cubicTo(228f,38f,258f,76f,246f,137f); hair.cubicTo(235f,118f,230f,97f,226f,84f)
        hair.cubicTo(203f,103f,165f,105f,133f,91f); hair.cubicTo(131f,111f,124f,125f,113f,132f); hair.close()
        p.style=Paint.Style.FILL; p.color=Color.argb(185,13,73,111); canvas.drawPath(hair,p)
        p.style=Paint.Style.STROKE; p.strokeWidth=2f; p.color=Color.argb(230,75,215,255); canvas.drawPath(hair,p)
        p.color=Color.argb(180,69,205,245); canvas.drawOval(107f,145f,126f,184f,p); canvas.drawOval(234f,145f,253f,184f,p)
        val phase=t%4.2f
        val blink=if(phase in 3.78f..3.98f) { val q=(phase-3.78f)/.20f; if(q<.5f) 1f-q*2f else (q-.5f)*2f } else 1f
        val eyeH=8f*blink.coerceIn(.08f,1f)
        p.style=Paint.Style.STROKE; p.strokeWidth=3f; p.strokeCap=Paint.Cap.ROUND; p.color=Color.argb(235,93,230,255)
        canvas.drawLine(137f,139f,163f,135f,p); canvas.drawLine(197f,135f,223f,139f,p)
        p.style=Paint.Style.FILL; p.color=Color.argb(235,132,245,255)
        canvas.drawOval(137f,149f+(8f-eyeH)/2f,163f,149f+(8f+eyeH)/2f,p)
        canvas.drawOval(197f,149f+(8f-eyeH)/2f,223f,149f+(8f+eyeH)/2f,p)
        p.color=Color.argb(245,7,28,48); canvas.drawCircle(150f,153f,3.1f*blink.coerceIn(.08f,1f),p); canvas.drawCircle(210f,153f,3.1f*blink.coerceIn(.08f,1f),p)
        p.style=Paint.Style.STROKE; p.strokeWidth=1.8f; p.color=Color.argb(170,91,222,255)
        val nose=Path().apply { moveTo(180f,153f); cubicTo(177f,170f,171f,184f,174f,188f); cubicTo(178f,192f,185f,192f,188f,188f) }; canvas.drawPath(nose,p)
        val mouth=if(current==Mode.SPEAKING) 3.5f+10f*(.5f+.5f*sin(t*13.5f)) else 2.2f
        p.style=Paint.Style.STROKE; p.strokeWidth=2.4f; p.strokeCap=Paint.Cap.ROUND; p.color=Color.argb(240,112,239,255)
        canvas.drawArc(160f,201f,200f,201f+mouth*2f,8f,164f,false,p)
        p.strokeWidth=.65f; p.color=Color.argb(22,100,220,255); for(y in 80..286 step 8) canvas.drawLine(102f,y.toFloat(),258f,y.toFloat(),p)
        p.style=Paint.Style.FILL; p.color=when(current) {
            Mode.LISTENING->Color.rgb(69,255,196); Mode.THINKING->Color.rgb(255,196,75)
            Mode.SPEAKING->Color.rgb(73,220,255); Mode.IDLE->Color.rgb(91,154,205)
        }
        canvas.drawCircle(180f,310f,3.5f+pulse*2f,p)
        p.color=Color.argb(210,185,232,255); p.textAlign=Paint.Align.CENTER; p.textSize=8.5f
        p.typeface=android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.BOLD)
        canvas.drawText(when(current) {
            Mode.LISTENING->"LISTENING"; Mode.THINKING->"PROCESSING"; Mode.SPEAKING->"SPEAKING"; Mode.IDLE->"JARVIS ONLINE"
        },180f,346f,p)
        canvas.restoreToCount(save)
        if(isAttachedToWindow) postInvalidateDelayed(42L)
    }
}
