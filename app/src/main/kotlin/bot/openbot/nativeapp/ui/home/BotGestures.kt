package bot.openbot.nativeapp.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import bot.openbot.nativeapp.protocol.Bot

internal val PinnedBotFace = 72.dp
internal val PinnedCardFace = 84.dp
internal val RowBotFace = 56.dp

internal enum class BotSwipe { Archive, Delete }

internal fun botSwipe(fromStart: Boolean, rtl: Boolean) =
    if (fromStart != rtl) BotSwipe.Archive else BotSwipe.Delete

@Composable
internal fun pressPoint(source: MutableInteractionSource): Offset? {
    var point by remember(source) { mutableStateOf<Offset?>(null) }
    LaunchedEffect(source) {
        source.interactions.collect { event ->
            if (event is PressInteraction.Press) point = event.pressPosition
            if (event is PressInteraction.Release || event is PressInteraction.Cancel) point = null
        }
    }
    return point
}

@Composable
internal fun SwipeBotRow(bot: Bot?, content: @Composable () -> Unit) {
    val home = LocalHome.current
    if (bot == null || !home.swipeBots || home.selecting) {
        content()
        return
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    val state = rememberSwipeToDismissBoxState(positionalThreshold = { it * 0.35f })
    SwipeToDismissBox(state, backgroundContent = {
        val direction = state.dismissDirection
        if (direction != SwipeToDismissBoxValue.Settled) {
            val fromStart = direction == SwipeToDismissBoxValue.StartToEnd
            val delete = botSwipe(fromStart, rtl) == BotSwipe.Delete
            val colors = MaterialTheme.colorScheme
            Box(
                Modifier.fillMaxSize().background(if (delete) colors.errorContainer else colors.secondaryContainer)
                    .padding(horizontal = 24.dp),
                contentAlignment = if (fromStart) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Icon(if (delete) Icons.Rounded.Delete else Icons.Rounded.Archive,
                    if (delete) "Delete" else "Archive")
            }
        }
    }, onDismiss = { direction ->
        when (botSwipe(direction == SwipeToDismissBoxValue.StartToEnd, rtl)) {
            BotSwipe.Archive -> home.archiveBot(bot, true)
            BotSwipe.Delete -> home.deletingBot = bot
        }
        scope.launch { state.reset() }
    }) { content() }
}
