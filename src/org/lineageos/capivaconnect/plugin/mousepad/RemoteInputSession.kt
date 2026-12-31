// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.plugin.mousepad

import android.graphics.PointF
import android.hardware.input.InputManager
import android.hardware.input.VirtualKeyEvent
import android.hardware.input.VirtualKeyboard
import android.hardware.input.VirtualKeyboardConfig
import android.hardware.input.VirtualMouse
import android.hardware.input.VirtualMouseButtonEvent
import android.hardware.input.VirtualMouseConfig
import android.hardware.input.VirtualMouseRelativeEvent
import android.hardware.input.VirtualMouseScrollEvent
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.KeyCharacterMap
import android.view.KeyEvent
import java.io.Closeable
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import org.lineageos.capivaconnect.protocol.Packet

/**
 * One phone controlling this computer: a virtual mouse and a virtual keyboard (uinput devices made
 * by the input service, INJECT_EVENTS), so the pointer moves and shows like a real mouse's and keys
 * go where a real keyboard's would. Android 17 makes every virtual mouse name a display, so the
 * mouse names the default display (ASSOCIATE_INPUT_DEVICE_TO_DISPLAY): while the displays form a
 * topology the pointer still moves over all of them like a real mouse's. The keyboard names none,
 * so keys go to the focused window of the focused display. Runs on one thread, in packet order.
 * The screen view points at a spot of a display with [pointAt] and [dragTo].
 */
