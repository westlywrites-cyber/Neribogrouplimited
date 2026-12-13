package com.westly.neribogroup.feature.dell

import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.westly.neribogroup.R
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val Desk = Color(0xFF1B1E20)
private val Accent = Color(0xFF7FD1C7)
private val ScreenDimText = Color(0xFF8A9498)

// The monitor is the same Dell picture the Storage room uses (room_bezel.webp, 462 x 388): 9 wide on the top and sides,
// 127 at the bottom (the chin and stand), all scaled by width / 462, so it fits the phone exactly like the Storage room.
private const val BEZEL_W = 462f
private const val BEZEL_EDGE = 9f
private const val BEZEL_FOOT = 127f

private const val ZOOM_MIN = 0.35f
private const val ZOOM_MAX = 1f
private const val ZOOM_START = 0.6f

// The Dell screen is shaped like a real company monitor (never taller than this many times its width).
private const val SCREEN_MAX_ASPECT = 0.85f

// The on-screen mouse (dell_mouse.png is 325 x 575). MOUSE_H is its biggest height; it is made smaller when the desk space
// under the monitor is smaller, so it never covers the screen. The pointer moves MOUSE_GAIN times as far as the finger,
// because the mouse is small and the screen is big.
private val MOUSE_H = 134.dp
private val MOUSE_MIN_H = 56.dp
private const val MOUSE_ASPECT = 325f / 575f
// The top part of the monitor's bottom piece that is the chin with the Dell name; the mouse stays below it.
private const val CHIN_SHARE = 0.25f
private const val MOUSE_GAIN = 2.4f

/** Sends one key press (down and up) into the app that is on the Dell screen, as a real keyboard would. */
private fun sendKey(view: View, code: Int, shift: Boolean) {
    if (!view.isFocused) view.requestFocus()
    val meta = if (shift) AndroidKeyEvent.META_SHIFT_ON or AndroidKeyEvent.META_SHIFT_LEFT_ON else 0
    val now = SystemClock.uptimeMillis()
    view.dispatchKeyEvent(
        AndroidKeyEvent(now, now, AndroidKeyEvent.ACTION_DOWN, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0)
    )
    view.dispatchKeyEvent(
        AndroidKeyEvent(now, now, AndroidKeyEvent.ACTION_UP, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0)
    )
}

/** One finger event, sent straight into the app on the Dell screen at ([x], [y]) in the window, exactly like a real touch. */
private fun sendTouch(view: View, action: Int, downTime: Long, eventTime: Long, x: Float, y: Float) {
    val props = arrayOf(MotionEvent.PointerProperties().apply {
        id = 0
        toolType = MotionEvent.TOOL_TYPE_FINGER
    })
    val coords = arrayOf(MotionEvent.PointerCoords().apply {
        this.x = x
        this.y = y
        pressure = 1f
        size = 1f
    })
    val event = MotionEvent.obtain(
        downTime, eventTime, action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
    )
    view.dispatchTouchEvent(event)
    event.recycle()
}

/** A tap at ([x], [y]): what the Enter key does at the pointer. */
private fun sendTap(view: View, x: Float, y: Float) {
    // Posted, so it runs after the key press that asked for it is finished. A touch sent while another touch (the tap on
    // the Dell key) is still being handled is dropped by Compose.
    view.post {
        val t = SystemClock.uptimeMillis()
        sendTouch(view, MotionEvent.ACTION_DOWN, t, t, x, y)
        sendTouch(view, MotionEvent.ACTION_UP, t, t + 40L, x, y)
    }
}

/**
 * A slow swipe from ([x], [y]) that moves [distance] pixels up (negative) or down (positive), ending with a short rest
 * so the page stops where the swipe ends instead of flinging on.
 */
private fun sendSwipe(view: View, x: Float, y: Float, distance: Float) {
    // Posted for the same reason as sendTap.
    view.post {
        val t = SystemClock.uptimeMillis()
        val steps = 8
        sendTouch(view, MotionEvent.ACTION_DOWN, t, t, x, y)
        for (i in 1..steps) {
            sendTouch(view, MotionEvent.ACTION_MOVE, t, t + 16L * i, x, y + distance * i / steps)
        }
        sendTouch(view, MotionEvent.ACTION_UP, t, t + 16L * steps + 120L, x, y + distance)
    }
}

