package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class DashboardTest {
    private val calls = mutableListOf<JsonObject>()
    private fun session(vararg results: String): IntegrationSession {
        val bodies = results.iterator()
        return IntegrationSession(OpenBotRpc { _, payload, _ ->
            calls += payload.jsonObject
            Json.parseToJsonElement("""{"status":200,"body":${bodies.next()}}""")
        }, dashboardExtras)
    }

    @Test fun everyKindOfCardIsRead() = runTest {
        val board = session("""{"revision":3,"tabs":[{"id":"t","name":"Sales"}],"cards":[
            {"id":"a","agentId":"x","title":"Orders","cols":1,"rows":1,"updatedAt":"2026-12-29T10:00:00.000Z","tabId":"t","refresh":{"everySeconds":3600,"failure":"timeout"},
             "body":{"kind":"stat","value":"12","change":{"text":"+3","direction":"up","tone":"bad"},"trend":[1,2,3.5],"sparkline":{"variant":"bar"},"progress":{"value":12,"max":20,"shape":"ring"}}},
            {"id":"b","agentId":"x","title":"Plan","cols":2,"rows":2,"updatedAt":"2026-12-29T10:00:00.000Z","body":{"kind":"chart","source":"type: bar\nDay,Sales\nMon,3\nTue,4"},"buttons":[{"label":"Go","message":"Do it","place":"bottom","primary":true}]},
            {"id":"c","agentId":"x","title":"Two","cols":2,"rows":1,"updatedAt":"2026-12-29T10:00:00.000Z","body":{"kind":"numbers","items":[{"value":"1","label":"One"}]}},
            {"id":"d","agentId":"x","title":"New","cols":2,"rows":1,"updatedAt":"2026-12-29T10:00:00.000Z","body":{"kind":"later","text":"words"}}]}""").dashboard()
        val stat = board.cards[0].body as CardBody.Stat
        assertEquals(listOf(1.0, 2.0, 3.5), stat.trend); assertEquals(false, stat.good); assertEquals(20.0, stat.most, 0.0); assertTrue(stat.ring)
        assertEquals("timeout", board.cards[0].failure)
        assertEquals(ChartType.Bar, (board.cards[1].body as CardBody.Chart).spec!!.type)
        assertTrue(board.cards[1].buttons.single().primary)
        assertEquals("words", (board.cards[3].body as CardBody.Text).text)
        assertEquals(listOf("t" to "Sales"), board.tabs)
    }

    @Test fun pagesTellTheListFromTheText() = runTest {
        val row = """"id":"p","agentId":"x","title":"Week","updatedAt":"2026-12-29T10:00:00.000Z","publicUrl":"https://x.example/p","publishedAt":"2026-12-28T10:00:00.000Z","protected":true"""
        val peer = session("""{"revision":1,"mainPageId":"p","canPublish":true,"pages":[{$row,"html":true}]}""", """{"page":{$row,"html":"<b>Hi</b>"}}""", """{"page":null}""", """{"revision":2,"pages":[]}""")
        val pages = peer.dashPages()
        assertTrue(pages.pages.single().isHtml); assertNull(pages.pages.single().html); assertTrue(pages.canPublish)
        assertEquals("<b>Hi</b>", peer.dashPage("p")!!.html)
        assertNull(peer.dashPage("p"))
        peer.changePage("publish", "p") { put("password", JsonNull); put("expectedUpdatedAt", "u") }
        assertEquals(Json.parseToJsonElement("""{"type":"publish","pageId":"p","password":null,"expectedUpdatedAt":"u"}"""), calls.last()["body"])
    }

    @Test fun anAnswerSaysWhatItIsAbout() {
        val text = "| Task | |\n|---|---|\n| **Ship it** | [Yes](action:ship-yes) [No](action:ship-no) |\n\n- Call Ada [Done](action:call%20done)"
        assertEquals("ship-yes", pageAction("action:ship-yes")); assertEquals("call done", pageAction("action:call%20done")); assertNull(pageAction("https://x"))
        val choice = pageChoice(text, "ship-no")
        assertEquals("No", choice.label); assertEquals("Ship it", choice.subject)
        assertEquals("Call Ada", pageChoice(text, "call done").subject)
    }

    @Test fun chartsAreReadAsTheHostWritesThem() {
        val bars = parseChart("type: bar\ntitle: Sales\nunit: €\nstacked: true\nMonth,A,B\nJan,\"1,200\",3\nFeb,-,4")!!
        assertEquals("Sales · €", bars.heading); assertEquals(1200.0, bars.rows[0][1].number!!, 0.0); assertNull(bars.rows[1][1].number)
        // A table with no names is still a chart, but a first line of years is one with names.
        assertEquals(2, parseChart("Mon,3\nTue,4", "line")!!.rows.size)
        assertEquals(1, parseChart("Item,2024,2025\nA,1,2", "bar")!!.rows.size)
        assertEquals(ChartType.Pie, parseChart("type: donut\nWho,Share\nA,60%\nB,40%")!!.type)
        val gauge = parseChart("type: gauge\nName,Value,Max\nDisk,40,100")!!
        assertEquals("Disk", gauge.title); assertEquals(40.0, gauge.rows[0][0].number!!, 0.0); assertEquals(100.0, gauge.rows[0][1].number!!, 0.0)
        assertNull(parseChart("type: sankey\nA,B,1\nB,A,1")); assertNotNull(parseChart("type: sankey\nA,B,1\nB,C,1"))
        assertNull(parseChart("type: pie\nName,Value\nA,lots")); assertNull(parseChart("just words"))
        assertNotNull(parseChart("type: heatmap\n2026-01-01,3\n2026-01-03,4")); assertNotNull(parseChart("type: gantt\nPlan,2026-01,2026-03"))
        val views = parseChart("type: line\nviews: Week|Day\nView,At,N\nDay,1h,2\nWeek,Mon,9\nWeek,Tue,8")!!
        assertEquals(listOf("Week", "Day"), views.views.map { it.label }); assertEquals(2, views.rows.size)
    }

    @Test fun otherWaysToDrawNeedTheRightTable() {
        val fall = parseChart("type: bar\nvariant: waterfall\nStep,Change,Total\nStart,,10\nSold,-4,\nEnd,,6")!!
        assertEquals(ChartPlot.Waterfall, fall.plot(fall.rows))
        val wrong = parseChart("type: bar\nvariant: boxplot\nStep,Change\nA,1")!!
        assertNull(wrong.plot(wrong.rows))
        val line = parseChart("type: line\ntarget: 5 | Goal\nrange: 2..4\nmarker: Tue | Launch\nforecastAfter: Tue\nDay,N\nMon,1\nTue,2\nWed,3")!!
        assertEquals(5.0 to "Goal", line.target); assertEquals(listOf(1 to "Launch"), line.markers(line.rows)); assertEquals(1, line.forecastAfter(line.rows))
        assertEquals(listOf(0.0, 5.0, 10.0, 15.0, 20.0), chartTicks(0.0, 18.0))
        assertEquals("1.2M", shortNumber(1_234_000.0)); assertEquals("1,234.5", plainNumber(1234.5))
    }

    @Test fun statLinesKeepTheirToneAndTrend() {
        val tiles = parseStats("42 | Open | 3 new | good | trend: 1, 2, 3\n7 | Late\n\n")
        assertEquals(2, tiles.size); assertEquals(true, tiles[0].good); assertEquals(listOf(1.0, 2.0, 3.0), tiles[0].trend); assertEquals("Late", tiles[1].label)
    }
}