class RemoteInputSession private constructor(
    private val input: InputManager,
    private val mouse: VirtualMouse?,
    private val keyboard: VirtualKeyboard?,
    private val keys: KeySink,
    private val injected: KeySink,
    private val typer: TextTyper,
) : Closeable {
    private var isHolding = false
    private var restX = 0f
    private var restY = 0f

    /** Screen pixels the cursor moves per mouse unit (pointer speed and acceleration), as last seen. */
    private var gain = 1f
    private var lastTarget: PointF? = null

    /** Without the virtual mouse the session is no use: nothing would move. */
    val hasMouse: Boolean
        get() = mouse != null

    fun apply(packet: Packet) {
        CLICKS.filterKeys { packet.bool(it) == true }.values.forEach { it(this) }
        pressKey(packet)
        moveOrScroll(packet)
    }

    private fun click(button: Int, times: Int) = repeat(times) {
        sendButton(button, VirtualMouseButtonEvent.ACTION_BUTTON_PRESS)
        sendButton(button, VirtualMouseButtonEvent.ACTION_BUTTON_RELEASE)
    }

    /** Long press on the phone: the left button stays down until `singlerelease` (dragging). */
    private fun hold() {
        if (isHolding) return
        isHolding = true
        sendButton(VirtualMouseButtonEvent.BUTTON_PRIMARY, VirtualMouseButtonEvent.ACTION_BUTTON_PRESS)
    }

    private fun release() {
        if (!isHolding) return
        isHolding = false
        sendButton(VirtualMouseButtonEvent.BUTTON_PRIMARY, VirtualMouseButtonEvent.ACTION_BUTTON_RELEASE)
    }

    fun pressPrimary() = hold()

    fun releasePrimary() = release()

    fun clickSecondary() = click(VirtualMouseButtonEvent.BUTTON_SECONDARY, 1)

    /** Scrolls in the phone's scroll units, like the touchpad's two fingers. */
    fun scrollBy(dx: Float, dy: Float) = scroll(dx, dy)

    fun typeText(text: String) = typer.type(text)

    fun tapKey(keyCode: Int) = tap(keyCode)

    /** Back, Home and Recents: keys no keyboard layout has, so they go injected. */
    fun tapSystemKey(keyCode: Int) {
        injected.send(keyCode, isDown = true)
        injected.send(keyCode, isDown = false)
    }

    /**
     * Puts the cursor on [target] (pixels of [displayId]). The mouse only moves relatively and the
     * pointer speed and acceleration scale each move, so it moves, waits for the cursor to land,
     * learns the scale and corrects, a few times. Nothing moves when the cursor is on another display.
     */
    fun pointAt(displayId: Int, target: PointF) {
        lastTarget = target
        repeat(POINTING_TRIES) {
            val from = input.getCursorPosition(displayId) ?: return
            val dx = target.x - from.x
            val dy = target.y - from.y
            if (abs(dx) < POINTING_SLOP && abs(dy) < POINTING_SLOP) return
            val units = sendRelative(dx / gain, dy / gain)
            val to = awaitCursorMove(displayId, from) ?: return
            learnGain(units, hypot(to.x - from.x, to.y - from.y))
        }
    }

    /** While dragging: one move toward [target] with the scale learned so far, no waiting. */
    fun dragTo(displayId: Int, target: PointF) {
        val previous = lastTarget ?: return pointAt(displayId, target)
        lastTarget = target
        sendRelative((target.x - previous.x) / gain, (target.y - previous.y) / gain)
    }

    /** Sends a whole-unit relative move; returns its length in mouse units. */
    private fun sendRelative(dx: Float, dy: Float): Float {
        val stepX = dx.roundToInt()
        val stepY = dy.roundToInt()
        if (stepX == 0 && stepY == 0) return 0f
        val event = VirtualMouseRelativeEvent.Builder().setRelativeX(stepX.toFloat()).setRelativeY(stepY.toFloat()).setEventTimeNanos(now()).build()
        mouse?.sendRelativeEvent(event)
        return hypot(stepX.toFloat(), stepY.toFloat())
    }

    /** The cursor's position once it left [from], or where it is after a short wait. */
    private fun awaitCursorMove(displayId: Int, from: PointF): PointF? {
        repeat(CURSOR_POLLS) {
            SystemClock.sleep(CURSOR_POLL_MS)
            val at = input.getCursorPosition(displayId) ?: return null
            if (at.x != from.x || at.y != from.y) return at
        }
        return input.getCursorPosition(displayId)
    }

    private fun learnGain(units: Float, pixels: Float) {
        if (units < MIN_UNITS_TO_LEARN || pixels <= 0f) return
        gain = (pixels / units).coerceIn(MIN_GAIN, MAX_GAIN)
    }

    private fun sendButton(button: Int, action: Int) {
        val event = VirtualMouseButtonEvent.Builder().setButtonCode(button).setAction(action).setEventTimeNanos(now()).build()
        mouse?.sendButtonEvent(event)
    }

    private fun moveOrScroll(packet: Packet) {
        val dx = packet.float("dx")
        val dy = packet.float("dy")
        if (dx == 0f && dy == 0f) return
        MOTIONS.getValue(packet.bool("scroll") == true)(this, dx, dy)
    }

    /**
     * evdev moves in whole pixels and the input service drops the fraction, so the fractions add up
     * here: a slow finger still moves the pointer.
     */
    private fun move(dx: Float, dy: Float) {
        restX += dx
        restY += dy
        val stepX = restX.toInt()
        val stepY = restY.toInt()
        if (stepX == 0 && stepY == 0) return
        restX -= stepX
        restY -= stepY
        val event = VirtualMouseRelativeEvent.Builder().setRelativeX(stepX.toFloat()).setRelativeY(stepY.toFloat()).setEventTimeNanos(now()).build()
        mouse?.sendRelativeEvent(event)
    }

    /**
     * The content follows the fingers, as on the Linux side: fingers down scroll up. The wheel takes
     * at most one notch per event, so a fast swipe goes as several.
     */
    private fun scroll(dx: Float, dy: Float) {
        var x = -dx / SCROLL_UNITS_PER_NOTCH
        var y = dy / SCROLL_UNITS_PER_NOTCH
        while (x != 0f || y != 0f) {
            val stepX = x.coerceIn(-1f, 1f)
            val stepY = y.coerceIn(-1f, 1f)
            val event = VirtualMouseScrollEvent.Builder().setXAxisMovement(stepX).setYAxisMovement(stepY).setEventTimeNanos(now()).build()
            mouse?.sendScrollEvent(event)
            x -= stepX
            y -= stepY
        }
    }

    /** `specialKey` (1 to 32) or the text in `key`, with the modifiers the packet names held around it. */
    private fun pressKey(packet: Packet) {
        val special = packet.int("specialKey")?.let(SPECIAL_KEYS::get)
        val text = packet.string("key").orEmpty()
        if (special == null && text.isEmpty()) return
        val modifiers = MODIFIERS.filterKeys { packet.bool(it) == true }.values
        modifiers.forEach { keys.send(it, isDown = true) }
        special?.let { tap(it) } ?: typer.type(text)
        modifiers.reversed().forEach { keys.send(it, isDown = false) }
    }

    private fun tap(keyCode: Int) {
        keys.send(keyCode, isDown = true)
        keys.send(keyCode, isDown = false)
    }

    override fun close() {
        release()
        runCatching { mouse?.close() }
        runCatching { keyboard?.close() }
    }

    companion object {
        private const val TAG = "CapivaConnect/RemoteInput"
        /** Phone scroll units (finger pixels times the phone's scroll speed) per wheel notch. */
        private const val SCROLL_UNITS_PER_NOTCH = 10f

        private const val POINTING_TRIES = 5
        private const val POINTING_SLOP = 1.5f
        private const val CURSOR_POLLS = 12
        private const val CURSOR_POLL_MS = 4L
        private const val MIN_UNITS_TO_LEARN = 8f
        private const val MIN_GAIN = 0.2f
        private const val MAX_GAIN = 5f

        private val CLICKS: Map<String, (RemoteInputSession) -> Unit> =
            mapOf(
                "singleclick" to { it.click(VirtualMouseButtonEvent.BUTTON_PRIMARY, 1) },
                "doubleclick" to { it.click(VirtualMouseButtonEvent.BUTTON_PRIMARY, 2) },
                "middleclick" to { it.click(VirtualMouseButtonEvent.BUTTON_TERTIARY, 1) },
                "rightclick" to { it.click(VirtualMouseButtonEvent.BUTTON_SECONDARY, 1) },
                "singlehold" to { it.hold() },
                "singlerelease" to { it.release() },
            )

        private val MOTIONS: Map<Boolean, (RemoteInputSession, Float, Float) -> Unit> =
            mapOf(true to { session, dx, dy -> session.scroll(dx, dy) }, false to { session, dx, dy -> session.move(dx, dy) })

        private val MODIFIERS =
            mapOf(
                "ctrl" to KeyEvent.KEYCODE_CTRL_LEFT,
                "alt" to KeyEvent.KEYCODE_ALT_LEFT,
                "shift" to KeyEvent.KEYCODE_SHIFT_LEFT,
                "super" to KeyEvent.KEYCODE_META_LEFT,
            )

        /** KDE Connect's `specialKey` numbers, the same table as the Linux side (elod). */
        private val SPECIAL_KEYS: Map<Int, Int> =
            buildMap {
                putAll(
                    mapOf(
                        1 to KeyEvent.KEYCODE_DEL,
                        2 to KeyEvent.KEYCODE_TAB,
                        3 to KeyEvent.KEYCODE_ENTER,
                        4 to KeyEvent.KEYCODE_DPAD_LEFT,
                        5 to KeyEvent.KEYCODE_DPAD_UP,
                        6 to KeyEvent.KEYCODE_DPAD_RIGHT,
                        7 to KeyEvent.KEYCODE_DPAD_DOWN,
                        8 to KeyEvent.KEYCODE_PAGE_UP,
                        9 to KeyEvent.KEYCODE_PAGE_DOWN,
                        10 to KeyEvent.KEYCODE_MOVE_HOME,
                        11 to KeyEvent.KEYCODE_MOVE_END,
                        12 to KeyEvent.KEYCODE_ENTER,
                        13 to KeyEvent.KEYCODE_FORWARD_DEL,
                        14 to KeyEvent.KEYCODE_ESCAPE,
                        15 to KeyEvent.KEYCODE_SYSRQ,
                        16 to KeyEvent.KEYCODE_SCROLL_LOCK,
                        17 to KeyEvent.KEYCODE_CTRL_LEFT,
                        18 to KeyEvent.KEYCODE_ALT_LEFT,
                        19 to KeyEvent.KEYCODE_SHIFT_LEFT,
                        20 to KeyEvent.KEYCODE_META_LEFT,
                    )
                )
                for (n in 0 until 12) put(21 + n, KeyEvent.KEYCODE_F1 + n)
            }

        /**
         * The virtual keyboard's USB-style ids, only so the input reader finds its configuration
         * (device/pc keyboard/Vendor_1209_Product_c0c1.idc, `keyboard.orientationAware = 0`). A uinput
         * device is internal for the reader, and an internal keyboard without that line is tied to the
         * built-in panel: it would then name display 0 instead of none, the input service would wait a
         * minute for a keyboard with no display and give up. The same line is the default of every USB
         * keyboard, so a real device with these ids loses nothing.
         */
        private const val KEYBOARD_VENDOR_ID = 0x1209
        private const val KEYBOARD_PRODUCT_ID = 0xc0c1

        /** Builds the session; a keyboard the input service refuses falls back to injected key events. */
        fun create(input: InputManager, deviceName: String): RemoteInputSession {
            val name = deviceName.take(MAX_NAME_CHARS)
            val mouse =
                runCatching { input.createVirtualMouse(VirtualMouseConfig.Builder().setInputDeviceName("$name mouse").setAssociatedDisplayId(Display.DEFAULT_DISPLAY).build()) }
                    .onFailure { Log.e(TAG, "no virtual mouse", it) }
                    .getOrNull()
            val keyboard =
                runCatching {
                        input.createVirtualKeyboard(
                            VirtualKeyboardConfig.Builder()
                                .setInputDeviceName("$name keyboard")
                                .setVendorId(KEYBOARD_VENDOR_ID)
                                .setProductId(KEYBOARD_PRODUCT_ID)
                                .setAssociatedDisplayId(Display.INVALID_DISPLAY)
                                .setLanguageTag(VirtualKeyboardConfig.DEFAULT_LANGUAGE_TAG)
                                .setLayoutType(VirtualKeyboardConfig.DEFAULT_LAYOUT_TYPE)
                                .build()
                        )
                    }
                    .onFailure { Log.e(TAG, "no virtual keyboard, keys are injected", it) }
                    .getOrNull()
            val injected = InjectedKeySink(input)
            val keys: KeySink = keyboard?.let { VirtualKeySink(it, injected) } ?: injected
            return RemoteInputSession(input, mouse, keyboard, keys, injected, TextTyper(keys, injected))
        }

        /** uinput names hold 80 bytes; the phone's name comes first, then " keyboard". */
        private const val MAX_NAME_CHARS = 24

        private fun now(): Long = SystemClock.uptimeMillis() * 1_000_000L
    }
}

