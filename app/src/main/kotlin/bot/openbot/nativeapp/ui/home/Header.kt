package bot.openbot.nativeapp.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Link
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.dot
import bot.openbot.nativeapp.ui.theme.glass
import bot.openbot.nativeapp.ui.common.pressScale
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.LocalHaze

/** How a home style dresses the header's round buttons. */
enum class HeaderLook { Solid, Glass, Tonal }

private val Gap = 10.dp
private val Tall = 52.dp

/**
 * The home's top row, shared by every home style: the account (its photo once signed in), the workspace chip, and New bot.
 * The chip slides in only when there is something to say (several workspaces, or not connected); New bot gives up its word
 * for room rather than ever touching it, so long names, connection changes and the photo always keep their spacing.
 */
@Composable
fun HomeTopRow(
    look: HeaderLook,
    label: String,
    link: Link,
    places: List<Pair<String, String>>,
    active: String,
    photo: ImageBitmap?,
    fallback: ImageVector,
    switchTo: (String) -> Unit,
    addPlace: () -> Unit,
    openAccount: () -> Unit,
    createBot: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val showChip = places.size > 1 || link !is Link.Online
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val roomy = maxWidth >= 400.dp
        val wordy = look == HeaderLook.Solid && (!showChip || roomy)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Gap)) {
            CompositionLocalProvider(LocalHaze provides null) { AccountButton(look, photo, fallback, openAccount) }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                androidx.compose.animation.AnimatedVisibility(
                    showChip,
                    enter = fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) + expandHorizontally(spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow), expandFrom = Alignment.Start),
                    exit = fadeOut(spring(stiffness = Spring.StiffnessMedium)) + shrinkHorizontally(spring(stiffness = Spring.StiffnessMedium), shrinkTowards = Alignment.Start),
                ) {
                    PlaceChip(look, label, link) { menu = true }
                }
                PlaceMenu(menu, places, active, switchTo, addPlace) { menu = false }
            }
            CompositionLocalProvider(LocalHaze provides null) { NewBotButton(look, wordy, createBot) }
        }
    }
}

@Composable
private fun Modifier.dressed(look: HeaderLook): Modifier {
    val scheme = MaterialTheme.colorScheme
    return when (look) {
        HeaderLook.Glass -> glass(CircleShape)
        HeaderLook.Solid -> clip(CircleShape).background(scheme.surfaceContainerHigh)
        HeaderLook.Tonal -> clip(CircleShape).background(scheme.surfaceContainerHighest)
    }
}

/** The account's photo when signed in, else the style's own icon; opens Settings, where the account sits first. */
@Composable
fun AccountButton(look: HeaderLook, photo: ImageBitmap?, fallback: ImageVector, onClick: () -> Unit) {
    val haptic = rememberHaptic()
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(Tall).pressScale(press, 0.9f).dressed(look).clip(CircleShape)
            .clickable(press, LocalIndication.current, role = Role.Button, onClickLabel = "Account and settings") { haptic(Haptic.TAP); onClick() }
            .testTag("home.settings"),
        contentAlignment = Alignment.Center,
    ) {
        if (photo != null) Image(photo, "Your account", Modifier.size(Tall).clip(CircleShape), contentScale = ContentScale.Crop)
        else Icon(fallback, "Account and settings", tint = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun PlaceChip(look: HeaderLook, label: String, link: Link, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val outline = if (LocalOpenBot.current.dark) scheme.outlineVariant.copy(alpha = 0.35f) else Color.Transparent
    Row(
        Modifier.height(44.dp).clip(CircleShape)
            .background(if (look == HeaderLook.Tonal) scheme.surfaceContainerHighest else scheme.surfaceContainerHigh)
            .border(BorderStroke(1.dp, outline), CircleShape)
            .clickable(role = Role.Button, onClickLabel = "Switch workspace", onClick = onClick)
            .padding(start = 14.dp, end = 10.dp).animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
            .testTag("home.place"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(link.dot(), CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(4.dp))
        Icon(Icons.Rounded.UnfoldMore, null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
    }
}

/** A round + that grows its word when the row has room for it. */
@Composable
private fun NewBotButton(look: HeaderLook, wordy: Boolean, onClick: () -> Unit) {
    val haptic = rememberHaptic()
    val press = remember { MutableInteractionSource() }
    val shape = CircleShape
    Row(
        Modifier.height(Tall).pressScale(press, 0.94f)
            .let { if (look == HeaderLook.Solid) it.glass(shape, elevated = false, style = LocalOpenBot.current.home) else it.dressed(look) }
            .clip(shape)
            .clickable(press, LocalIndication.current, role = Role.Button, onClickLabel = "New bot") { haptic(Haptic.TAP); onClick() }
            .animateContentSize(spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow))
            .padding(horizontal = if (wordy) 18.dp else 14.dp)
            .testTag("home.newBot"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Add, if (wordy) null else "New bot", Modifier.size(24.dp))
        if (wordy) {
            Spacer(Modifier.width(8.dp))
            Text("New bot", style = MaterialTheme.typography.titleSmall, maxLines = 1)
        }
    }
}
