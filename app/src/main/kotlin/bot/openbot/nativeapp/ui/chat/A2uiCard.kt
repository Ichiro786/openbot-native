package bot.openbot.nativeapp.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.serialization.json.*

@Composable
internal fun A2uiCard(root: JsonObject, enabled: Boolean = false, submit: () -> Unit = {}) {
    Surface(Modifier.fillMaxWidth().padding(12.dp), shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(16.dp)) { Component(root, enabled, submit) }
    }
}

@Composable
private fun Component(node: JsonObject, enabled: Boolean, submit: () -> Unit) {
    val gap = Arrangement.spacedBy(8.dp)
    val text = node.text("text").orEmpty()
    when (node.text("component")) {
        "Card" -> Card { Column(Modifier.padding(12.dp), verticalArrangement = gap) {
            for (child in node.objects("children")) Component(child, enabled, submit)
        } }
        "Column", "Form" -> Column(verticalArrangement = gap) {
            for (child in node.objects("children")) Component(child, enabled, submit)
        }
        "Row" -> Row(horizontalArrangement = gap) {
            for (child in node.objects("children")) Box(Modifier.weight(1f)) { Component(child, enabled, submit) }
        }
        "Credential", "Payment", "Approval", "Choice", "Text" -> Text(text)
        "Badge" -> Badge { Text(text, Modifier.padding(4.dp)) }
        "Button" -> Button(submit, enabled = enabled) { Text("Send response") }
        "Progress" -> LinearProgressIndicator(progress = { node.getValue("value").jsonPrimitive.float })
        "Chart" -> Column(verticalArrangement = gap) {
            for (value in node.getValue("values").jsonArray) {
                Text("${(value.jsonPrimitive.float * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                LinearProgressIndicator(progress = { value.jsonPrimitive.float }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