/** Where key presses go: the virtual keyboard, or injected events when there is none. */
fun interface KeySink {
    fun send(keyCode: Int, isDown: Boolean)
}

/**
 * The virtual keyboard (a US layout, like the character map [TextTyper] reads). The few keys a
 * virtual keyboard has no evdev code for (SysRq) go injected.
 */
private class VirtualKeySink(private val keyboard: VirtualKeyboard, private val injected: KeySink) : KeySink {
    override fun send(keyCode: Int, isDown: Boolean) {
        if (keyCode in INJECTED_ONLY) return injected.send(keyCode, isDown)
        val action = if (isDown) VirtualKeyEvent.ACTION_DOWN else VirtualKeyEvent.ACTION_UP
        keyboard.sendKeyEvent(VirtualKeyEvent.Builder().setKeyCode(keyCode).setAction(action).setEventTimeNanos(SystemClock.uptimeMillis() * 1_000_000L).build())
    }

    private companion object {
        val INJECTED_ONLY = setOf(KeyEvent.KEYCODE_SYSRQ)
    }
}

/** Key events injected into the focused window, with the meta state of the modifiers held now. */
private class InjectedKeySink(private val input: InputManager) : KeySink, TextSink {
    private var meta = 0

    override fun send(keyCode: Int, isDown: Boolean) {
        val bits = MODIFIER_META[keyCode] ?: 0
        meta = if (isDown) meta or bits else meta and bits.inv()
        val now = SystemClock.uptimeMillis()
        val action = if (isDown) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP
        inject(KeyEvent(now, now, action, keyCode, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_KEYBOARD))
    }

