package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.ui.theme.motion
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import bot.openbot.nativeapp.ui.common.pressScale
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.protocol.ComputerControlState
import bot.openbot.nativeapp.protocol.helpLine

/**
 * Under the bot's ask for help (a sign-in, 2FA, a human check): a pill to take control of its screen, and once the
 * person holds it, a pill to hand it back so the bot carries on.
 */
@Composable
fun ControlPill(botName: String, control: ComputerControlState, enabled: Boolean, onTake: () -> Unit, onHandBack: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val m = motion
    Column(modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("control.pill")) {
        AnimatedContent(control.held, transitionSpec = { (fadeIn(m.effects()) + scaleIn(m.spatialFast(), initialScale = 0.94f)) togetherWith fadeOut(m.effectsFast()) }, label = "control") { held ->
            Column {
                if (!held) Text(
                    helpLine(botName, control.help, control.helpReason), style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp),
                )
                val source = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                Row(
                    Modifier.pressScale(source).border(1.dp, scheme.outlineVariant, RoundedCornerShape(50)).clip(RoundedCornerShape(50))
                        .background(if (held) scheme.secondaryContainer else scheme.primary)
                        .clickable(interactionSource = source, indication = androidx.compose.foundation.LocalIndication.current, enabled = enabled, role = Role.Button, onClickLabel = if (held) "Hand back" else "Take control") { if (held) onHandBack() else onTake() }
                        .padding(horizontal = 18.dp, vertical = 14.dp)
                        .testTag(if (held) "control.handBack" else "control.take"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val ink = if (held) scheme.onSecondaryContainer else scheme.onPrimary
                    Icon(if (held) Icons.AutoMirrored.Rounded.KeyboardReturn else Icons.Rounded.TouchApp, null, Modifier.size(18.dp), tint = ink)
                    Spacer(Modifier.width(8.dp))
                    Text(if (held) "Hand back to $botName" else "Take control", style = MaterialTheme.typography.labelLarge, color = ink)
                }
            }
        }
    }
}
