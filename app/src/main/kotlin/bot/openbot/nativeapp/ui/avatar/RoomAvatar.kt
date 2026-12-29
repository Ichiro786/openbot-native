package bot.openbot.nativeapp.ui.avatar

import bot.openbot.nativeapp.ui.theme.tint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.ui.theme.BotColors
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.mix

/**
 * A room's face: its members' plush faces tiled in one squircle, one to four of them, the fourth tile counting the rest
 * when there are more.
 */
@Composable
fun RoomAvatar(members: List<Bot>, size: Dp, modifier: Modifier = Modifier, name: String = members.joinToString { it.name }, working: Boolean = false, room: bot.openbot.nativeapp.protocol.Room? = null) {
    if (working) {
        val lead = members.firstOrNull()?.let { BotColors.of(it.tint) } ?: MaterialTheme.colorScheme.primary
        bot.openbot.nativeapp.ui.rooms.WorkingHalo(true, lead, size) { RoomAvatar(members, size, modifier, name, working = false, room = room) }
        return
    }
    if (room != null && (room.raw["imageUrl"] != null || room.raw["icon"] != null))
        return ChannelFace(room, modifier.size(size).semantics { contentDescription = name }, size) { RoomAvatar(members, size, modifier, name) }
    val theme = LocalOpenBot.current
    val gap = (size.value / 28f).coerceAtLeast(1f).dp
    val divider = if (theme.dark) Color(0xFF0B0B0C) else Color.White
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * if (members.size > 1) .20f else .34f))
            .background(divider).semantics { contentDescription = name },
    ) {
        val shown = members.take(4)
        val extra = members.size - 3
        @Composable
        fun Cell(bot: Bot?, cell: Modifier, more: Int = 0) {
            val tint = bot?.let { BotColors.of(it.tint) } ?: MaterialTheme.colorScheme.outline
            val ground = if (theme.dark) mix(tint, Color(0xFF0B0B0C), 0.26f) else mix(tint, Color.White, 0.18f)
            Box(cell.background(ground), contentAlignment = Alignment.Center) {
                if (more > 0) Text("+$more", color = tint, fontWeight = FontWeight.Bold, fontSize = (size.value / 5f).sp)
                else PixelSprite(bot?.body, tint, Modifier.fillMaxSize(
                    when {
                        shown.size > 1 -> .80f
                        else -> BloubTileFill
                    },
                ), identity = bot?.id)
            }
        }
        when (shown.size) {
            0 -> Cell(null, Modifier.fillMaxSize())
            1 -> Cell(shown[0], Modifier.fillMaxSize())
            2 -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Cell(shown[0], Modifier.weight(1f).fillMaxHeight())
                Cell(shown[1], Modifier.weight(1f).fillMaxHeight())
            }
            3 -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Cell(shown[0], Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(gap)) {
                    Cell(shown[1], Modifier.weight(1f).fillMaxWidth())
                    Cell(shown[2], Modifier.weight(1f).fillMaxWidth())
                }
            }
            else -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Cell(shown[0], Modifier.weight(1f).fillMaxHeight())
                    Cell(shown[1], Modifier.weight(1f).fillMaxHeight())
                }
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Cell(shown[2], Modifier.weight(1f).fillMaxHeight())
                    if (members.size > 4) Cell(shown[3], Modifier.weight(1f).fillMaxHeight(), more = extra) else Cell(shown[3], Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }
}
