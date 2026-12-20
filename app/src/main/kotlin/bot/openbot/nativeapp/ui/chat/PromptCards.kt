package bot.openbot.nativeapp.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.SportsCricket
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

data class PromptCard(val id: String, val label: String, val prompt: String, val icon: ImageVector)

val PROMPT_CARDS = listOf(
    PromptCard("weather", "Weather", "What's the weather in Bengaluru today?", Icons.Rounded.Cloud),
    PromptCard("scores", "Live score", "How is the India vs Australia match going?", Icons.Rounded.SportsCricket),
    PromptCard("stocks", "Stock quote", "How is Apple stock doing today?", Icons.Rounded.ShowChart),
)

@Composable
fun PromptCards(onSend: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PROMPT_CARDS.forEach { card ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { onSend(card.prompt) }
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .testTag("prompt.${card.id}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(card.icon, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(card.label, style = MaterialTheme.typography.titleMedium)
                    Text(card.prompt, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
