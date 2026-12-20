package bot.openbot.nativeapp

import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasClickAction
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import bot.openbot.nativeapp.protocol.deleteSection
import androidx.lifecycle.Lifecycle
import kotlin.math.abs
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import bot.openbot.nativeapp.ui.chat.ComposerTags
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Pairs with the CI phone fixture (`-e pairLinkB64`), then walks home, chat, the composer and appearance in every preset. */
@RunWith(AndroidJUnit4::class)
class JourneyTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    private val link = InstrumentationRegistry.getArguments().getString("pairLinkB64")
        ?.let { String(Base64.decode(it, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)) }

    private fun has(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun await(tag: String, timeout: Long = 30_000) = rule.waitUntil(timeout) { has(tag) }
    private fun openSetting(title: String) {
        val row = hasText(title) and hasClickAction()
        tag("settings.list").performScrollToNode(row)
        rule.onNode(row).performClick()
    }

    private fun tag(tag: String): SemanticsNodeInteraction = rule.onAllNodesWithTag(tag).onFirst()

    private fun openBot(name: String) {
        rule.waitUntil(30_000) { has("tile.$name") || has("row.$name") }
        tag(if (has("tile.$name")) "tile.$name" else "row.$name").performSemanticsAction(SemanticsActions.OnClick)
        await("chat")
        await("transcript")
    }

    private fun agentPage(page: String, loaded: String, shot: String) {
        tag("agent.row.$page").performScrollTo().performClick()
        await(loaded)
        Thread.sleep(1_200)
        saveShot(shot)
        back()
        await("profile")
    }

    private fun back() {
        Espresso.closeSoftKeyboard()
        Espresso.pressBack()
        rule.waitForIdle()
    }

    /** Sets the theme, home style and conversation style to one family, each with its own control. */
    private fun usePreset(preset: String, home: String = preset, chat: String = preset) {
        tag("home.settings").performClick()
        await("settings")
        openSetting("Appearance")
        await("appearance")
        tag("theme.$preset").performScrollTo().performClick()
        tag("homestyle.$home").performScrollTo().performClick()
        tag("chatstyle.$chat").performScrollTo().performClick()
        rule.waitForIdle()
        tag("mode.Light").performScrollTo()
    }

    private fun useMode(mode: String) {
        tag("home.settings").performClick()
        await("settings")
        openSetting("Appearance")
        await("appearance")
        tag("mode.$mode").performScrollTo().performClick()
        rule.waitForIdle()
        back(); back()
        await("home")
    }

    private fun seen(tag: String) = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun text(tag: String): String = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
        ?.config?.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
    private fun typedText(tag: String): String = rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
        ?.config?.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
    private fun waitText(tag: String, what: String, timeout: Long = 45_000, ok: (String) -> Boolean) {
        try { rule.waitUntil(timeout) { ok(text(tag)) } } catch (e: Throwable) { throw AssertionError("$what; $tag reads \"${text(tag)}\"", e) }
    }
    private fun inControl() = waitText("browser.status", "this phone drives the browser") { it.startsWith("You're in control ·") }
    private fun page(): Bitmap = tag("browser.screen").captureToImage().asAndroidBitmap()

    private fun screenTexts(): Set<String> = rule.onAllNodes(hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
        .flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }.toSet()

    /** The share of pixels that changed between two captures of the page. */
    private fun changed(a: Bitmap, b: Bitmap): Double {
        if (a.width != b.width || a.height != b.height) return 1.0
        val pa = IntArray(a.width * a.height).also { a.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        val pb = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        var differ = 0
        for (i in pa.indices) {
            val x = pa[i]; val y = pb[i]
            val d = abs(Color.red(x) - Color.red(y)) + abs(Color.green(x) - Color.green(y)) + abs(Color.blue(x) - Color.blue(y))
            if (d > 48) differ++
        }
        return differ.toDouble() / pa.size
    }

    /** Where the page draws a link's blue, in the screen node's own pixels; null when there is none. */
    private fun linkAt(image: Bitmap): Offset? {
        val px = IntArray(image.width * image.height).also { image.getPixels(it, 0, image.width, 0, 0, image.width, image.height) }
        val xs = mutableListOf<Int>(); val ys = mutableListOf<Int>()
        for (i in px.indices) {
            val c = px[i]
            val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
            if (b - r > 45 && b - g > 30 && b > 90) { xs += i % image.width; ys += i / image.width }
        }
        return if (xs.size < 12) null else Offset(xs.sorted()[xs.size / 2].toFloat(), ys.sorted()[ys.size / 2].toFloat())
    }

    /**
     * The bot's real browser (the fixture's Chrome): the start page renders and keeps sending frames, typing reaches the
     * focused search field, the address bar opens a page, a tap on a link follows it, a swipe scrolls the page, the menu
     * goes back, control is handed back and taken again, and the view survives full screen, landscape and the app
     * going to the background.
     */
    private fun browser() {
        inControl()
        waitText("browser.title", "the start page loads", 60_000) { it.isNotBlank() && it != "New tab" }
        Thread.sleep(2_500)
        saveShot("21-computer-amoled")
        val first = page()
        val flat = Bitmap.createBitmap(first.width, first.height, Bitmap.Config.ARGB_8888).apply { eraseColor(first.getPixel(2, 2)) }
        assertTrue("the start page drew more than one colour", changed(first, flat) > 0.005)

        tag("browser.keyboard").performClick()
        rule.waitUntil(10_000) { seen("browser.typing") }
        val empty = page()
        tag("browser.typing").performTextInput("pixel art")
        rule.waitUntil(15_000) { changed(empty, page()) > 0.002 }
        Thread.sleep(500)
        val typed = page()
        val shown = screenTexts()
        val returnKey = tag("browser.key.enter").fetchSemanticsNode().boundsInRoot
        assertTrue("Return is in view ($returnKey)", returnKey.left >= 0f && returnKey.right <= tag("app").fetchSemanticsNode().size.width)
        tag("browser.key.enter").performClick()
        val said = mutableSetOf<String>()
        var shift = 0.0
        try {
            rule.waitUntil(45_000) {
                said += screenTexts() - shown
                shift = changed(typed, page())
                shift > 0.03
            }
        } catch (e: Throwable) {
            throw AssertionError("Return searched for what was typed (${"%.3f".format(shift)} of the page changed); the title reads \"${text("browser.title")}\", the status \"${text("browser.status")}\"; the view said ${said.ifEmpty { setOf("nothing") }}", e)
        }
        tag("browser.typing.close").performClick()
        Thread.sleep(1_500)
        saveShot("27-browser-typed")

        val results = page()
        tag("browser.addressbar").performClick()
        rule.waitUntil(10_000) { seen("browser.address") }
        val searched = typedText("browser.address")
        assertTrue("Return searched for what was typed; the address reads \"$searched\"", "pixel" in searched)
        tag("browser.address").performTextReplacement("example.com")
        tag("browser.address").performImeAction()
        waitText("browser.status", "the address bar opened example.com") { it.endsWith("example.com") }
        waitText("browser.title", "the title left Google's") { it.isNotBlank() && "Google" !in it }
        rule.waitUntil(30_000) { changed(results, page()) > 0.05 }
        Thread.sleep(2_000)
        Espresso.closeSoftKeyboard()
        rule.waitForIdle()
        saveShot("28-browser-example")

        val link = linkAt(page())
        assertTrue("example.com shows its link", link != null)
        val onExample = screenTexts()
        tag("browser.screen").performTouchInput { click(link!!) }
        val notices = mutableSetOf<String>()
        try {
            rule.waitUntil(45_000) {
                notices += screenTexts() - onExample
                text("browser.status").let { it.startsWith("You're in control ·") && !it.endsWith("example.com") }
            }
        } catch (e: Throwable) {
            val address = tag("browser.addressbar").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
            throw AssertionError("a tap at $link followed the link; browser.status reads \"${text("browser.status")}\", the title \"${text("browser.title")}\", the address \"$address\"; the view said ${notices.ifEmpty { setOf("nothing") }}", e)
        }
        val linked = text("browser.status").substringAfter("· ")

        tag("browser.addressbar").performClick()
        rule.waitUntil(10_000) { seen("browser.address") }
        tag("browser.address").performTextReplacement("en.wikipedia.org/wiki/Pixel_art")
        tag("browser.address").performImeAction()
        waitText("browser.status", "the address bar opened a page longer than the view") { it.endsWith("wikipedia.org") }
        Espresso.closeSoftKeyboard()
        Thread.sleep(3_500)
        inControl()
        val top = page()
        tag("browser.screen").performTouchInput { swipeUp(startY = bottom * 0.8f, endY = bottom * 0.3f, durationMillis = 400) }
        Thread.sleep(2_500)
        val scrolled = page()
        val moved = changed(top, scrolled)
        assertTrue("a swipe scrolled the page (${"%.3f".format(moved)} of it changed)", moved > 0.04)
        saveShot("29-browser-scrolled")

        tag("browser.screen").performTouchInput { pinch(center - Offset(60f, 0f), center + Offset(60f, 0f), center - Offset(260f, 0f), center + Offset(260f, 0f), durationMillis = 500) }
        rule.waitUntil(10_000) { seen("browser.zoom") }
        saveShot("30-browser-zoomed")
        tag("browser.zoom").performClick()
        rule.waitUntil(10_000) { !seen("browser.zoom") }

        tag("browser.menu").performClick()
        await("browser.menu.sheet")
        Thread.sleep(700)
        saveShot("31-browser-menu")
        tag("browser.menu.back").performClick()
        waitText("browser.status", "Back in the menu went back to $linked") { it.endsWith(linked) }

        tag("browser.control").performClick()
        waitText("browser.status", "Hand back left the browser to the bot") { !it.startsWith("You're in control") }
        Thread.sleep(800)
        saveShot("32-browser-handed-back")
        tag("browser.control").performClick()
        inControl()

        tag("browser.fullscreen").performClick()
        rule.waitUntil(10_000) { seen("browser.fullscreen.exit") }
        Thread.sleep(1_500)
        saveShot("33-browser-fullscreen")
        tag("browser.fullscreen.exit").performClick()
        rule.waitUntil(10_000) { seen("browser.status") }

        tag("browser.menu").performClick()
        await("browser.menu.sheet")
        tag("browser.menu.landscape").performClick()
        rule.waitUntil(15_000) { rule.activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE }
        inControl()
        Thread.sleep(2_500)
        saveShot("34-browser-landscape")
        tag("browser.menu").performClick()
        await("browser.menu.sheet")
        tag("browser.menu.landscape").performClick()
        rule.waitUntil(15_000) { rule.activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT }

        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        Thread.sleep(1_500)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        inControl()
        waitText("browser.status", "the page came back after the app returned") { it.endsWith(linked) }
        val before = page()
        Thread.sleep(300)
        assertTrue("frames arrive after returning", linkAt(before) != null)
    }

    @Test
    fun pairsThenWalksTheApp() {
        assumeTrue("needs -e pairLinkB64 from the phone fixture", link != null)
        rule.explained("journey") { walk() }
    }

    /** Pinned bots reorder by dragging; a bot and another make a room where everyone answers; @ suggests its members. */
    private fun rooms(model: AppModel) {
        val ws = model.workspace.value!!
        fun pinnedNames() = ws.state.value.bots.filter { it.pinned && !it.hidden }.map { it.name }
        val before = pinnedNames()
        assertTrue("the fixture pins three bots", before.size >= 3)
        tag("home.bot.reorder").performClick()
        await("home.reorder")
        val rowPx = 64f * rule.activity.resources.displayMetrics.density
        rule.onNodeWithTag("reorder.handle.${before[0]}").performTouchInput {
            down(center)
            repeat(30) { moveBy(Offset(0f, rowPx * 1.2f / 30f)) }
            up()
        }
        rule.waitUntil(15_000) { pinnedNames().first() != before[0] }
        assertEquals("the dragged bot moved down one place", before[0], pinnedNames()[1])
        Thread.sleep(400)
        saveShot("38-pinned-reorder")
        tag("home.reorder.done").performClick()
        rule.waitUntil(10_000) { !has("home.reorder") }
        assertEquals("a pinned bot is never listed twice", 0, rule.onAllNodesWithTag("row.${before[0]}").fetchSemanticsNodes().size)

        rule.onNodeWithTag("row.Nova").performTouchInput { longClick() }
        await("home.bot.menu")
        tag("home.bot.select").performClick()
        await("select.bar")
        waitText("select.count", "one picked") { it.startsWith("1") }
        Thread.sleep(400)
        saveShot("39-home-select")
        tag("select.room").performClick()
        await("room.new")
        tag("room.name").performTextInput("Crew")
        Espresso.closeSoftKeyboard()
        tag("room.member.Quill").performClick()
        tag("mode.everyone").performScrollTo().performClick()
        Thread.sleep(500)
        saveShot("40-new-room")
        tag("room.create").performScrollTo().performClick()
        rule.waitUntil(30_000) { ws.state.value.rooms.any { it.name == "Crew" } && !has("room.new") }
        await("chat")
        val field = rule.onNodeWithTag(ComposerTags.FIELD)
        field.performTextInput("@Qu")
        await("mention.Quill")
        Thread.sleep(400)
        saveShot("41-room-mention")
        tag("mention.Quill").performClick()
        rule.waitUntil(5_000) {
            rule.onNodeWithTag(ComposerTags.FIELD).fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty().startsWith("@Quill ")
        }
        field.performTextInput("say hi in three words")
        rule.onNodeWithTag(ComposerTags.SEND).performClick()
        rule.waitUntil(30_000) { rule.onAllNodes(hasText("say hi in three words", substring = true)).fetchSemanticsNodes().isNotEmpty() && !has("bubble.sending") }
        Espresso.closeSoftKeyboard()
        tag("chat.header").performClick()
        await("room.sheet")
        Thread.sleep(500)
        saveShot("42-room-sheet")
        back()
        rule.waitUntil(10_000) { !has("room.sheet") }
        back()
        await("home")
        rule.waitUntil(15_000) { has("room.Crew") }
        Thread.sleep(400)
        saveShot("43-home-room")

        val placeId = ws.saved.place.id
        fun layout() = runBlocking { model.homeLayout(placeId).first() }
        rule.onNodeWithTag("room.Crew").performScrollTo().performTouchInput { longClick() }
        await("home.room.menu")
        tag("home.room.pin").performClick()
        rule.waitUntil(15_000) { has("tile.room.Crew") && !has("room.Crew") }
        assertTrue("a pinned room is kept for this workspace", ws.state.value.rooms.first { it.name == "Crew" }.id in layout().pinnedRooms)
        Thread.sleep(400)
        saveShot("44-home-room-pinned")

        val loose = ws.state.value.bots.filter { !it.pinned && !it.hidden }.map { it.name }
        assertTrue("the fixture leaves two bots unpinned", loose.size >= 2)
        rule.onNodeWithTag("row.${loose[0]}").performScrollTo().performTouchInput { longClick() }
        await("home.bot.menu")
        tag("home.bot.reorder").performClick()
        await("reorder.${loose[0]}")
        val chatRowPx = 64f * rule.activity.resources.displayMetrics.density
        rule.onNodeWithTag("reorder.${loose[0]}").performScrollTo().performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 200)
            repeat(30) { moveBy(Offset(0f, chatRowPx * 1.2f / 30f)) }
            up()
        }
        rule.waitUntil(15_000) { layout().order.let { it.indexOf(loose[0].let { n -> ws.state.value.bots.first { b -> b.name == n }.id }) > it.indexOf(ws.state.value.bots.first { b -> b.name == loose[1] }.id) } }
        rule.waitForIdle()
        val head = tag("home.reorder").getBoundsInRoot()
        val first = rule.onNodeWithTag("reorder.${loose[1]}").getBoundsInRoot()
        val second = rule.onNodeWithTag("reorder.${loose[0]}").getBoundsInRoot()
        assertTrue("the rows settle in their new order, right under the header: $head $first $second", first.top >= head.bottom && first.top - head.bottom < 8.dp && (second.top - first.bottom).value in -1f..1f)
        saveShot("45-chats-reorder")
        tag("home.reorder.done").performClick()
        rule.waitUntil(10_000) { !has("home.reorder") }
        rule.onNodeWithTag("tile.room.Crew").performTouchInput { longClick() }
        await("home.room.menu")
        tag("home.room.pin").performClick()
        rule.waitUntil(15_000) { has("room.Crew") && !has("tile.room.Crew") }
    }

    /**
     * Folders: two made through the workspace's sections API, reordered by dragging (saved for this workspace, and
     * synced where the link may write UI prefs), a chat dragged from one folder into the other, then pull to refresh.
     * Leaves the workspace as it found it.
     */
    private fun folders(model: AppModel) {
        val ws = model.workspace.value!!
        val placeId = ws.saved.place.id
        val loose = ws.state.value.bots.filter { !it.pinned && !it.hidden }
        assertTrue("the fixture leaves two bots unpinned", loose.size >= 2)
        val (a, b) = loose[0] to loose[1]
        ws.moveToFolder(listOf(a.id), "Alpha")
        rule.waitUntil(15_000) { ws.state.value.bots.first { it.id == a.id }.section == "Alpha" }
        ws.moveToFolder(listOf(b.id), "Beta")
        rule.waitUntil(15_000) { ws.state.value.bots.first { it.id == b.id }.section == "Beta" }
        rule.waitUntil(15_000) { has("folder.Alpha") && has("folder.Beta") }
        try {
            fun saved() = runBlocking { model.folderOrder(placeId).first() }
            val rowPx = 64f * rule.activity.resources.displayMetrics.density
            rule.onNodeWithTag("folder.Alpha").performScrollTo().performTouchInput { longClick() }
            await("home.folder.menu")
            Thread.sleep(400)
            saveShot("52-folder-menu")
            tag("home.folder.reorder").performClick()
            await("reorder.folder.Alpha")
            rule.onNodeWithTag("reorder.folder.handle.Alpha").performTouchInput {
                down(center)
                repeat(30) { moveBy(Offset(0f, rowPx * 1.2f / 30f)) }
                up()
            }
            rule.waitUntil(15_000) { saved().let { it.indexOf("Beta") in 0 until it.indexOf("Alpha") } }
            Thread.sleep(400)
            saveShot("53-folders-reordered")
            tag("home.reorder.done").performClick()
            rule.waitUntil(10_000) { !has("home.reorder") }
            val alpha = rule.onNodeWithTag("folder.Alpha").getBoundsInRoot()
            val beta = rule.onNodeWithTag("folder.Beta").getBoundsInRoot()
            assertTrue("Beta is now listed above Alpha: $beta $alpha", beta.top < alpha.top)

            // Organize: Beta's chat, dragged down past Alpha's header, joins Alpha on the workspace.
            rule.onNodeWithTag("folder.Beta").performScrollTo().performTouchInput { longClick() }
            await("home.folder.menu")
            tag("home.folder.organize").performClick()
            await("organize.folder.Alpha")
            rule.onNodeWithTag("reorder.handle.${b.name}").performTouchInput {
                down(center)
                repeat(40) { moveBy(Offset(0f, rowPx * 1.4f / 40f)) }
                up()
            }
            rule.waitUntil(15_000) { ws.state.value.bots.first { it.id == b.id }.section == "Alpha" }
            Thread.sleep(400)
            saveShot("54-folder-organized")
            tag("home.reorder.done").performClick()
            rule.waitUntil(10_000) { !has("home.reorder") }

            // Pull to refresh re-reads the workspace and keeps the folders.
            tag("home.refresh").performTouchInput { swipeDown(startY = top + 40f, endY = top + 900f) }
            rule.waitUntil(15_000) { has("folder.Alpha") }
        } finally {
            ws.moveToFolder(listOf(a.id, b.id), null)
            rule.waitUntil(15_000) { ws.state.value.bots.filter { it.id == a.id || it.id == b.id }.all { it.section == null } }
            runBlocking {
                runCatching { ws.client!!.deleteSection("Alpha") }
                runCatching { ws.client!!.deleteSection("Beta") }
                ws.refresh()
            }
        }
    }

    private fun walk() {
        val model = ViewModelProvider(rule.activity)[AppModel::class.java]
        if (has("pair.landing")) saveShot("00-pair")
        rule.runOnUiThread { model.handleLink(link!!) }
        await("home", 60_000)
        rule.waitUntil(60_000) { has("tile.Rivet") }
        saveShot("01-home-amoled")

        openBot("Rivet")
        rule.waitUntil(30_000) { has("bubble.user") }
        saveShot("02-chat-amoled")

        val field = rule.onNodeWithTag(ComposerTags.FIELD)
        rule.openKeyboard(rule.activity, field)
        field.performTextInput("Hello from the native app")
        Thread.sleep(800)
        rule.waitForIdle()
        val before = field.getBoundsInRoot()
        rule.onNodeWithTag(ComposerTags.PLUS).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(ComposerTags.PICKER).assertIsDisplayed()
        field.assertIsFocused()
        Thread.sleep(800)
        assertTrue("the keyboard closed when + was tapped", rule.activity.imeVisible())
        assertEquals(before.top.value, field.getBoundsInRoot().top.value, 1f)
        saveShot("03-chat-picker-amoled")
        rule.onNodeWithTag(ComposerTags.PLUS).performClick()
        rule.onNodeWithTag(ComposerTags.SEND).performClick()
        rule.waitUntil(30_000) {
            rule.onAllNodes(hasText("Hello from the native app")).fetchSemanticsNodes().isNotEmpty() &&
                !has("bubble.sending")
        }
        assertTrue("the send failed", rule.onAllNodes(hasText("Not sent")).fetchSemanticsNodes().isEmpty())
        saveShot("04-chat-sent-amoled")
        Espresso.closeSoftKeyboard()
        rule.waitForIdle()
        rule.onAllNodesWithTag("bubble.bot").onFirst().performTouchInput { longClick(androidx.compose.ui.geometry.Offset(left + 90f, bottom - 60f)) }
        await("menu.actions")
        Thread.sleep(600)
        saveShot("17-hold-menu-amoled")
        tag("react.2").performClick()
        rule.waitUntil(15_000) { !has("menu") && has("reaction.chip") }
        saveShot("18-reaction-amoled")
        tag("chat.computer").performClick()
        rule.waitUntil(30_000) { seen("browser.status") || has("computer.sheet") }
        assertTrue("Rivet's computer button opens its browser", seen("browser.status"))
        try {
            browser()
        } catch (e: Throwable) {
            runCatching { saveImage("failed-browser-page", page()) }
            throw e
        }
        back()
        await("chat")
        tag("chat.more").performClick()
        await("chat.menu")
        Thread.sleep(500)
        saveShot("35-chat-menu-glass")
        tag("chat.menu.tasks").performClick()
        await("task")
        back()
        rule.waitUntil(10_000) { !has("tasks") }
        tag("chat.tasks").performClick()
        await("task")
        Thread.sleep(700)
        saveShot("26-conversations-amoled")
        back()
        rule.waitUntil(10_000) { !has("tasks") }
        tag("chat.header").performClick()
        await("profile")
        saveShot("11-profile")
        agentPage("model", "model.list", "22-agent-model")
        agentPage("instructions", "instructions.field", "23-agent-instructions")
        agentPage("memory", "agent.memory", "24-agent-memory")
        agentPage("skills", "agent.skills", "25-agent-skills")
        back()
        await("chat")
        back()
        await("home")

        tag("home.search").performClick()
        await("search")
        tag("search.field").performTextInput("hello")
        rule.waitUntil(30_000) { has("search.hit") }
        Espresso.closeSoftKeyboard()
        saveShot("12-search")
        back()
        await("home")

        rule.onNodeWithTag("tile.Rivet").performTouchInput { longClick() }
        await("home.bot.menu")
        Thread.sleep(500)
        saveShot("36-bot-menu-glass")
        rooms(model)
        folders(model)

        tag("home.settings").performClick()
        await("settings")
        saveShot("05-settings")
        openSetting("Workspaces")
        await("places")
        await("places.wakeOnOpen")
        rule.onAllNodes(hasText("Forget")).onFirst().performClick()
        await("places.forget")
        Thread.sleep(500)
        saveShot("37-forget-dialog-glass")
        rule.onNode(hasText("Cancel")).performClick()
        rule.waitUntil(10_000) { !has("places.forget") }
        assertTrue("cancelling keeps the workspace", has("places.wakeOnOpen"))
        rule.onNode(hasText("InstaBox wake")).performClick()
        await("instabox")
        await("instabox.keysPage")
        tag("instabox.enter").performScrollTo().performClick()
        tag("instabox.key").performTextInput("not-a-key")
        tag("instabox.continue").performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasText("That isn't an InstaBox API key. It starts with ibk_.")).fetchSemanticsNodes().isNotEmpty() }
        Espresso.closeSoftKeyboard()
        saveShot("47-instabox-setup")
        back()
        rule.waitUntil(10_000) { !has("instabox.key") }
        back()
        await("places")
        rule.onNode(hasText("Connection log")).performClick()
        await("connectionLog")
        rule.waitUntil(10_000) { rule.onAllNodes(hasText("Connected over", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        saveShot("48-connection-log")
        back()
        await("places")
        back()
        await("settings")
        openSetting("Providers")
        await("providers")
        await("provider.claude")
        saveShot("50-providers")
        tag("provider.claude").performClick()
        await("provider.detail")
        await("provider.check")
        tag("provider.check").performScrollTo().performClick()
        rule.waitUntil(120_000) { has("provider.note") }
        tag("provider.note").performScrollTo()
        Thread.sleep(400)
        saveShot("51-provider-checked")
        back()
        await("providers")
        back()
        await("settings")
        openSetting("Appearance")
        await("appearance")
        saveShot("06-appearance")
        back(); back()

        usePreset("Tonal")
        tag("mode.Light").performClick()
        back(); back()
        await("home")
        await("home.pinned")
        assertTrue("Tonal shows its own header", has("home.settings") && has("home.newBot"))
        saveShot("07-home-tonal")
        openBot("Rivet")
        rule.waitUntil(30_000) { has("reply.actions") }
        saveShot("08-chat-tonal")
        Espresso.closeSoftKeyboard()
        tag("composer.model").performClick()
        await("model.sheet")
        rule.waitUntil(30_000) { has("model.done") || rule.onAllNodes(hasText("Try again")).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(500)
        saveShot("49-model-sheet")
        back()
        rule.waitUntil(10_000) { !has("model.sheet") }
        back()
        await("home")

        useMode("Black")
        saveShot("13-home-tonal-black")
        openBot("Rivet")
        saveShot("14-chat-tonal-black")
        back()
        await("home")

        usePreset("Ink")
        tag("mode.Light").performClick()
        back(); back()
        await("home")
        saveShot("09-home-ink")
        openBot("Rivet")
        saveShot("10-chat-ink")
        back()
        await("home")

        usePreset("Amoled")
        tag("mode.Light").performClick()
        back(); back()
        await("home")
        saveShot("15-home-amoled-light")
        openBot("Rivet")
        saveShot("16-chat-amoled-light")
        back()
        await("home")

        useMode("Black")
        usePreset("Amoled", home = "Tonal", chat = "Ink")
        back(); back()
        await("home")
        await("home.pinned")
        saveShot("19-home-tonal-on-amoled")
        openBot("Rivet")
        saveShot("20-chat-ink-on-amoled")
        back()
        await("home")
        usePreset("Amoled")
        back(); back()
    }
}