/** The mouse pointer on the Dell screen, drawn at [at] (in pixels, from the top left of the screen). */
@Composable
private fun DellPointer(at: Offset) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val u = density
        val path = Path().apply {
            moveTo(at.x, at.y)
            lineTo(at.x, at.y + 17f * u)
            lineTo(at.x + 4f * u, at.y + 13.2f * u)
            lineTo(at.x + 7f * u, at.y + 20f * u)
            lineTo(at.x + 9.6f * u, at.y + 18.8f * u)
            lineTo(at.x + 6.6f * u, at.y + 12.4f * u)
            lineTo(at.x + 12f * u, at.y + 12.4f * u)
            close()
        }
        drawPath(path, Color.White)
        drawPath(path, Color.Black, style = Stroke(width = 1.3f * u))
    }
}

/**
 * The desk under the monitor, with the computer mouse on it. The mouse picture stays where it is. A finger dragged
 * anywhere on the desk moves the pointer on the screen. Tap the left button of the mouse to click, the right button to
 * go Back. Slide a finger up or down on the wheel and lift to scroll. At the bottom left of the desk there are two big
 * arrows: up and down to scroll a window, or left and right to change the page of icons on the home screen.
 * The keyboard keeps working as before.
 */
@Composable
private fun DellDesk(
    modifier: Modifier,
    mouseHeight: Dp,
    onMove: (Float, Float) -> Unit,
    onLeftClick: () -> Unit,
    onRightClick: () -> Unit,
    onWheel: (Boolean, Int) -> Unit,
    onDragEnd: () -> Unit,
    /** True when no window is open (the home screen with the icons shows). */
    onHomeScreen: Boolean,
    onScroll: (Boolean) -> Unit,
    onPage: (Int) -> Unit
) {
    val move by rememberUpdatedState(onMove)
    val leftClick by rememberUpdatedState(onLeftClick)
    val rightClick by rememberUpdatedState(onRightClick)
    val wheel by rememberUpdatedState(onWheel)
    val dragEnd by rememberUpdatedState(onDragEnd)
    val d = LocalDensity.current.density
    val mouseW = mouseHeight.value * MOUSE_ASPECT * d
    val mouseH = mouseHeight.value * d
    var desk by remember { mutableStateOf(IntSize.Zero) }
    // The mouse picture stays at the bottom right of the desk (top left corner of the picture, in pixels).
    val maxX = (desk.width - mouseW).coerceAtLeast(0f)
    val maxY = (desk.height - mouseH).coerceAtLeast(0f)
    val at = Offset((maxX - 10f * d).coerceIn(0f, maxX), (maxY - 4f * d).coerceIn(0f, maxY))
    val atNow by rememberUpdatedState(at)
    val mouseSize by rememberUpdatedState(Offset(mouseW, mouseH))

    Box(
        modifier = modifier
            .onSizeChanged { desk = it }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // The two scroll arrows (bottom left of the desk) handle their own taps.
                    if (down.position.x < 130f * d && down.position.y > size.height - 64f * d) return@awaitEachGesture
                    // Where the finger landed on the mouse picture (if it did): the wheel, a button, or the body.
                    val rx = (down.position.x - atNow.x) / mouseSize.x
                    val ry = (down.position.y - atNow.y) / mouseSize.y
                    val onMouse = rx in 0f..1f && ry in 0f..1f
                    val onWheelPart = onMouse && rx in 0.30f..0.70f && ry in 0.17f..0.45f
                    val onButtonPart = onMouse && ry in 0.15f..0.62f
                    var moved = false
                    var lastY = down.position.y
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (!moved) {
                                // Finger lifted without dragging: a click on a button of the mouse.
                                if (onButtonPart) {
                                    if (rx < 0.5f) leftClick() else rightClick()
                                }
                            } else if (onWheelPart) {
                                // Same as a real wheel: rolling it toward you scrolls the page down. The scroll is sent when
                                // the finger is lifted, because Android drops a scroll sent while this finger is still down.
                                val dy = lastY - down.position.y
                                val units = (kotlin.math.abs(dy) / (18f * d)).roundToInt().coerceIn(1, 3)
                                wheel(dy > 0f, units)
                            } else {
                                // The same lift sends a page scroll when the pointer was pushed against the top or bottom edge.
                                dragEnd()
                            }
                            break
                        }
                        val delta = change.positionChange()
                        if (!moved && (change.position - down.position).getDistance() > 6f * d) moved = true
                        if (moved) {
                            lastY = change.position.y
                            if (!onWheelPart) move(delta.x * MOUSE_GAIN, delta.y * MOUSE_GAIN)
                        }
                        change.consume()
                    }
                }
            }
    ) {
        Image(
            painter = painterResource(R.drawable.dell_mouse),
            contentDescription = "Computer mouse",
            modifier = Modifier
                .offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }
                .size(mouseHeight * MOUSE_ASPECT, mouseHeight)
        )
        Row(
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (onHomeScreen) {
                DellScrollKey("◀") { onPage(-1) }
                DellScrollKey("▶") { onPage(1) }
            } else {
                DellScrollKey("▲") { onScroll(false) }
                DellScrollKey("▼") { onScroll(true) }
            }
        }
    }
}

