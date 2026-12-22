package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class MarketplaceTest {
    private val templateId = "0123456789ABCDEFGHIJKL"
    private val agent = """{"id":"audit","name":"Audit","description":"Check changes","creatorName":"Creator","version":3,"updatedAt":"today"}"""
    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun onlyCanonicalLinksAndSinglePathSegmentsReachCatalog() {
        assertEquals("/v1/agent-templates/$templateId", templateLink("https://openbot.run/agents/$templateId")?.path)
        assertEquals("/v1/agent-templates/$templateId", templateLink("openbot://agents/$templateId")?.path)
        assertEquals("/v1/marketplace/agents/audit", templateLink("openbot://marketplace/agents/audit")?.path)
        assertEquals("/v1/skills/slug/read-me", templateLink("https://openbot.run/marketplace/skills/read-me")?.path)
        for (link in listOf("https://openbot.run.evil/agents/$templateId", "openbot://agents/$templateId?x",
            "https://a@openbot.run/agents/$templateId", "openbot://marketplace/agents/a%2Fb",
            "openbot://agents/short", "openbot://marketplace/skills/../foo", "https://github.com/owner/repo"))
            assertNull(link, templateLink(link))
    }

    @Test fun paginationSearchAndDetailsRejectMismatchedData() = runTest {
        val market = Marketplace { path ->
            if (path.endsWith("/other")) json("""{"id":"wrong"}""") else {
                assertEquals("/v1/marketplace/agents/?query=a+%26+b&category=coding&sort=installs&cursor=%2B%2F&limit=50", path)
                json("""{"agents":[$agent],"nextCursor":"page2"}""")
            }
        }
        val page = market.page(ListingKind.Agent, " a & b ", "coding", "+/")
        assertEquals("page2", page.next)
        assertEquals("Audit", page.rows.single().string("name"))
        assertTrue(runCatching { market.detail(ListingRef(ListingKind.Agent,"other")) }.exceptionOrNull() is RpcFailure.Malformed)
        assertTrue(runCatching { Marketplace { emptyBody }.page(ListingKind.Skill) }.exceptionOrNull() is RpcFailure.Malformed)
    }

    private val calls = mutableListOf<JsonObject>()
    private fun host(result: String) = IntegrationSession(OpenBotRpc { _, body, _ ->
        val request = body.jsonObject
        val answer = if (request.string("path") == "/v1/me") """{"role":"admin","disabled":false}"""
            else { calls += request; result }
        json("""{"status":200,"body":$answer}""")
    })

    @Test fun templateChecksRevisionAndMarketplaceInstallAndUpdateUseDifferentBodies() = runTest {
        val session = host("""{"agentId":"a","name":"Audit"}""")
        val listing = json(agent)
        session.addListing(ListingKind.Template, json("""{"id":"$templateId","updatedAt":"yesterday"}"""))
        assertEquals("/v1/admin/agents/install-template", calls.last().string("path"))
        assertEquals("yesterday", calls.last().record("body").string("expectedUpdatedAt"))
        assertEquals("a", session.addListing(ListingKind.Agent, listing))
        assertEquals("/v1/admin/agents/install-marketplace", calls.last().string("path"))
        assertEquals(setOf("listingId","timezone","receiptId"), calls.last().record("body").keys)
        assertTrue(calls.last().record("body").string("receiptId").isNotBlank())
        session.addListing(ListingKind.Agent, listing, "a")
        assertEquals("/v1/admin/agents/update-marketplace", calls.last().string("path"))
        assertEquals(setOf("listingId","timezone","agentId"), calls.last().record("body").keys)
        assertTrue(runCatching { session.addListing(ListingKind.Agent, listing, "b") }.isFailure)
    }

    @Test fun skillInstallPinsVersionAndChecksResponseIdentity() = runTest {
        val result = """{"skillId":"s","name":"Audit","installedVersion":3,"availableVersion":3,"state":"installed"}"""
        val session = host(result)
        session.installSkill("a", "s", "v3")
        assertEquals("/v1/admin/skills/install", calls.last().string("path"))
        assertEquals(json("""{"agentId":"a","skillId":"s","versionId":"v3"}"""), calls.last().record("body"))
        assertTrue(runCatching { session.installSkill("a","other","v3") }.isFailure)
    }

    @Test fun detectsPreviouslyInstalledListingOnTheWire() = runTest {
        val session = host("""[{"id":"a","name":"Audit","marketplaceSource":{"agentId":"audit","version":2}}]""")
        val installed = session.marketplaceAgents().single()
        assertEquals("audit", installed.listing)
        assertEquals(2L, installed.version)
    }

    @Test fun disableAndRemoveRequireExplicitConsentForModifiedSkills() = runTest {
        val session = host("""{"skillId":"s","name":"Audit","installedVersion":3,"availableVersion":3,"state":"modified","enabled":false}""")
        session.enableSkill("a", "s", false)
        assertEquals("/v1/admin/skills/set-enabled", calls.last().string("path"))
        assertFalse(calls.last().record("body").flag("enabled"))
        host("{}").removeSkill("a","s", false)
        assertEquals("/v1/admin/skills/uninstall", calls.last().string("path"))
        assertFalse("removeModified" in calls.last().record("body"))
    }

    @Test fun libraryFolderActionsUseTheExistingEditorAndExplicitNullForRootPlacement() = runTest {
        val editors = host("""{"folders":[],"placement":{},"revision":1}""").editors()
        editors.createLibraryFolder("a", " Drafts ", null)
        assertEquals("/v1/library-folders/actions", calls.last().string("path"))
        assertEquals("Drafts", calls.last().record("body").string("name"))
        assertFalse("parentId" in calls.last().record("body"))
        editors.placeLibraryFile("document:123", null)
        assertEquals(json("""{"type":"place","fileIds":["document:123"],"folderId":null}"""), calls.last().record("body"))
        editors.moveLibraryFolder("f","parent")
        assertEquals(json("""{"type":"move","folderId":"f","parentId":"parent","beforeFolderId":null}"""), calls.last().record("body"))
        assertTrue(runCatching { editors.createLibraryFolder("a"," ",null) }.isFailure)
    }

    @Test fun githubReadPinsSkillToTheReviewedCommitAndRepairOmitsVersion() = runTest {
        val sha = "1".repeat(40)
        val id = "github:team/repo@$sha:tdd"
        val listing = """{"owner":"team","repo":"repo","commit":"$sha","skills":[{"id":"$id","name":"TDD","path":"tdd","description":"Check","instructions":"Test"}]}"""
        val link = "https://github.com/team/repo"
        val source = host(listing).githubSkills(link)
        assertEquals("/v1/admin/skills/github/read", calls.last().string("path"))
        assertEquals(link,calls.last().record("body").string("link"))
        assertEquals(id,source.single().string("id"))
        assertTrue(runCatching { host(listing).githubSkills("https://github.com.evil/team/repo") }.isFailure)
        assertTrue(runCatching { host(listing.replace("repo@$sha","repo@bad")).githubSkills(link) }.isFailure)
        host("""{"skillId":"s","name":"Audit","installedVersion":3,"availableVersion":3,"state":"installed"}""")
            .installSkill("a","s",null,replace = true)
        assertEquals(json("""{"agentId":"a","skillId":"s","replaceModified":true}"""), calls.last().record("body"))
    }

    @Test fun nonAdminUsesReadOnlyInstalledSkills() = runTest {
        val session = IntegrationSession(OpenBotRpc { _, body, _ ->
            when (body.jsonObject.string("path")) {
                "/v1/me" -> json("""{"status":200,"body":{"role":"member","disabled":false}}""")
                "/v1/agents/a/skills" -> json("""{"status":200,"body":[]}""")
                else -> error("Unexpected route")
            }
        })
        assertFalse(session.agentSkills("a").manage)
    }

    @Test fun homeCatalogKeepsGoodRowsAndFlagsIncompletePages() = runTest {
        val market = Marketplace { json("""{"agents":[null,$agent,{}],"nextCursor":null}""") }
        val page = market.page(ListingKind.Agent, skipMalformed = true)
        assertEquals("Audit", page.rows.single().string("name"))
        assertTrue(page.incomplete)
        assertTrue(runCatching { market.page(ListingKind.Agent) }.exceptionOrNull() is RpcFailure.Malformed)
    }

    @Test fun homeCatalogPublishesEachPageAndStopsOnACursorCycle() = runTest {
        val cursors = listOf("a", "b", "a")
        var reads = 0
        val market = Marketplace {
            val cursor = cursors[reads++]
            val row = agent.replace("audit", "agent$reads")
            json("""{"agents":[$row],"nextCursor":"$cursor"}""")
        }
        val ids = mutableListOf<String>()
        val incomplete = market.browse(ListingKind.Agent) { rows ->
            ids += rows.map { it.string("id") }
        }
        assertTrue(incomplete)
        assertEquals(listOf("agent1", "agent2", "agent3"), ids)
    }
}
