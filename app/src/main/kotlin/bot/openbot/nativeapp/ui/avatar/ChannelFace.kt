package bot.openbot.nativeapp.ui.avatar

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import bot.openbot.nativeapp.protocol.Room
import bot.openbot.nativeapp.ui.common.LocalTeam
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** The names that the host accepts for a channel's icon, with the closest icon of this app's own set. */
internal val channelIcons: Map<String, ImageVector> = mapOf(
    "megaphone" to Icons.Rounded.Campaign, "chart" to Icons.Rounded.BarChart, "lifebuoy" to Icons.Rounded.SupportAgent, "search" to Icons.Rounded.Search, "briefcase" to Icons.Rounded.Work,
    "code" to Icons.Rounded.Code, "globe" to Icons.Rounded.Public, "mail" to Icons.Rounded.Mail, "calendar" to Icons.Rounded.CalendarMonth, "gift" to Icons.Rounded.CardGiftcard,
    "palette" to Icons.Rounded.Palette, "brain" to Icons.Rounded.Psychology, "book" to Icons.Rounded.MenuBook, "sparkles" to Icons.Rounded.AutoAwesome, "star" to Icons.Rounded.Star,
    "zap" to Icons.Rounded.Bolt, "shield" to Icons.Rounded.Shield, "store" to Icons.Rounded.Storefront, "workflow" to Icons.Rounded.AccountTree, "card" to Icons.Rounded.CreditCard)

@Composable
internal fun ChannelIconFace(name: String, hue: Int, size: Dp, modifier: Modifier = Modifier) {
    val dark = LocalOpenBot.current.dark
    Box(modifier.size(size).clip(RoundedCornerShape(size * .34f)).background(Color.hsl(hue.coerceIn(0, 359).toFloat(), .55f, if (dark) .22f else .88f)), contentAlignment = Alignment.Center) {
        Icon(channelIcons[name] ?: Icons.Rounded.Tag, null, Modifier.size(size * .54f), tint = Color.hsl(hue.coerceIn(0, 359).toFloat(), .7f, if (dark) .72f else .36f))
    }
}

/** A channel's own picture or icon. [fallback] shows while the picture loads, and when it can't. */
@Composable
internal fun ChannelFace(room: Room, modifier: Modifier, size: Dp, fallback: @Composable () -> Unit) {
    val url = (room.raw["imageUrl"] as? JsonPrimitive)?.contentOrNull
    val icon = room.raw["icon"] as? JsonObject
    if (url == null) {
        if (icon != null) ChannelIconFace((icon["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(), (icon["hue"] as? JsonPrimitive)?.intOrNull ?: 0, size, modifier) else fallback()
        return
    }
    val peer = LocalTeam.current
    key(peer, url) {
        val image by produceState<android.graphics.Bitmap?>(null) {
            value = try {
                val bytes = peer?.channelImage(room.id)
                bytes?.let { withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(it, 0, it.size, BitmapFactory.Options().apply { inSampleSize = 2 }) } }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        }
        image?.let { Image(it.asImageBitmap(), null, modifier.clip(RoundedCornerShape(size * .34f)), contentScale = ContentScale.Crop) } ?: Box(modifier) { Box(Modifier.fillMaxSize()) { fallback() } }
    }
}