/** A big, easy button for scrolling a window or changing the page of icons on the Dell screen. */
@Composable
private fun DellScrollKey(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF15181A))
            .border(2.dp, Accent, RoundedCornerShape(12.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(text = label, color = Accent, fontSize = 22.sp)
    }
}

/**
 * The CEO office: a real-looking Dell monitor on the desk with a keyboard in front of it. The Dell screen is a
 * Windows-style desktop with a wallpaper, a taskbar, a Start menu and a clock, and the whole app opens in a window on it.
 * The Dell has its own power: switching it off or on never touches the Storage room servers.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DellOfficeScreen(
    shortcuts: List<DellShortcut>,
    iconTick: Int,
    /** True when the open window is back at its first screen, so there is nothing left to go back to. */
    windowAtRoot: Boolean,
    /** Gets the app ready for an icon that was opened (which section, app or social account). */
    onLaunch: (DellShortcut) -> Unit,
    /** The window was closed: forget what it had open. */
    onWindowClosed: () -> Unit,
    onExit: () -> Unit,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    DellPower.load(context)
    DellLock.load(context)
    DellWifi.load(context)

    var phase by remember { mutableStateOf(if (DellPower.isOff) DellPhase.OFF else DellPhase.ON) }
    var confirmOff by remember { mutableStateOf(false) }
    var zoom by rememberSaveable { mutableStateOf(ZOOM_START) }
    var showKeys by rememberSaveable { mutableStateOf(true) }
    var full by rememberSaveable { mutableStateOf(false) }
    var appOpen by rememberSaveable { mutableStateOf(false) }
    // The icon whose window is open (or minimised). Null means no window.
    var openKey by rememberSaveable { mutableStateOf<String?>(null) }
    val nav = remember { DellDesktopNav() }
    val openShortcut = shortcuts.firstOrNull { it.key == openKey }
    var shift by remember { mutableStateOf(false) }
    var screenOrigin by remember { mutableStateOf(Offset.Zero) }
    var screenSize by remember { mutableStateOf(IntSize.Zero) }
    // The pointer, in pixels from the top left of the Dell screen. Negative means it has not been placed yet.
    var pointer by remember { mutableStateOf(Offset(-1f, -1f)) }
    // Becomes true once the on-screen mouse is used, so the pointer also shows on the desktop (before that it only shows in a window).
    var mouseUsed by remember { mutableStateOf(false) }
    val px = LocalDensity.current.density
    val progress = remember { Animatable(0f) }
    val fullNow = full && phase == DellPhase.ON

    val view = LocalView.current
    val backOwner = LocalOnBackPressedDispatcherOwner.current

    fun closeWindow() {
        appOpen = false
        openKey = null
        onWindowClosed()
    }

    fun openWindow(item: DellShortcut) {
        onLaunch(item)
        openKey = item.key
        appOpen = true
        nav.startOpen = false
    }

    // A window opened from an icon other than Neribo Group closes by itself when Back has taken it to the start of
    // that icon's own screens (for example after Back from the Staff list).
    LaunchedEffect(windowAtRoot, appOpen, openKey) {
        if (appOpen && openKey != null && openKey != DELL_HOME_KEY && windowAtRoot) closeWindow()
    }

    // Back closes full screen, then the app window, then leaves the office. Inside the app, Back works as usual
    // because the screens of the app register their own handlers after this one.
    BackHandler {
        if (DellLock.locked || DellLock.screenOff) {
            // The lock screen and a turned-off screen ignore Back.
        } else if (nav.wifiOpen) {
            nav.wifiOpen = false
        } else if (fullNow) {
            full = false
        } else if (appOpen) {
            closeWindow()
        } else {
            onExit()
        }
    }

    // The Dell keyboard types, so the phone's own keyboard is kept away while the Dell is in front.
    val imeVisible = WindowInsets.isImeVisible
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(imeVisible) {
        if (imeVisible) keyboardController?.hide()
    }

    LaunchedEffect(phase) {
        if (phase == DellPhase.SHUTTING) {
            delay(3500L)
            phase = DellPhase.OFF
        } else if (phase == DellPhase.BOOTING) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(durationMillis = 30_000, easing = LinearEasing))
            phase = DellPhase.ON
            DellLock.touch()
        }
    }

    // While the Dell is on: every second, check if the screen should turn off (3 minutes without a touch or key)
    // or the Dell should lock (5 minutes). Powered off or starting, the Dell is always locked for when it is on again.
    LaunchedEffect(phase) {
        if (phase == DellPhase.ON) {
            while (true) {
                delay(1000L)
                DellLock.tick()
            }
        } else {
            DellLock.powerCycled()
        }
    }

    fun powerPressed() {
        if (phase == DellPhase.ON) {
            confirmOff = true
        } else if (phase == DellPhase.OFF) {
            DellPower.setOff(context, false)
            closeWindow()
            phase = DellPhase.BOOTING
        }
    }

    // Scrolls the page on the screen by about [amount] dp, down or up, with a slow swipe in the middle of the screen.
    // [units] is how many steps to scroll at once (the keyboard always uses 1; the mouse wheel can use more).
    fun scrollPage(down: Boolean, units: Int = 1) {
        if (screenSize.width == 0) return
        val h = screenSize.height.toFloat()
        val x = screenOrigin.x + screenSize.width / 2f
        // Down starts low and swipes up. Up starts higher but still inside the list (not on the window title or the page
        // header, which do not scroll) and swipes down, staying on the screen.
        val dist = minOf(110f * px * units, h * 0.65f)
        val y = if (units <= 1) screenOrigin.y + h * 0.45f else screenOrigin.y + (if (down) h * 0.85f else h * 0.3f)
        sendSwipe(view, x, y, if (down) -dist else dist)
    }

    // The arrow keys move the pointer. At the top or bottom edge of the screen they scroll the page instead.
    fun movePointer(dx: Int, dy: Int) {
        if (screenSize.width == 0) return
        val w = screenSize.width.toFloat()
        val h = screenSize.height.toFloat()
        val step = 26f * px
        val edge = 10f * px
        val x = (pointer.x + dx * step).coerceIn(0f, w - 1f)
        var y = pointer.y + dy * step
        if (dy > 0 && y > h - edge) {
            scrollPage(true)
            y = h - edge
        } else if (dy < 0 && y < edge) {
            scrollPage(false)
            y = edge
        }
        pointer = Offset(x, y.coerceIn(0f, h - 1f))
    }

    // The on-screen mouse: it moves the same pointer the arrow keys move, and clicks where that pointer is.
    // How far the mouse was pushed past the top (negative) or bottom (positive) edge of the screen in this drag,
    // and past the left (negative) or right (positive) edge.
    val edgePush = remember { FloatArray(1) }
    val edgePushX = remember { FloatArray(1) }

    // Home screen: shows the previous (-1) or next (+1) page of icons, like swiping the screen.
    fun desktopPage(step: Int) {
        val pages = maxOf(1, (shortcuts.size + DELL_PER_PAGE - 1) / DELL_PER_PAGE)
        val target = (nav.page + step).coerceIn(0, pages - 1)
        nav.page = target
        nav.selected = target * DELL_PER_PAGE
        nav.keys = false
    }

    fun mouseMove(dx: Float, dy: Float) {
        if (phase != DellPhase.ON || screenSize.width == 0 || pointer.x < 0f) return
        mouseUsed = true
        val wantY = pointer.y + dy
        val newY = wantY.coerceIn(0f, screenSize.height - 1f)
        val over = wantY - newY
        if (over == 0f) {
            edgePush[0] = 0f
        } else {
            if (edgePush[0] * over < 0f) edgePush[0] = 0f
            edgePush[0] += over
        }
        val wantX = pointer.x + dx
        val newX = wantX.coerceIn(0f, screenSize.width - 1f)
        val overX = wantX - newX
        if (overX == 0f) {
            edgePushX[0] = 0f
        } else {
            if (edgePushX[0] * overX < 0f) edgePushX[0] = 0f
            edgePushX[0] += overX
        }
        pointer = Offset(newX, newY)
    }

    // The finger left the mouse: like the keyboard arrows, pushing the pointer against the top or bottom edge scrolls the page.
    fun mouseDragEnd() {
        val push = edgePush[0]
        val pushX = edgePushX[0]
        edgePush[0] = 0f
        edgePushX[0] = 0f
        if (phase != DellPhase.ON) return
        if (!appOpen) {
            // On the home screen, pushing the pointer past the left or right edge changes the page of icons.
            if (kotlin.math.abs(pushX) > 24f * px) desktopPage(if (pushX > 0f) 1 else -1)
        } else if (kotlin.math.abs(push) > 24f * px) {
            scrollPage(push > 0f, (kotlin.math.abs(push) / (70f * px)).toInt().coerceIn(1, 3))
        }
    }

    // Two Back presses faster than the screen can redraw crash the navigation library inside the OPay window (a known bug in
    // version 2.8.0). A second Back within a third of a second is ignored.
    val lastBackAt = remember { longArrayOf(0L) }
    fun sendBack() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastBackAt[0] < 350L) return
        lastBackAt[0] = now
        backOwner?.onBackPressedDispatcher?.onBackPressed()
    }

    fun mouseLeftClick() {
        if (phase != DellPhase.ON || screenSize.width == 0 || pointer.x < 0f) return
        mouseUsed = true
        sendTap(view, screenOrigin.x + pointer.x, screenOrigin.y + pointer.y)
    }

    // The right button is Back, like Esc. On the bare desktop it only closes the Start menu (it never leaves the office).
    fun mouseRightClick() {
        if (phase != DellPhase.ON) return
        if (DellLock.locked || DellLock.screenOff) return
        if (nav.wifiOpen) nav.wifiOpen = false
        else if (appOpen) sendBack()
        else if (nav.startOpen) nav.startOpen = false
    }

    val onKey: (DellKey) -> Unit = { key ->
        if (key.kind == DellKey.POWER) {
            powerPressed()
        } else if (phase == DellPhase.ON) {
            val code = key.code
            if (DellLock.screenOff || DellLock.recentlyWoke()) {
                // The key that wakes the screen does nothing else.
            } else if (DellLock.locked) {
                // On the lock screen the keys type the PIN (digits, Backspace, Enter).
                if (key.kind != DellKey.SHIFT) DellLock.onKey(context, code)
                shift = false
            } else if (key.kind == DellKey.SHIFT) {
                shift = !shift
            } else if (!appOpen && !nav.wifiOpen && nav.handleKey(code, shortcuts.size) { index -> shortcuts.getOrNull(index)?.let { openWindow(it) } }) {
                // On the desktop the keys work the icons and the Start menu, so the screen never has to be touched.
                shift = false
            } else if (code == AndroidKeyEvent.KEYCODE_ESCAPE) {
                sendBack()
            } else if (code == AndroidKeyEvent.KEYCODE_DPAD_UP || code == AndroidKeyEvent.KEYCODE_DPAD_DOWN) {
                // Shift + Up or Down scrolls the page. Up or Down alone moves the pointer.
                if (shift) scrollPage(code == AndroidKeyEvent.KEYCODE_DPAD_DOWN)
                else movePointer(0, if (code == AndroidKeyEvent.KEYCODE_DPAD_DOWN) 1 else -1)
                shift = false
            } else if (code == AndroidKeyEvent.KEYCODE_DPAD_LEFT || code == AndroidKeyEvent.KEYCODE_DPAD_RIGHT) {
                movePointer(if (code == AndroidKeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1, 0)
                shift = false
            } else if (code == AndroidKeyEvent.KEYCODE_ENTER && !shift) {
                // Enter clicks where the pointer is. Shift + Enter sends a real Enter key to the app instead.
                if (pointer.x >= 0f) sendTap(view, screenOrigin.x + pointer.x, screenOrigin.y + pointer.y)
            } else {
                sendKey(view, code, shift)
                shift = false
            }
        }
    }

    // Only the Dell monitor and its keyboard: no office picture, no desk. The monitor takes all the room that is left
    // above the keyboard, and the keyboard is docked at the bottom, as in the Storage room.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Desk)
            // Any touch (also the taps of the Dell keyboard and the mouse) counts as activity and wakes a screen that was off.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial)
                        DellLock.touch()
                    }
                }
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF15181A)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "‹ Leave",
                    color = Accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { onExit() }.padding(horizontal = 8.dp, vertical = 8.dp)
                )
                Text(
                    text = "CEO office",
                    color = Color(0xFFD0D6D8),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "−",
                    color = Color.White,
                    fontSize = 22.sp,
                    modifier = Modifier
                        .clickable { zoom = ((Math.round(zoom * 20f) - 1) / 20f).coerceAtLeast(ZOOM_MIN) }
                        .padding(horizontal = 9.dp)
                )
                Text(
                    text = Math.round(zoom * 100f).toString() + "%",
                    color = Color(0xFFD0D6D8),
                    fontSize = 12.sp,
                    modifier = Modifier.clickable { zoom = ZOOM_START }.padding(vertical = 8.dp)
                )
                Text(
                    text = "+",
                    color = Color.White,
                    fontSize = 22.sp,
                    modifier = Modifier
                        .clickable { zoom = ((Math.round(zoom * 20f) + 1) / 20f).coerceAtMost(ZOOM_MAX) }
                        .padding(horizontal = 9.dp)
                )
                Text(
                    text = if (fullNow) "Exit full" else "Full",
                    color = Accent,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clickable { if (phase == DellPhase.ON) full = !full }
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                )
                if (!fullNow) {
                    Text(
                        text = if (showKeys) "Hide keys" else "Keys",
                        color = Accent,
                        fontSize = 13.sp,
                        modifier = Modifier.clickable { showKeys = !showKeys }.padding(horizontal = 8.dp, vertical = 8.dp)
                    )
                }
            }

            // The monitor fills this box. The mouse sits in its bottom right corner: the empty desk next to the stand.
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp)) {
                // The same sizes DellMonitor works out, to know how much desk is free under the monitor's chin.
                val k = maxWidth.value / BEZEL_W
                val footDp = (BEZEL_FOOT * k).dp
                val screenDp = minOf(maxHeight - (BEZEL_EDGE * k).dp - footDp, (maxWidth - (BEZEL_EDGE * k).dp * 2) * SCREEN_MAX_ASPECT)
                    .coerceAtLeast(60.dp)
                val monitorH = (BEZEL_EDGE * k).dp + screenDp + footDp
                val freeBelowChin = (maxHeight - monitorH) / 2 + footDp * (1f - CHIN_SHARE)
                val mouseH = minOf(MOUSE_H, freeBelowChin - 4.dp).coerceAtLeast(MOUSE_MIN_H)
                DellMonitor(
                    modifier = Modifier.fillMaxSize(),
                    phase = phase,
                    bootProgress = progress.value,
                    zoom = zoom,
                    full = fullNow,
                    pointer = if (phase == DellPhase.ON && !DellLock.screenOff && (appOpen || mouseUsed) && pointer.x >= 0f) pointer else null,
                    onScreenPlaced = { origin, size ->
                        screenOrigin = origin
                        screenSize = size
                        if (pointer.x < 0f) pointer = Offset(size.width * 0.5f, size.height * 0.4f)
                    }
                ) {
                    DellDesktop(
                        shortcuts = shortcuts,
                        nav = nav,
                        iconTick = iconTick,
                        appOpen = appOpen,
                        openShortcut = openShortcut,
                        onLaunch = { openWindow(it) },
                        onWindowShow = { appOpen = it },
                        onWindowClose = { closeWindow() },
                        onShutDown = { confirmOff = true },
                        onScreenOff = { DellLock.turnOffScreen() },
                        content = content
                    )
                }

                // The desk under the monitor (a mouse pad with the mouse and the scroll arrows).
                // Hidden together with the keyboard and in Full screen.
                if (showKeys && !fullNow) {
                    DellDesk(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(freeBelowChin.coerceAtLeast(MOUSE_MIN_H + 8.dp)),
                        mouseHeight = mouseH,
                        onMove = { dx, dy -> mouseMove(dx, dy) },
                        onLeftClick = { mouseLeftClick() },
                        onRightClick = { mouseRightClick() },
                        onWheel = { down, units -> if (phase == DellPhase.ON) scrollPage(down, units) },
                        onDragEnd = { mouseDragEnd() },
                        onHomeScreen = !appOpen,
                        onScroll = { down -> if (phase == DellPhase.ON) scrollPage(down, 2) },
                        onPage = { step -> if (phase == DellPhase.ON) desktopPage(step) }
                    )
                }
            }

            if (showKeys && !fullNow) {
                Box(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    DellKeyboard(
                        enabled = phase == DellPhase.ON,
                        shiftOn = shift,
                        onKey = onKey
                    )
                }
            }
        }
    }

    if (confirmOff) {
        AlertDialog(
            onDismissRequest = { confirmOff = false },
            title = { Text("Shut down the Dell?") },
            text = { Text("Only this Dell is switched off. The Storage room servers keep running.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmOff = false
                    DellPower.setOff(context, true)
                    closeWindow()
                    full = false
                    phase = DellPhase.SHUTTING
                }) { Text("Shut down") }
            },
            dismissButton = {
                TextButton(onClick = { confirmOff = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun DellMonitor(
    modifier: Modifier,
    phase: DellPhase,
    bootProgress: Float,
    zoom: Float,
    full: Boolean,
    pointer: Offset?,
    onScreenPlaced: (Offset, IntSize) -> Unit,
    desktop: @Composable () -> Unit
) {
    val bezel = ImageBitmap.imageResource(R.drawable.room_bezel)
    // Where the screen is in the window, so the pointer and the swipes land on the right place.
    val placed = Modifier.onGloballyPositioned { onScreenPlaced(it.positionInRoot(), it.size) }
    BoxWithConstraints(modifier = modifier) {
        if (full) {
            Box(modifier = Modifier.fillMaxSize().then(placed).background(Color.Black)) {
                DellScreenContent(phase, bootProgress, zoom, desktop)
                if (pointer != null) DellPointer(pointer)
            }
        } else {
            // The frame spans the phone width. The screen is shaped like a real company Dell: as tall as the room allows,
            // but never taller than SCREEN_MAX_ASPECT times its width. Anything left over is empty space around the monitor.
            val k = maxWidth.value / BEZEL_W
            val edge = (BEZEL_EDGE * k).dp
            val foot = (BEZEL_FOOT * k).dp
            val screenW = maxWidth - edge * 2
            val screenH = minOf(maxHeight - edge - foot, screenW * SCREEN_MAX_ASPECT).coerceAtLeast(60.dp)
            Box(
                modifier = Modifier
                    .size(maxWidth, edge + screenH + foot)
                    .align(Alignment.Center)
                    .drawBehind { drawBezel(bezel, BEZEL_EDGE * k * density, BEZEL_FOOT * k * density) }
                    .padding(start = edge, end = edge, top = edge, bottom = foot)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(placed)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black)
                ) {
                    DellScreenContent(phase, bootProgress, zoom, desktop)
                    if (pointer != null) DellPointer(pointer)
                }
            }
        }
    }
}

/** What the monitor shows for each power phase: the desktop (with the lock screen or a black screen over it), the shutting down screen, the boot logo, or black. */
@Composable
private fun DellScreenContent(phase: DellPhase, bootProgress: Float, zoom: Float, desktop: @Composable () -> Unit) {
    when (phase) {
        DellPhase.ON -> Box(modifier = Modifier.fillMaxSize()) {
            ScaledDesktop(zoom, desktop)
            // The desktop stays underneath, so an open window is exactly as it was when the PIN is typed.
            if (DellLock.locked) ScaledDesktop(zoom) { DellLockScreen() }
            if (DellLock.screenOff) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                )
            }
        }
        DellPhase.SHUTTING -> Column(
            modifier = Modifier.fillMaxSize().background(Color(0xFF0B57D0)),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CircularProgressIndicator(color = Color.White, modifier = Modifier.size(34.dp), strokeWidth = 3.dp)
            Spacer(modifier = Modifier.height(14.dp))
            Text("Shutting down…", color = Color.White, fontSize = 16.sp)
        }
        DellPhase.BOOTING -> Column(
            modifier = Modifier.fillMaxSize().background(Color.Black),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                painter = painterResource(R.drawable.dell_logo),
                contentDescription = null,
                modifier = Modifier.size(96.dp)
            )
            Spacer(modifier = Modifier.height(22.dp))
            CircularProgressIndicator(color = Color.White, modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            Spacer(modifier = Modifier.height(10.dp))
            Text("Starting Windows…", color = Color.White, fontSize = 13.sp)
        }
        DellPhase.OFF -> Box(modifier = Modifier.fillMaxSize())
    }
}

