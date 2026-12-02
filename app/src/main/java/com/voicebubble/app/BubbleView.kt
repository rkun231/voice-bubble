package com.voicebubble.app

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 동그란 버블.
 * 회색 = 대기(마이크), 빨강 = 녹음 중(정지 표시, 소리에 맞춰 퍼짐),
 * 노랑 = 처리 중(돌아가는 고리 + X, 누르면 취소), 초록 = 입력 완료, 주황 = 클립보드에 복사함.
 */
@SuppressLint("ViewConstructor")
class BubbleView(context: Context) : View(context) {

    enum class Mode { IDLE, RECORDING, PROCESSING, DONE, COPIED }

    private val dp = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * dp
        color = 0xAAFFFFFF.toInt()
    }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val oval = RectF()
    private val path = Path()

    private var level = 0f
    private var phase = 0f
    private val ticker: ValueAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1100
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    var mode: Mode = Mode.IDLE
        set(value) {
            field = value
            if (value != Mode.RECORDING) level = 0f
            alpha = if (value == Mode.IDLE) 0.88f else 1f
            val animate = value == Mode.RECORDING || value == Mode.PROCESSING
            if (animate && !ticker.isStarted) ticker.start()
            if (!animate && ticker.isStarted) ticker.cancel()
            contentDescription = describe(value)
            invalidate()
        }

    init {
        alpha = 0.88f
        contentDescription = describe(Mode.IDLE)
    }

    /** 녹음 중 소리 크기 (0~1) */
    fun setLevel(value: Float) {
        level = level * 0.5f + value.coerceIn(0f, 1f) * 0.5f
    }

    override fun onDetachedFromWindow() {
        ticker.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        // 바깥 여백은 녹음 중 퍼지는 원이 들어갈 자리
        val r = min(width, height) / 2f / 1.45f
        val color = when (mode) {
            Mode.IDLE -> 0xFF37474F.toInt()
            Mode.RECORDING -> 0xFFE53935.toInt()
            Mode.PROCESSING -> 0xFFFBC02D.toInt()
            Mode.DONE -> 0xFF43A047.toInt()
            Mode.COPIED -> 0xFFFB8C00.toInt()
        }

        if (mode == Mode.RECORDING) {
            val grow = 0.10f + 0.30f * sqrt(level) + 0.04f * sin(phase * 2f * PI.toFloat())
            halo.color = color
            halo.alpha = 80
            canvas.drawCircle(cx, cy, r * (1f + grow), halo)
        }
        fill.color = color
        canvas.drawCircle(cx, cy, r, fill)
        canvas.drawCircle(cx, cy, r - rim.strokeWidth / 2f, rim)

        ink.color = if (mode == Mode.PROCESSING) 0xFF4E342E.toInt() else Color.WHITE
        when (mode) {
            Mode.IDLE -> drawMic(canvas, cx, cy, r)
            Mode.RECORDING -> drawStop(canvas, cx, cy, r)
            Mode.PROCESSING -> {
                drawSpinner(canvas, cx, cy, r)
                drawCross(canvas, cx, cy, r)
            }
            Mode.DONE, Mode.COPIED -> drawCheck(canvas, cx, cy, r)
        }
    }

    private fun drawMic(c: Canvas, cx: Float, cy: Float, r: Float) {
        val u = r * 1.1f / 24f
        val ox = cx - 12f * u
        val oy = cy - 12f * u
        ink.style = Paint.Style.FILL
        oval.set(ox + 9f * u, oy + 3f * u, ox + 15f * u, oy + 14f * u)
        c.drawRoundRect(oval, 3f * u, 3f * u, ink)
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = 2f * u
        oval.set(ox + 6f * u, oy + 6f * u, ox + 18f * u, oy + 17f * u)
        c.drawArc(oval, 0f, 180f, false, ink)
        c.drawLine(ox + 12f * u, oy + 17f * u, ox + 12f * u, oy + 21f * u, ink)
        c.drawLine(ox + 8.5f * u, oy + 21f * u, ox + 15.5f * u, oy + 21f * u, ink)
    }

    private fun drawStop(c: Canvas, cx: Float, cy: Float, r: Float) {
        val h = r * 0.34f
        ink.style = Paint.Style.FILL
        oval.set(cx - h, cy - h, cx + h, cy + h)
        c.drawRoundRect(oval, h * 0.3f, h * 0.3f, ink)
    }

    private fun drawSpinner(c: Canvas, cx: Float, cy: Float, r: Float) {
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = r * 0.12f
        val rr = r * 0.76f
        oval.set(cx - rr, cy - rr, cx + rr, cy + rr)
        c.drawArc(oval, phase * 360f - 90f, 100f, false, ink)
    }

    private fun drawCross(c: Canvas, cx: Float, cy: Float, r: Float) {
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = r * 0.12f
        val h = r * 0.22f
        c.drawLine(cx - h, cy - h, cx + h, cy + h, ink)
        c.drawLine(cx - h, cy + h, cx + h, cy - h, ink)
    }

    private fun drawCheck(c: Canvas, cx: Float, cy: Float, r: Float) {
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = r * 0.16f
        path.reset()
        path.moveTo(cx - r * 0.38f, cy + r * 0.02f)
        path.lineTo(cx - r * 0.10f, cy + r * 0.30f)
        path.lineTo(cx + r * 0.40f, cy - r * 0.26f)
        c.drawPath(path, ink)
    }

    private fun describe(mode: Mode): String = when (mode) {
        Mode.IDLE -> "받아쓰기 버블: 눌러서 녹음 시작"
        Mode.RECORDING -> "녹음 중: 눌러서 끝내기"
        Mode.PROCESSING -> "처리 중: 눌러서 취소"
        Mode.DONE -> "입력 완료"
        Mode.COPIED -> "클립보드에 복사함"
    }
}
