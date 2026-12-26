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
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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
 * Turning the phone must not rebuild the screen at all. Android still rebuilds it when dark
 * mode or the text size changes, or after closing the app to free memory; whatever was
 * showing must still be showing afterwards, and nothing may land in the wrong chat.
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
        .putExtra("sms_body", "On my way")
    private val otherTitle = "(469) 555-0175"
    private val chatTitle = "(214) 555-0100"

    @Before
    fun setUp() {
        shadowOf(app.getSystemService(RoleManager::class.java)).addHeldRole(RoleManager.ROLE_SMS)
        shadowOf(app).grantPermissions(
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.READ_PHONE_NUMBERS,
        )
        Robolectric.setupContentProvider(OneChatStore::class.java, "mms-sms")
    }

    /** A chat is open: its message box is on screen. */
    private fun inChat() = composeRule.onAllNodesWithText("Message").fetchSemanticsNodes().isNotEmpty()

    private fun row(title: String) = composeRule.onAllNodes(hasContentDescription(title, substring = true) and hasClickAction())
    private val chatRow get() = row(chatTitle)
    private fun showing(text: String) = composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @org.junit.After
    fun tearDown() {
        OneChatStore.hold?.countDown()
        OneChatStore.hold = null
    }

    @Test
    fun whatWasTypedInOneChatIsNeverPutBackInAnother() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        composeRule.waitUntil(5_000) { row(otherTitle).fetchSemanticsNodes().isNotEmpty() }
        row(otherTitle).onFirst().performClick()
        composeRule.waitUntil(5_000) { inChat() }
        composeRule.onNode(hasSetTextAction()).performTextInput("Running late")
        composeRule.waitUntil(5_000) { showing("Running late") }

        // The rebuilt screen is still loading its chats when a link opens a different chat.
        OneChatStore.hold = java.util.concurrent.CountDownLatch(1)
        controller.recreate()
        controller.newIntent(link)

        composeRule.waitUntil(5_000) { inChat() && showing("On my way") }
        check(showing(chatTitle)) { "The link's chat didn't open" }
        check(!showing("Running late")) { "Words typed in one chat were put back in another" }
        OneChatStore.hold?.countDown()
        controller.pause().stop().destroy()
    }

    @Test
    fun aLinksWordsAreStillThereAfterARebuild() {
        ActivityScenario.launch<MainActivity>(link).use { scenario ->
            composeRule.waitUntil(5_000) { inChat() && showing("On my way") }
            composeRule.onNodeWithContentDescription("Back").performClick()
            composeRule.waitUntil(5_000) { chatRow.fetchSemanticsNodes().isNotEmpty() }

            scenario.recreate()

            composeRule.waitUntil(5_000) { chatRow.fetchSemanticsNodes().isNotEmpty() }
            chatRow.onFirst().performClick()
            composeRule.waitUntil(5_000) { inChat() && showing("On my way") }
        }
    }

    @Test
    fun aSendThatFailsAfterARebuildKeepsItsWordsAsTheChatsDraft() {
        val controller = Robolectric.buildActivity(MainActivity::class.java, link).setup()
        val old = controller.get()
        val chat = io.github.secnewt.messages.chats.Chat(42, listOf(io.github.secnewt.messages.chats.Person("2145550100")), "", 0)
        val unreadable = io.github.secnewt.messages.chats.Attachment("content://nowhere.example/1", "notes.pdf", "application/pdf")
        // Android has thrown the old screen away by the time the send gives up.
        controller.pause().stop().destroy()

        old.send(chat, "Running late", listOf(unreadable))
        shadowOf(android.os.Looper.getMainLooper()).idle()

        org.junit.Assert.assertEquals("Running late", io.github.secnewt.messages.chats.Drafts(app).draft(42))
    }

    @Test
    fun turningThePhoneDoesNotRebuildTheScreen() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val before = controller.get()
        val sideways = android.content.res.Configuration(before.resources.configuration).apply {
            orientation = android.content.res.Configuration.ORIENTATION_LANDSCAPE
            screenWidthDp = before.resources.configuration.screenHeightDp
            screenHeightDp = before.resources.configuration.screenWidthDp
        }

        controller.configurationChange(sideways)

        check(!before.isDestroyed) { "Turning the phone rebuilt the screen" }
        controller.pause().stop().destroy()
    }

    @Test
    fun aLinksPeopleAndWordsNeverShowInAnotherChat() {
        ActivityScenario.launch<MainActivity>(link).use { scenario ->
            composeRule.waitUntil(5_000) { inChat() && showing("On my way") }
            composeRule.onNodeWithContentDescription("Back").performClick()
            composeRule.waitUntil(5_000) { row(otherTitle).fetchSemanticsNodes().isNotEmpty() }
            row(otherTitle).onFirst().performClick()
            composeRule.waitUntil(5_000) { inChat() }
            check(!showing("On my way")) { "The link's words went into another chat's message box" }

            scenario.recreate()

            // Rebuilt with the other chat open: it must come back as itself, not as the link's person.
            composeRule.waitUntil(5_000) { inChat() }
            check(showing(otherTitle) && !showing(chatTitle)) { "The chat came back under the wrong name" }
            check(!showing("On my way")) { "The link's words went into another chat's message box" }
        }
    }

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

    /** A message store with two chats in it (42 and 43, with the made-up numbers above) and no messages. */
    class OneChatStore : ContentProvider() {
        override fun onCreate() = true

        override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor {
            // A slow phone: the chat list doesn't come back until the test lets it.
            if (uri.lastPathSegment == "conversations") hold?.await(10, java.util.concurrent.TimeUnit.SECONDS)
            return rows(uri, projection)
        }

        private fun rows(uri: Uri, projection: Array<String>?): Cursor =
            when (uri.lastPathSegment) {
                "threadID" -> MatrixCursor(arrayOf("_id")).apply { addRow(arrayOf(42L)) }
                "canonical-addresses" -> MatrixCursor(arrayOf("_id", "address")).apply {
                    addRow(arrayOf<Any>(1L, "2145550100"))
                    addRow(arrayOf<Any>(2L, "4695550175"))
                }
                "conversations" -> MatrixCursor(arrayOf("_id", "date", "recipient_ids", "snippet")).apply {
                    addRow(arrayOf<Any>(42L, 1_700_000_000_000L, "1", "See you at six"))
                    addRow(arrayOf<Any>(43L, 1_600_000_000_000L, "2", "Thanks"))
                }
                else -> MatrixCursor(projection ?: arrayOf("_id"))
            }

        companion object {
            @Volatile var hold: java.util.concurrent.CountDownLatch? = null
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
    }
}
