package com.novaos.graphics

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.InputType
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.hypot

/** Draws a session's screen and turns touch, mouse and keyboard into Windows input. */
@SuppressLint("ViewConstructor")
class SessionView(context: Context, private val screen: SessionScreen) : View(context) {
    var touchpad = false
    var pointerSpeed = 1.4f

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val target = RectF()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var scope: CoroutineScope? = null
    private var cursorX = 0f
    private var cursorY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var travelled = 0f
    private var fingers = 0
    private var held = 0
    private var consumed = false
    private var scrolled = 0f

    private val longPress = Runnable {
        consumed = true
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        if (touchpad) press(LEFT) else click(RIGHT)
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        contentDescription = "Ekran programu Windows"
        setBackgroundColor(Color.BLACK)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestFocus()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { it.launch { screen.frame.collect { invalidate() } } }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPress)
        scope?.cancel()
        scope = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val bitmap = screen.frame.value?.bitmap ?: return
        val scale = minOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
        val drawnWidth = bitmap.width * scale
        val drawnHeight = bitmap.height * scale
        target.set(0f, 0f, drawnWidth, drawnHeight)
        target.offset((width - drawnWidth) / 2, (height - drawnHeight) / 2)
        canvas.drawBitmap(bitmap, null, target, paint)
    }

    fun showKeyboard() {
        requestFocus()
        context.getSystemService(InputMethodManager::class.java).showSoftInput(this, 0)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE) return mouse(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                requestFocus()
                fingers = 1
                travelled = 0f
                scrolled = 0f
                consumed = false
                lastX = event.x
                lastY = event.y
                if (!touchpad) moveTo(event.x, event.y)
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                fingers = maxOf(fingers, event.pointerCount)
                removeCallbacks(longPress)
                lastX = event.getX(0)
                lastY = event.getY(0)
            }
            MotionEvent.ACTION_MOVE -> move(event)
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                when {
                    held != 0 -> release()
                    consumed || travelled > slop -> Unit
                    fingers >= 2 -> click(RIGHT)
                    else -> click(LEFT)
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                release()
            }
        }
        return true
    }

    private fun move(event: MotionEvent) {
        val dx = event.getX(0) - lastX
        val dy = event.getY(0) - lastY
        lastX = event.getX(0)
        lastY = event.getY(0)
        travelled += hypot(dx, dy)
        if (travelled > slop) removeCallbacks(longPress)
        when {
            fingers >= 2 -> {
                scrolled += dy
                while (kotlin.math.abs(scrolled) > slop) {
                    click(if (scrolled > 0) WHEEL_UP else WHEEL_DOWN)
                    scrolled -= if (scrolled > 0) slop else -slop
                }
            }
            touchpad -> {
                val bitmap = screen.frame.value?.bitmap ?: return
                val factor = pointerSpeed * bitmap.width / target.width().coerceAtLeast(1f)
                cursorX = (cursorX + dx * factor).coerceIn(0f, bitmap.width - 1f)
                cursorY = (cursorY + dy * factor).coerceIn(0f, bitmap.height - 1f)
                send()
            }
            !consumed -> {
                if (travelled > slop && held == 0) press(LEFT)
                moveTo(event.x, event.y)
            }
        }
    }

    private fun mouse(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) requestFocus()
        held = 0
        if (event.isButtonPressed(MotionEvent.BUTTON_PRIMARY)) held = held or LEFT
        if (event.isButtonPressed(MotionEvent.BUTTON_TERTIARY)) held = held or MIDDLE
        if (event.isButtonPressed(MotionEvent.BUTTON_SECONDARY)) held = held or RIGHT
        moveTo(event.x, event.y)
        return true
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) return super.onGenericMotionEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
            click(if (event.getAxisValue(MotionEvent.AXIS_VSCROLL) > 0) WHEEL_UP else WHEEL_DOWN)
            return true
        }
        return mouse(event)
    }

    private fun moveTo(x: Float, y: Float) {
        val bitmap = screen.frame.value?.bitmap ?: return
        if (target.isEmpty) return
        cursorX = ((x - target.left) / target.width() * bitmap.width).coerceIn(0f, bitmap.width - 1f)
        cursorY = ((y - target.top) / target.height() * bitmap.height).coerceIn(0f, bitmap.height - 1f)
        send()
    }

    private fun press(button: Int) { held = held or button; send() }
    private fun release() { if (held != 0) { held = 0; send() } }
    private fun send() = screen.pointer(cursorX.toInt(), cursorY.toInt(), held)

    private fun click(button: Int) {
        screen.pointer(cursorX.toInt(), cursorY.toInt(), held or button)
        send()
    }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean = key(event, true) || super.onKeyDown(code, event)
    override fun onKeyUp(code: Int, event: KeyEvent): Boolean = key(event, false) || super.onKeyUp(code, event)

    private fun key(event: KeyEvent, down: Boolean): Boolean {
        if (event.isSystem) return false
        screen.key(Keysyms.of(event) ?: return false, down)
        return true
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(info: EditorInfo): InputConnection {
        info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        info.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_ACTION_NONE
        return Typing()
    }

    private inner class Typing : BaseInputConnection(this, false) {
        private var composing = ""

        override fun setComposingText(text: CharSequence, position: Int): Boolean {
            val kept = composing.commonPrefixWith(text.toString())
            repeat(composing.length - kept.length) { screen.tap(Keysyms.BACKSPACE) }
            type(text.toString().removePrefix(kept))
            composing = text.toString()
            return true
        }

        override fun commitText(text: CharSequence, position: Int): Boolean {
            setComposingText(text, position)
            composing = ""
            return true
        }

        override fun finishComposingText(): Boolean { composing = ""; return true }

        override fun deleteSurroundingText(before: Int, after: Int): Boolean {
            repeat(before) { screen.tap(Keysyms.BACKSPACE) }
            repeat(after) { screen.tap(Keysyms.DELETE) }
            return true
        }

        private fun type(text: String) = text.codePoints().forEach { screen.tap(Keysyms.of(it)) }
    }

    private companion object {
        const val LEFT = 1
        const val MIDDLE = 2
        const val RIGHT = 4
        const val WHEEL_UP = 8
        const val WHEEL_DOWN = 16
    }
}
