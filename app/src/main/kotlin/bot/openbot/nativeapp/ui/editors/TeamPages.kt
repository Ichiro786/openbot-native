package bot.openbot.nativeapp.ui.editors

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.protocol.openbot.AccountApi
import bot.openbot.nativeapp.protocol.openbot.Member
import bot.openbot.nativeapp.ui.LocalModel
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*

/** The people of this server, from the account service. The host itself knows them only by id. */
@Composable
internal fun Panel.members(): List<Member> {
    val model = LocalModel.current
    val ws by model.workspace.collectAsStateWithLifecycle()
    val people by produceState(emptyList<Member>(), ws) {
        val open = ws ?: return@produceState
        value = try {
            model.mobileRequest(open) { session -> AccountApi(session).members(session.binding.hostId).filter { it.active } }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() }
    }
    return people
}

private val everyone = "everyone"

@Composable
internal fun Panel.rolesPage() {
    var adding by remember { mutableStateOf(false) }
    load({ access() }) { access ->
        Hint("Admins can always do everything. A member gets the highest level that any of their roles gives.")
        SettingRow("Everyone", "What each member may do without a role", Icons.Rounded.Groups, onClick = { open("role", everyone) })
        SectionLabel("Roles")
        if (access.roles.isEmpty()) Hint("No roles yet.")
        for (role in access.roles) SettingRow(role.name, "${role.members.size} people · ${role.agents.values.count { it != "none" }} agents", Icons.Rounded.Badge, onClick = { open("role", role.id) })
        press("New role", access.roles.size < 100) { adding = true }
        if (adding) TextDialog("New role", "", "Name", 100, { adding = false }) { name ->
            change { saveAccess(access.withRole(TeamRole(java.util.UUID.randomUUID().toString(), name, emptyMap(), emptyList()))) }
        }
    }
}

@Composable
internal fun Panel.rolePage(id: String) {
    val people = members()
    load({ access() to agents().map { it.string("id") to it.string("name") } }) { (access, agents) ->
        val role = access.roles.find { it.id == id }
        if (role == null && id != everyone) return@load Empty("Role not found", "It was deleted on another device.")
        var levels by remember { mutableStateOf(role?.agents ?: access.everyone) }
        var members by remember { mutableStateOf(role?.members.orEmpty().toSet()) }
        var name by remember { mutableStateOf(role?.name.orEmpty()) }
        if (role != null) {
            field("Name", name, 100) { name = it }
            SectionLabel("Members")
            val known = people.filter { it.role == "member" }
            if (known.isEmpty()) Hint("Only members can have a role, and this server has none that this phone can see.")
            ManyChips(known.map { it.id to (it.name ?: it.email) }, members) { members = it }
        }
        SectionLabel("Agents")
        for ((agent, label) in agents) PickRow(label, accessLevels, levels[agent] ?: "none") { level -> levels = levels + (agent to level) }
        action("Save", if (role == null) levels != access.everyone else name.isNotBlank() && role.copy(name = name.trim(), agents = levels, members = members.toList()) != role, close = true) {
            // Read again, so a change from another device is kept.
            val now = access()
            saveAccess(if (role == null) now.copy(everyone = levels) else now.withRole(TeamRole(id, name, levels, members.toList())))
        }
        if (role != null) action("Delete role", warning = "Delete the role ${role.name}? Its members lose what it gave them.", close = true) {
            val now = access()
            saveAccess(now.copy(roles = now.roles.filterNot { it.id == id }))
        }
    }
}

@Composable
internal fun Panel.memberRoles(id: String) {
    val person = members().find { it.id == id }
    load({ access() }) { access ->
        SectionLabel(person?.let { it.name ?: it.email } ?: "Member")
        if (access.roles.isEmpty()) SettingRow("No roles yet", "Make one first", Icons.Rounded.Badge, onClick = { open("roles") })
        for (role in access.roles) toggle(role.name, id in role.members) { on ->
            change {
                val now = access()
                val fresh = now.roles.first { it.id == role.id }
                saveAccess(now.withRole(fresh.copy(members = fresh.members - id + if (on) listOf(id) else emptyList())))
            }
        }
    }
}
