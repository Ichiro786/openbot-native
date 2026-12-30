package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WorkflowGraphTest {
    private fun JsonObject.after(kind: String, id: String, branch: String? = null) = checkNotNull(addFlowStep(id, kind, branch))
    private val start = "trigger-start"

    @Test fun aNewStepGoesBetweenTwoThatFollowEachOther() {
        val (one, agent) = newGraph().after("agent", start)
        val (two, model) = one.after("llm", start)
        assertEquals(listOf(start, model, agent), two.flowRows().map { it.node.nodeId })
        assertEquals(2, two.rows("edges").size)
        // Taking it out joins the two again.
        val back = two.removeFlowStep(model)
        assertEquals(listOf(start, agent), back.flowRows().map { it.node.nodeId })
        assertEquals(start, back.rows("edges").single().string("from"))
    }

    @Test fun aQuestionHasTwoPathsAndTheOldStepsStayOnYes() {
        val (one, agent) = newGraph().after("agent", start)
        val (two, question) = one.after("condition", start)
        assertEquals("yes", two.rows("edges").single { it.string("to") == agent }.text("branch"))
        assertNull(two.addFlowStep(question, "agent"))
        val (three, other) = two.after("output", question, "no")
        assertEquals("no", three.rows("edges").single { it.string("to") == other }.text("branch"))
        assertEquals(mapOf(agent to "Choose an agent."), three.flowProblems(null))
        assertEquals(listOf(0, 0, 1, 1), three.flowRows().map { it.depth })
    }

    @Test fun onlyFittingStepsAreJoined() {
        val (one, output) = newGraph().after("output", start)
        assertNull(one.addFlowStep(output, "agent"))
        assertNull(one.linkFlow(output, start, null))
        assertNull(one.linkFlow(start, output, null))
        // A picture can't answer a question.
        val (two, picture) = newGraph().after("image", start)
        assertNull(two.addFlowStep(picture, "condition"))
        assertNotNull(two.addFlowStep(picture, "agent"))
        assertEquals("image", two.after("agent", picture).first.rows("edges").last().string("type"))
    }

    @Test fun aTextFeedsAStepAndLeavesWithIt() {
        val (one, agent) = newGraph().after("agent", start)
        val (two, text) = one.after("prompt", agent)
        assertEquals(listOf(start, text, agent), two.flowRows().map { it.node.nodeId })
        assertFalse(two.flowRows().any { it.loose })
        assertEquals(listOf(start), two.removeFlowStep(agent).flowSteps().map { it.nodeId })
        assertEquals(newGraph(), newGraph().removeFlowStep(start))
    }

    @Test fun whatTheAppDoesNotKnowStaysAsItWas() {
        val graph = Json.parseToJsonElement("""{"nodes":[{"id":"t","kind":"trigger","at":{"x":0,"y":0},"fields":{"trigger":"manual","future":1}},{"id":"n","kind":"note","at":{"x":5,"y":5},"fields":{"text":"Mind this"},"size":{"width":9}}],"edges":[],"strokes":[{"id":"s","brush":"b","color":"c","width":1,"points":[]}]}""").jsonObject
        val next = graph.setFlowFields("t", mapOf("trigger" to JsonPrimitive("webhook"), "answer" to JsonPrimitive("score: number"), "gone" to null))
        assertEquals(JsonPrimitive(1), next.flowSteps().single().record("fields")["future"])
        assertEquals(graph.rows("nodes")[1], next.rows("nodes")[1])
        assertEquals(graph["strokes"], next["strokes"])
        assertEquals("1", next.flowSteps().single().setting("future"))
        val (more, agent) = next.after("agent", "t")
        assertEquals(listOf("score"), more.flowNames(agent))
        assertTrue(graph.flowIsNewer(8)); assertFalse(graph.flowIsNewer(null))
    }

    @Test fun aLoopIsShownOnce() {
        val (one, agent) = newGraph().after("agent", start)
        val (two, question) = one.after("condition", agent)
        val loop = checkNotNull(two.linkFlow(question, agent, "no"))
        assertEquals(listOf(start, agent, question), loop.flowRows().map { it.node.nodeId })
        assertFalse(loop.flowRows().any { it.loose })
    }

    @Test fun theBuildersOwnLineIsNotShown() {
        assertEquals("Add a mail", flowBuilderText("<workflow id=\"abc\" steps=\"a,b\" />\nAdd a mail"))
        assertEquals("Plain", flowBuilderText("Plain"))
    }
}
