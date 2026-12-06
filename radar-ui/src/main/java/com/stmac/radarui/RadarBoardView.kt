package com.stmac.radarui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RadarBoardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val cache = TileCache(File(context.cacheDir, "osm-tiles"))
    private val bitmaps = LinkedHashMap<TileId, Bitmap>()
    private var zoom = 5
    private var scene: RadarScene? = null
    private var tileJob: Job? = null
    private var tileGen = 0
    private val sweepMatrix = Matrix()
    private var sweep: SweepGradient? = null
    private val clip = Path()
    private val dest = RectF()
    private val fastPath = Path()
    private var pathsReady = false

    private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(militaryMatrix())
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = Color.parseColor("#6648FF8A")
    }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = Color.parseColor("#3358C878")
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D7F5D0")
        textSize = dp(11f)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
        color = Color.parseColor("#E604140C")
    }
    private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bridgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#CC06140C")
    }
    private val ticker = object : Runnable {
        override fun run() {
            invalidate()
            if (isAttachedToWindow) postOnAnimation(this)
        }
    }

    fun setScene(next: RadarScene) {
        val previous = scene
        scene = next
        val same = previous != null &&
            abs(previous.latitude - next.latitude) < 8.0E-4 &&
            abs(previous.longitude - next.longitude) < 8.0E-4 &&
            abs(previous.rangeMeters - next.rangeMeters) < 500.0
        if (!same) requestTiles()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postOnAnimation(ticker)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(ticker)
        tileJob?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        sweep = null
        requestTiles()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val width = width.toFloat()
        val height = height.toFloat()
        if (width < 8f || height < 8f) return
        val cx = width / 2f
        val cy = height / 2f
        val radius = (min(width, height) / 2f) - dp(6f)
        canvas.drawColor(Color.parseColor("#07110C"))
        clip.rewind()
        clip.addCircle(cx, cy, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        drawTiles(canvas, cx, cy, radius)
        drawRings(canvas, cx, cy, radius)
        drawSweep(canvas, cx, cy, radius)
        drawBlips(canvas, cx, cy, radius)
        canvas.restore()
        labelPaint.color = Color.parseColor("#9DCCAA")
        labelPaint.textSize = dp(11f)
        canvas.drawText(if (scene == null) "尚未设定位置" else "观测点", dp(8f) + cx, dp(14f) + cy, labelPaint)
    }

    private fun drawTiles(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val current = scene ?: return
        val z = if (bitmaps.isEmpty()) TileMath.chooseZoom(current.latitude, current.rangeMeters, radius) else zoom
        val scale = radius / (current.rangeMeters / TileMath.metersPerPixel(current.latitude, z)).toFloat().coerceAtLeast(1f)
        val originX = TileMath.globalX(current.longitude, z)
        val originY = TileMath.globalY(current.latitude, z)
        for ((id, bitmap) in bitmaps) {
            if (id.z != z) continue
            val left = cx + ((id.x * 256.0 - originX) * scale).toFloat()
            val top = cy + ((id.y * 256.0 - originY) * scale).toFloat()
            val size = (scale * 256.0).toFloat()
            dest.set(left, top, left + size, top + size)
            canvas.drawBitmap(bitmap, null, dest, tilePaint)
        }
    }

    private fun drawRings(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val current = scene ?: return
        canvas.drawLine(cx - radius, cy, cx + radius, cy, crossPaint)
        canvas.drawLine(cx, cy - radius, cx, cy + radius, crossPaint)
        labelPaint.color = Color.parseColor("#8DFFB0")
        labelPaint.textSize = dp(10f)
        for (fraction in floatArrayOf(1f, 0.66f, 0.33f)) {
            canvas.drawCircle(cx, cy, radius * fraction, ringPaint)
            val meters = fraction * current.rangeMeters
            val label = if (meters >= 1000.0) {
                String.format(Locale.US, "%.0f km", meters / 1000.0)
            } else {
                "${meters.toInt()} m"
            }
            canvas.drawText(label, dp(6f) + cx, (cy - radius * fraction) + dp(12f), labelPaint)
        }
        fillPaint.color = Color.parseColor("#B6FF4A")
        canvas.drawCircle(cx, cy, dp(3f), fillPaint)
    }

    private fun drawSweep(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val gradient = sweep ?: SweepGradient(
            cx,
            cy,
            intArrayOf(4063114, -2009202806, 4063114),
            floatArrayOf(0f, 0.1f, 1f),
        ).also { sweep = it }
        val angle = ((SystemClock.uptimeMillis() % 4200) / 4200f) * 360f - 90f
        sweepMatrix.setRotate(angle, cx, cy)
        gradient.setLocalMatrix(sweepMatrix)
        beamPaint.shader = gradient
        canvas.drawCircle(cx, cy, radius, beamPaint)
        beamPaint.shader = null
    }

    private fun drawBlips(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val current = scene ?: return
        ensurePaths()
        val z = if (bitmaps.isEmpty()) TileMath.chooseZoom(current.latitude, current.rangeMeters, radius) else zoom
        val scale = radius / (current.rangeMeters / TileMath.metersPerPixel(current.latitude, z)).toFloat().coerceAtLeast(1f)
        val originX = TileMath.globalX(current.longitude, z)
        val originY = TileMath.globalY(current.latitude, z)
        val ordered = current.blips.sortedBy { if (it.kind == BlipKind.Port) 0 else 1 }
        val pad = dp(20f)
        for (blip in ordered) {
            val x = cx + ((TileMath.globalX(blip.longitude, z) - originX) * scale).toFloat()
            val y = cy + ((TileMath.globalY(blip.latitude, z) - originY) * scale).toFloat()
            if (x < cx - radius - pad || x > cx + radius + pad || y < cy - radius - pad || y > cy + radius + pad) continue
            canvas.save()
            canvas.translate(x, y)
            drawCraft(canvas, blip)
            canvas.restore()
            if (blip.kind == BlipKind.Port && blip.caption.isNotBlank()) {
                labelPaint.color = Color.parseColor("#E7F6E4")
                labelPaint.textSize = dp(11f)
                canvas.drawText(blip.caption, dp(8f) + x, y - dp(6f), labelPaint)
            }
        }
    }

    private fun drawCraft(canvas: Canvas, blip: Blip) {
        if (blip.heading != null && blip.kind != BlipKind.Port) canvas.rotate(blip.heading)
        fillPaint.color = blip.color
        when (blip.kind) {
            BlipKind.Cargo -> {
                val halfW = dp(5.5f)
                val halfH = dp(13f)
                canvas.drawRoundRect(-halfW, -halfH, halfW, halfH * 0.9f, dp(1.6f), dp(1.6f), fillPaint)
                canvas.drawRect(-halfW * 0.72f, halfH * 0.05f, halfW * 0.72f, halfH * 0.62f, bridgePaint)
            }
            BlipKind.Passenger -> {
                val halfW = dp(7f)
                val halfH = dp(13f)
                canvas.drawRoundRect(-halfW, -halfH, halfW, halfH, dp(4f), dp(4f), fillPaint)
                canvas.drawRect(-halfW * 0.55f, -halfH * 0.15f, halfW * 0.55f, halfH * 0.45f, bridgePaint)
            }
            BlipKind.Fast -> {
                canvas.drawPath(fastPath, fillPaint)
                canvas.drawPath(fastPath, strokePaint)
            }
            BlipKind.Generic -> {
                canvas.drawCircle(0f, 0f, dp(5f), fillPaint)
                canvas.drawCircle(0f, 0f, dp(5f), strokePaint)
            }
            BlipKind.Port -> {
                strokePaint.color = blip.color
                strokePaint.strokeWidth = dp(1.4f)
                canvas.drawRect(-dp(5f), -dp(5f), dp(5f), dp(5f), strokePaint)
                fillPaint.color = blip.color
                canvas.drawCircle(0f, 0f, dp(1.7f), fillPaint)
                strokePaint.color = Color.parseColor("#E604140C")
                strokePaint.strokeWidth = dp(1.2f)
            }
        }
    }

    private fun ensurePaths() {
        if (pathsReady) return
        pathsReady = true
        fastPath.moveTo(0f, -dp(14f))
        fastPath.lineTo(dp(3.2f), dp(10f))
        fastPath.lineTo(0f, dp(6f))
        fastPath.lineTo(-dp(3.2f), dp(10f))
        fastPath.close()
    }

    private fun requestTiles() {
        val current = scene ?: return
        if (width < 8 || height < 8) return
        val radius = (min(width, height) / 2f) - dp(6f)
        val cover = TileMath.cover(current.latitude, current.longitude, current.rangeMeters, radius)
        zoom = cover.firstOrNull()?.z ?: TileMath.chooseZoom(current.latitude, current.rangeMeters, radius)
        val generation = ++tileGen
        tileJob?.cancel()
        val owner = context as? LifecycleOwner ?: return
        tileJob = owner.lifecycleScope.launch {
            val fresh = LinkedHashMap<TileId, Bitmap>()
            withContext(Dispatchers.IO) {
                for (tile in cover) {
                    if (!isActive || generation != tileGen) return@withContext
                    val bitmap = cache.obtain(tile) ?: continue
                    fresh[tile] = bitmap
                    val snapshot = LinkedHashMap(fresh)
                    withContext(Dispatchers.Main) {
                        if (generation == tileGen) {
                            bitmaps.clear()
                            bitmaps.putAll(snapshot)
                            invalidate()
                        }
                    }
                }
            }
        }
    }

    private fun dp(value: Float): Float = resources.displayMetrics.density * value

    companion object {
        private fun militaryMatrix(): ColorMatrix {
            val matrix = ColorMatrix()
            matrix.setSaturation(0.2f)
            matrix.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        0.35f, 0.2f, 0.05f, 0f, 0f,
                        0.15f, 0.62f, 0.08f, 0f, 8f,
                        0.05f, 0.18f, 0.28f, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                ),
            )
            return matrix
        }
    }
}
