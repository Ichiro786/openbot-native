package bot.openbot.nativeapp.ui.chat

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** How the transcript keeps clear of the glass header above it and the composer below it. */
internal object ChatInsets {
    /** Between the header and the oldest message at rest. */
    val HeaderGap = 16.dp
    val ComposerGap = 8.dp
    /** The header's rounded bottom corners; messages show in them, so the fade starts there. */
    val HeaderCorner = 32.dp
    /** Below the header's edge, where a message on its way under the glass fades out instead of being cut. */
    val Fade = 28.dp
    private val UnmeasuredHeader = 76.dp

    fun top(header: Dp, statusBar: Dp): Dp = (if (header > 0.dp) header else statusBar + UnmeasuredHeader) + HeaderGap
    fun bottom(composer: Dp): Dp = if (composer > 0.dp) composer + ComposerGap else 0.dp
}

/** What the composer's round button does. One state at a time; it never offers two. */
internal enum class ComposerAction { Send, Stop, Idle }

internal fun composerAction(working: Boolean, canSend: Boolean, savingEdit: Boolean): ComposerAction = when {
    canSend -> ComposerAction.Send
    working && !savingEdit -> ComposerAction.Stop
    else -> ComposerAction.Idle
}

/**
 * Whether messages slide to their new places. Only the person's own message makes room that way. While a reply grows,
 * a sliding message lags behind the reply's edge and the two overlap.
 */
internal fun messagesSlide(newestIsUser: Boolean, liveText: Boolean): Boolean = newestIsUser && !liveText