/** Draws the 8 border pieces of the monitor picture (5 left, 3 top, 3 right, 127 bottom); the middle is left empty for the screen. Same as the Storage room. */
private fun DrawScope.drawBezel(image: ImageBitmap, edgePx: Float, footPx: Float) {
    val w = size.width.toInt()
    val h = size.height.toInt()
    val e = edgePx.toInt()
    val f = footPx.toInt()
    fun piece(sx: Int, sy: Int, sw: Int, sh: Int, dx: Int, dy: Int, dw: Int, dh: Int) {
        if (dw <= 0 || dh <= 0) return
        drawImage(image, IntOffset(sx, sy), IntSize(sw, sh), IntOffset(dx, dy), IntSize(dw, dh))
    }
    piece(0, 0, 5, 3, 0, 0, e, e)
    piece(5, 0, 454, 3, e, 0, w - 2 * e, e)
    piece(459, 0, 3, 3, w - e, 0, e, e)
    piece(0, 3, 5, 258, 0, e, e, h - e - f)
    piece(459, 3, 3, 258, w - e, e, e, h - e - f)
    piece(0, 261, 5, 127, 0, h - f, e, f)
    piece(5, 261, 454, 127, e, h - f, w - 2 * e, f)
    piece(459, 261, 3, 127, w - e, h - f, e, f)
}

/**
 * The desktop is laid out on a bigger "monitor" and shrunk to fit the picture of the screen, the way a monitor shows
 * more than a phone does; − and + above the monitor change how much fits. Touches still work.
 */
@Composable
private fun ScaledDesktop(zoom: Float, desktop: @Composable () -> Unit) {
    // The desktop is measured at a bigger size (screen size / zoom) and drawn shrunk from the top left corner, so it
    // always starts exactly at the top left of the screen and covers all of it.
    Layout(
        content = { desktop() },
        modifier = Modifier.fillMaxSize().clipToBounds()
    ) { measurables, constraints ->
        val w = (constraints.maxWidth / zoom).roundToInt()
        val h = (constraints.maxHeight / zoom).roundToInt()
        val placeables = measurables.map { it.measure(Constraints.fixed(w, h)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.forEach {
                it.placeWithLayer(0, 0) {
                    scaleX = zoom
                    scaleY = zoom
                    transformOrigin = TransformOrigin(0f, 0f)
                }
            }
        }
    }
}
