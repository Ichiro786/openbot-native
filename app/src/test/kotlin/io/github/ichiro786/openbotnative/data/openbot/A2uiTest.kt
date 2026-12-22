package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class A2uiTest {
    private val stream = """[
        {"version":"1.0","createSurface":{"surfaceId":"s","catalogId":"openbot"}},
        {"updateComponents":{"surfaceId":"s","components":[
            {"component":"Card","id":"root","child":"body"},
            {"component":"Text","id":"body","text":{"@path":"/report/title"}}]}},
        {"updateDataModel":{"surfaceId":"s","path":"/report","value":{"title":"Ready","private":"secret"}}}
    ]"""
    private fun parse(source: String) = a2ui(Json.parseToJsonElement(source))
    @Test fun projectsOnlyBoundValues() {
        val card = checkNotNull(parse(stream))
        assertTrue(card.toString().contains("Ready"))
        assertFalse(card.toString().contains("secret"))
    }
    @Test fun chartAndCustomEventAreBounded() {
        val payload = """{"customEvent":{"name":"a2ui","value":{"version":"1.0","createSurface":{"surfaceId":"s",
            "components":[{"component":"Chart","id":"root","values":[0,0.25,1]}]}}}}"""
        fun custom(raw: String) = Json.parseToJsonElement(raw).jsonObject.surfaceEvents()?.let(::a2ui)
        assertEquals(3, custom(payload)?.get("values")?.jsonArray?.size)
        assertNull(custom(payload.replace("0.25", "1.25")))
        assertNull(custom(payload.replace("Chart", "WebView")))
    }

    @Test fun rejectsUnsupportedAndUnboundedInput() {
        for (bad in listOf(
            stream.replace("Text", "WebView"), stream.replace("Text", "Script"),
            stream.replace("1.0", "2.0"), stream.replace("@path", "@call"),
            stream.replace("\"child\":\"body\"", "\"child\":\"root\""),
            stream.replace("Ready", "x".repeat(100000)),
            stream.replace("\"s\",\"components", "\"other\",\"components"),
        )) assertNull(parse(bad))
    }
}
