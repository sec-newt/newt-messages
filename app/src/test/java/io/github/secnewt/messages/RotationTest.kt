package io.github.secnewt.messages

import android.Manifest
import android.app.Application
import android.app.role.RoleManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Android rebuilds the screen when the phone turns (and when dark mode or the text size
 * changes). Whatever was showing must still be showing afterwards.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel7)
class RotationTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()

    /** A text link from another app: opens the chat with this (made-up) number. */
    private val link = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:2145550100"), app, MainActivity::class.java)
    private val chatTitle = "(214) 555-0100"

    @Before
    fun setUp() {
        shadowOf(app.getSystemService(RoleManager::class.java)).addHeldRole(RoleManager.ROLE_SMS)
        shadowOf(app).grantPermissions(
            Manifest.permission.READ_CONTACTS, Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.READ_PHONE_NUMBERS,
        )
        Robolectric.setupContentProvider(OneChatStore::class.java, "mms-sms")
    }

    /** A chat is open: its message box is on screen. */
    private fun inChat() = composeRule.onAllNodesWithText("Message").fetchSemanticsNodes().isNotEmpty()

    private val chatRow get() = composeRule.onAllNodes(hasContentDescription(chatTitle, substring = true) and hasClickAction())

    @Test
    fun theOpenChatStaysOpenWhenThePhoneTurns() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            composeRule.waitUntil(5_000) { chatRow.fetchSemanticsNodes().isNotEmpty() }
            chatRow.onFirst().performClick()
            composeRule.waitUntil(5_000) { inChat() }

            scenario.recreate()

            composeRule.waitUntil(5_000) { inChat() }
        }
    }

    @Test
    fun aChatILeftStaysClosedWhenThePhoneTurns() {
        ActivityScenario.launch<MainActivity>(link).use { scenario ->
            composeRule.waitUntil(5_000) { inChat() }
            composeRule.onNodeWithContentDescription("Back").performClick()
            composeRule.waitUntil(5_000) { chatRow.fetchSemanticsNodes().isNotEmpty() }

            scenario.recreate()

            // The link that first opened the app must not open its chat a second time.
            composeRule.waitUntil(5_000) { chatRow.fetchSemanticsNodes().isNotEmpty() }
            check(!inChat()) { "The chat came back after turning the phone" }
        }
    }

    /** A message store with one chat in it (number 42, with the made-up number above) and no messages. */
    class OneChatStore : ContentProvider() {
        override fun onCreate() = true

        override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor =
            when (uri.lastPathSegment) {
                "threadID" -> MatrixCursor(arrayOf("_id")).apply { addRow(arrayOf(42L)) }
                "canonical-addresses" -> MatrixCursor(arrayOf("_id", "address")).apply { addRow(arrayOf<Any>(1L, "2145550100")) }
                "conversations" -> MatrixCursor(arrayOf("_id", "date", "recipient_ids", "snippet")).apply {
                    addRow(arrayOf<Any>(42L, 1_700_000_000_000L, "1", "See you at six"))
                }
                else -> MatrixCursor(projection ?: arrayOf("_id"))
            }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
    }
}
