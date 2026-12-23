package bot.openbot.nativeapp.ui.common

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import kotlin.math.roundToInt

data class DialogAction(
    val label: String,
    val tag: String? = null,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * The app's dialog: a frosted card over the screen, which the window behind blurs where the phone can (Android 12 and
 * later, while the system allows blur), and dims everywhere.
 */
@Composable
fun GlassDialog(
    title: String,
    onDismiss: () -> Unit,
    confirm: DialogAction,
    dismiss: DialogAction? = null,
    tag: String = "dialog",
    dismissible: Boolean = true,
    scrollBody: Boolean = false,
    body: @Composable ColumnScope.() -> Unit = {},
) {
    Dialog(
        onDismissRequest = { if (dismissible) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = dismissible, dismissOnClickOutside = dismissible, usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BlurBehind()
        val tokens = LocalOpenBot.current
        val haptic = rememberHaptic()
        val shown = remember { Animatable(if (tokens.reducedMotion) 1f else 0f) }
        LaunchedEffect(tokens.reducedMotion) {
            if (tokens.reducedMotion) shown.snapTo(1f) else shown.animateTo(1f, spring(dampingRatio = 0.74f, stiffness = 520f))
        }
        if (dismissible) DismissOnBack(shown, onDismiss)
        val shape = RoundedCornerShape(32.dp)
        Box(Modifier.imePadding().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 400.dp).fillMaxWidth()
                    .graphicsLayer {
                        val p = shown.value
                        alpha = p.coerceIn(0f, 1f)
                        scaleX = 0.88f + 0.12f * p
                        scaleY = 0.88f + 0.12f * p
                    }
                    .shadow(24.dp, shape, ambientColor = tokens.glassShadow, spotColor = tokens.glassShadow)
                    .clip(shape)
                    .background(tokens.glassTint.copy(alpha = 0.97f))
                    .border(1.dp, tokens.glassBorder, shape)
                    .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 18.dp)
                    .testTag(tag),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
                val contentModifier = if (scrollBody || LocalDensity.current.fontScale > 1.3f) Modifier.weight(1f, fill = false).heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()) else Modifier.heightIn(max = 420.dp)
                Column(contentModifier, verticalArrangement = Arrangement.spacedBy(12.dp), content = body)
                Spacer(Modifier.height(2.dp))
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    if (dismiss != null) DialogButton(dismiss, strong = false) { haptic(Haptic.TAP); dismiss.onClick() }
                    DialogButton(confirm, strong = true) { haptic(if (confirm.destructive) Haptic.REJECT else Haptic.CONFIRM); confirm.onClick() }
                }
            }
        }
    }
}

@Composable
fun GlassDialog(title: String, message: String, onDismiss: () -> Unit, confirm: DialogAction, dismiss: DialogAction? = null, tag: String = "dialog") =
    GlassDialog(title, onDismiss, confirm, dismiss, tag) {
        Text(message, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

/** One line of text in a dialog, focused when it opens; [onDone] runs from the keyboard's action key. */
@Composable
fun DialogField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
    onDone: () -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val scheme = MaterialTheme.colorScheme
    OutlinedTextField(
        value, onValueChange, singleLine = true,
        placeholder = { Text(placeholder) },
        shape = RoundedCornerShape(18.dp),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
        keyboardActions = KeyboardActions(onAny = { onDone() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = scheme.surfaceContainerHighest.copy(alpha = 0.6f),
            unfocusedContainerColor = scheme.surfaceContainerHighest.copy(alpha = 0.4f),
            unfocusedBorderColor = Color.Transparent,
        ),
        modifier = modifier.fillMaxWidth().focusRequester(focus),
    )
}

@Composable
private fun DialogButton(action: DialogAction, strong: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val fill = when {
        !strong -> Color.Transparent
        action.destructive -> scheme.error
        else -> scheme.primary
    }
    val ink = when {
        !strong -> if (action.destructive) scheme.error else scheme.primary
        action.destructive -> scheme.onError
        else -> scheme.onPrimary
    }
    Box(
        Modifier.heightIn(min = 48.dp).clip(CircleShape).background(fill)
            .clickable(enabled = action.enabled, role = Role.Button, onClick = onClick)
            .graphicsLayer { alpha = if (action.enabled) 1f else 0.4f }
            .padding(horizontal = 20.dp)
            .let { m -> action.tag?.let { m.testTag(it) } ?: m },
        contentAlignment = Alignment.Center,
    ) { Text(action.label, style = MaterialTheme.typography.labelLarge, color = ink) }
}

@Composable
private fun BlurBehind() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    val radius = with(LocalDensity.current) { 28.dp.toPx() }.roundToInt()
    DisposableEffect(window) {
        window.setDimAmount(0.36f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply { blurBehindRadius = radius }
        }
        onDispose {}
    }
}