    /** Text no key makes on a US layout (accents, emoji): one event that carries the characters. */
    override fun sendText(text: String) {
        @Suppress("DEPRECATION")
        inject(KeyEvent(SystemClock.uptimeMillis(), text, KeyCharacterMap.VIRTUAL_KEYBOARD, 0))
    }

    private fun inject(event: KeyEvent) {
        runCatching { input.injectInputEvent(event, InputManager.INJECT_INPUT_EVENT_MODE_ASYNC) }
            .onFailure { Log.w("CapivaConnect/RemoteInput", "key not injected: ${it.javaClass.simpleName}") }
    }

    private companion object {
        val MODIFIER_META =
            mapOf(
                KeyEvent.KEYCODE_SHIFT_LEFT to (KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON),
                KeyEvent.KEYCODE_CTRL_LEFT to (KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON),
                KeyEvent.KEYCODE_ALT_LEFT to (KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON),
                KeyEvent.KEYCODE_META_LEFT to (KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON),
            )
    }
}

fun interface TextSink {
    fun sendText(text: String)
}

/**
 * Types text as key presses, character by character, with the virtual keyboard's character map
 * (Shift included); a character no key makes goes as text.
 */
class TextTyper(private val keys: KeySink, private val fallback: TextSink) {
    private val map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)

    fun type(text: String) {
        var index = 0
        while (index < text.length) {
            val end = text.offsetByCodePoints(index, 1)
            typeOne(text.substring(index, end))
            index = end
        }
    }

    private fun typeOne(character: String) {
        val events = map.getEvents(character.toCharArray())
        if (events == null) return fallback.sendText(character)
        events.forEach { keys.send(it.keyCode, it.action == KeyEvent.ACTION_DOWN) }
    }
}

private fun Packet.float(key: String): Float = (body.opt(key) as? Number)?.toFloat() ?: 0f
