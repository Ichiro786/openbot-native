package io.github.ichiro786.openbotnative

import io.github.ichiro786.openbotnative.data.openbot.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class DiagramTest {
    private fun graph(text: String) = parseDiagram(text) as Diagram.Graph
    private fun Diagram.Graph.lines() = links.map { "${it.from}>${it.to}:${it.label}" }

    @Test fun `a flowchart keeps its shapes, words and lines`() {
        val chart = graph("""
            ---
            title: "Sign in"
            ---
            flowchart LR
              %% a comment
              A[Start here] --> B{Has a "key"?}
              B -->|Yes| C([Open<br/>chat]); B -- No --> D[(Store)]
              C & D -.-> E((Done)):::green
              E ==> F["Quoted [brackets]"] --- G
              subgraph one [Inner part]
                H --> I
              end
              classDef green fill:#0f0
              style A fill:#fff
        """.trimIndent())
        assertEquals("Sign in", chart.title)
        assertTrue(chart.sideways)
        assertEquals(listOf("A>B:", "B>C:Yes", "B>D:No", "C>E:", "D>E:", "E>F:", "F>G:", "H>I:"), chart.lines())
        val nodes = chart.nodes.associateBy { it.id }
        assertEquals("Has a \"key\"?", nodes.getValue("B").title)
        assertEquals("Open\nchat", nodes.getValue("C").title)
        assertEquals("Quoted [brackets]", nodes.getValue("F").title)
        assertEquals(listOf(NodeShape.Box, NodeShape.Diamond, NodeShape.Pill, NodeShape.Drum, NodeShape.Circle), listOf("A", "B", "C", "D", "E").map { nodes.getValue(it).shape })
        assertEquals("one", nodes.getValue("H").group)
        assertEquals("Inner part", chart.groups.single().title)
        assertEquals(LineStyle.Dashed, chart.links[3].style)
        assertEquals(LineStyle.Thick, chart.links[5].style)
        assertEquals(Tip.None, chart.links[6].end)
    }

    @Test fun `chains, both-way arrows and dashed words are read`() {
        val chart = graph("graph TD\nA-->B-->C\nC <--> D\nD -. maybe .-> E\nmy-node-1 --> A\nE --x F")
        assertEquals(listOf("A>B:", "B>C:", "C>D:", "D>E:maybe", "my-node-1>A:", "E>F:"), chart.lines())
        assertEquals(Tip.Arrow, chart.links[2].start)
        assertEquals(Tip.Cross, chart.links[5].end)
    }

    @Test fun `states have a start, an end and inner states`() {
        val chart = graph("stateDiagram-v2\n[*] --> Idle\nIdle --> Busy : work\nstate Busy {\n  [*] --> One\n  One --> [*]\n}\nBusy --> [*]\nstate \"Long name\" as x\nx --> Idle\nnote right of Idle\n  hello --> there\nend note")
        assertEquals(1, chart.groups.size)
        assertEquals("Long name", chart.nodes.first { it.id == "x" }.title)
        assertEquals(2, chart.nodes.count { it.shape == NodeShape.Start })
        assertTrue("Idle>start of Busy:work" in chart.lines())
        assertTrue(chart.nodes.none { "hello" in it.id })
    }

    @Test fun `classes and tables list what they hold`() {
        val classes = graph("classDiagram\nclass Animal {\n  +String name\n  +eat() void\n}\nAnimal <|-- Duck\nDuck : +swim()\nZoo \"1\" *-- \"many\" Animal : keeps\nclass Box~T~")
        assertEquals(listOf("+String name", "+eat() void"), classes.nodes.first { it.id == "Animal" }.lines)
        assertEquals(listOf("+swim()"), classes.nodes.first { it.id == "Duck" }.lines)
        assertEquals("Box<T>", classes.nodes.first { it.id == "Box" }.title)
        assertEquals(Tip.Hollow, classes.links[0].start)
        assertEquals(listOf("1", "many", "keeps"), classes.links[1].let { listOf(it.fromNote, it.toNote, it.label) })
        val tables = graph("erDiagram\nCUSTOMER ||--o{ ORDER : places\nCUSTOMER {\n  string name PK\n}")
        assertEquals(listOf("1", "0..n"), tables.links[0].let { listOf(it.fromNote, it.toNote) })
        assertEquals(listOf("string name PK"), tables.nodes[0].lines)
    }

    @Test fun `a sequence keeps order, notes and blocks`() {
        val chart = parseDiagram("sequenceDiagram\nautonumber\nparticipant A as Alice\nactor B\nA->>+B: Hello<br>you\nloop Every day\n B-->>-A: Fine\nend\nNote over A,B: They talk\nalt yes\nA-xB: no\nelse no\nB->>B: think\nend\nrect rgb(1,2,3)\nA->>C: hi\nend") as Diagram.Sequence
        assertEquals(listOf("Alice", "B", "C"), chart.actors.map { it.second })
        val first = chart.steps[0] as Step.Message
        assertEquals("1. Hello\nyou", first.text)
        assertTrue((chart.steps[2] as Step.Message).dashed)
        assertEquals(chart.steps.count { it is Step.Open }, chart.steps.count { it is Step.Close })
        assertEquals(2, chart.steps.count { it is Step.Close })
        assertEquals(1, (chart.steps.first { it is Step.Note } as Step.Note).last)
    }

    @Test fun `pies, plans, mind maps and timelines are read`() {
        assertEquals(listOf("Dogs" to 3.0, "Cats" to 1.5), (parseDiagram("pie showData title Pets\n\"Dogs\" : 3\n\"Cats\" : 1.5") as Diagram.Pie).also { assertEquals("Pets", it.title) }.slices)
        val plan = parseDiagram("gantt\ntitle Work\ndateFormat YYYY-MM-DD\nsection Build\nDesign :done, d1, 2026-01-01, 5d\nCode :active, c1, after d1, 1w\nShip :milestone, 2026-01-20, 0d\nRest : 2d") as Diagram.Plan
        assertEquals(LocalDate.of(2026, 1, 6), plan.rows[1].start)
        assertEquals(LocalDate.of(2026, 1, 13), plan.rows[1].end)
        assertTrue(plan.rows[0].done && plan.rows[2].milestone)
        val map = graph("mindmap\n  root((Trip))\n    Pack\n      Socks\n    Book")
        assertEquals(listOf("Trip", "Pack", "Socks", "Book"), map.nodes.map { it.title })
        assertEquals(listOf("m0>m1:", "m1>m2:", "m0>m3:"), map.lines())
        val line = parseDiagram("timeline\ntitle Web\nsection Old\n1991 : First site : Second\n: Third") as Diagram.Story
        assertEquals(listOf("First site", "Second", "Third"), line.rows.single().notes)
    }

    @Test fun `what can't be drawn stays code`() {
        for (text in listOf("", "gitGraph\ncommit", "flowchart LR", "quadrantChart\nx", "hello")) assertNull(text, parseDiagram(text))
    }

    @Test fun `placed nodes never overlap and lines lead onward`() {
        val text = "flowchart TB\n" + (1..40).joinToString("\n") { "n$it --> n${it * 2 % 41 + 1}\nn$it --> n${it / 2 + 1}" } + "\nsubgraph g\nn3\nn7\nend\nn5 --> n5"
        for (way in listOf("TB", "LR", "BT")) {
            val chart = graph(text.replace("flowchart TB", "flowchart $way"))
            val places = placeGraph(chart, 20f, 40f, { 60f + it.title.length to 30f })
            val spots = places.nodes.values.toList()
            for (i in spots.indices) for (j in 0 until i) {
                val a = spots[i]; val b = spots[j]
                assertFalse("overlap", a.x + a.width > b.x + .5f && b.x + b.width > a.x + .5f && a.y + a.height > b.y + .5f && b.y + b.height > a.y + .5f)
            }
            assertTrue(spots.all { it.x >= -.5f && it.y >= -.5f && it.x + it.width <= places.width + .5f && it.y + it.height <= places.height + .5f })
            assertEquals(chart.links.size, places.routes.size)
            chart.links.zip(places.routes).forEach { (link, route) -> assertEquals(places.nodes.getValue(link.from).midX, route.first().first, .5f); assertEquals(places.nodes.getValue(link.to).midY, route.last().second, .5f) }
        }
        val simple = placeGraph(graph("graph TD\nA-->B\nA-->C\nB-->D\nC-->D"), 20f, 40f, { 50f to 30f })
        assertEquals(simple.nodes.getValue("A").midX, simple.nodes.getValue("D").midX, 1f)
        assertTrue(simple.nodes.getValue("A").y < simple.nodes.getValue("B").y && simple.nodes.getValue("B").y == simple.nodes.getValue("C").y)
    }
}
