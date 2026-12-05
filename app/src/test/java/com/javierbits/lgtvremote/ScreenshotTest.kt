package com.javierbits.lgtvremote

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.javierbits.lgtvremote.ui.LgRemoteTheme
import com.javierbits.lgtvremote.ui.RemoteActions
import com.javierbits.lgtvremote.ui.RemoteScreen
import androidx.test.espresso.IdlingPolicies
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

/**
 * Renders the real Compose UI off-device (Robolectric native graphics, works on arm64)
 * and writes PNGs used for the README demo video.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun shortenIdleTimeout() {
        // The dialog window never reports idle under Robolectric; do not wait a full minute for it.
        IdlingPolicies.setMasterPolicyTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
    }

    private val actions = object : RemoteActions {
        override fun togglePower() = Unit
        override fun discover() = Unit
        override fun pair(address: String) = Unit
        override fun forget() = Unit
        override fun reconnect() = Unit
        override fun press(name: String) = Unit
        override fun movePointer(dx: Int, dy: Int) = Unit
        override fun click() = Unit
        override fun scroll(steps: Int) = Unit
        override fun insertText(text: String) = Unit
        override fun deleteCharacters(count: Int) = Unit
        override fun sendEnterKey() = Unit
        override fun submitPin(pin: String) = Unit
        override fun cancelPairing() = Unit
    }

    private val linked = RemoteState(
        link = LinkState.Linked,
        ip = "192.168.1.172",
        tvName = "OLED55C1",
        powerOn = true,
        paired = true,
        discovered = listOf("192.168.1.172"),
    )

    private fun shot(name: String, dialog: Boolean = false) {
        // Compose dialogs keep a window animation running under Robolectric; idle never settles.
        runCatching { compose.waitForIdle() }
        val dir = File("build/screenshots").apply { mkdirs() }
        val view: View = if (dialog) {
            ShadowDialog.getLatestDialog()?.window?.decorView ?: error("no dialog window")
        } else {
            compose.activity.window.decorView
        }
        if (view.width == 0 || view.height == 0) {
            view.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        }
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SCREENSHOT $name ${bitmap.width}x${bitmap.height}")
    }

    @Test
    fun dpad() {
        compose.setContent { LgRemoteTheme { RemoteScreen(state = linked, actions = actions) } }
        shot("01-dpad")
    }

    @Test
    fun numbers() {
        compose.setContent { LgRemoteTheme { RemoteScreen(state = linked, actions = actions) } }
        compose.onNodeWithText("INPUT").performClick()
        shot("02-numbers")
    }

    @Test
    fun keyboard() {
        // The text field caret blinks forever; drive the Compose clock manually.
        compose.mainClock.autoAdvance = false
        compose.setContent { LgRemoteTheme { RemoteScreen(state = linked, actions = actions) } }
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("INPUT").performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithContentDescription("Show keyboard").performClick()
        compose.mainClock.advanceTimeBy(600)
        shot("02b-keyboard")
    }

    @Test
    fun touchpad() {
        compose.setContent { LgRemoteTheme { RemoteScreen(state = linked, actions = actions) } }
        compose.onNodeWithText("TOUCHPAD").performClick()
        shot("03-touchpad")
    }

    @Test
    fun pinEntry() {
        val awaiting = linked.copy(link = LinkState.AwaitingPin, message = "Enter the PIN shown on the TV")
        // The text field caret blinks forever, so the Compose clock must be driven manually.
        compose.mainClock.autoAdvance = false
        // The dialog window never reports idle under Robolectric; the content is laid out anyway.
        runCatching { compose.setContent { LgRemoteTheme { RemoteScreen(state = awaiting, actions = actions) } } }
        compose.mainClock.advanceTimeBy(600)
        shot("04-pin", dialog = true)
    }

    @Test
    fun linkScreen() {
        compose.setContent { LgRemoteTheme { RemoteScreen(state = linked, actions = actions) } }
        compose.onAllNodesWithText("LINK")[0].performClick()
        shot("05-link")
    }
}
