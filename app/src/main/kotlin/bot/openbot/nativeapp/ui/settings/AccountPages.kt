package bot.openbot.nativeapp.ui.settings

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.openbot.*
import bot.openbot.nativeapp.ui.LocalModel
import bot.openbot.nativeapp.ui.Routes
import bot.openbot.nativeapp.ui.common.*
import bot.openbot.nativeapp.ui.editors.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal val accountPages = mapOf("members" to "Members", "transfer" to "Ownership", "credits" to "Credits", "plans" to "Plans and billing", "referrals" to "Invite friends", "hosted" to "Cloud servers")

/** What the account service says, in words. Its own message is written for people, so it comes first. */
internal fun accountError(e: Exception): String = when (e) {
    is TransportError.Http -> e.serverMessage?.takeIf { it.isNotBlank() } ?: when (e.status) {
        401 -> "Your sign-in ended. Sign in to this server again."
        403 -> "Your role on this server doesn’t allow this."
        404 -> "This is no longer there. Refresh and look again."
        409 -> "This changed in the meantime. Refresh and look again."
        429 -> "Too many requests. Wait a moment and try again."
        else -> "The account service couldn’t do this. Try again later."
    }
    is TransportError.IdentityMismatch -> "This server’s key has changed, so nothing was sent to it."
    is TransportError.Network -> "Can’t reach the account service. Check your connection."
    is IllegalArgumentException -> "Check what you typed."
    else -> integrationError(e)
}

/** One page over the account service. It works while the server itself is offline. */
internal class AccountDesk(private val model: AppModel, val ws: Workspace, private val scope: CoroutineScope, private val haptic: (Int) -> Unit) {
    var version by mutableIntStateOf(0)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    suspend fun <T> ask(run: AccountApi.() -> T): T = model.mobileRequest(ws) { AccountApi(it).run() }
    suspend fun host(): RemoteHost = model.mobileRequest(ws) { session -> RemoteDirectory(session).listHosts().single { it.hostId == session.binding.hostId } }

    fun act(run: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { run(); haptic(Haptic.CONFIRM); version++ }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = accountError(e); haptic(Haptic.REJECT) }
            finally { busy = false }
        }
    }

    @Composable
    fun <T : Any> read(key: Any?, ask: suspend () -> T, show: @Composable (T) -> Unit) {
        var value by remember(key) { mutableStateOf<T?>(null) }
        var problem by remember(key) { mutableStateOf<String?>(null) }
        var again by remember(key) { mutableIntStateOf(0) }
        LaunchedEffect(key, version, again) {
            problem = null
            try { value = ask() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { problem = accountError(e) }
        }
        problem?.let { SettingRow(it, "Tap to try again", Icons.Rounded.Refresh, onClick = { again++ }) }
        val now = value
        if (now != null) show(now) else if (problem == null) SettingsSkeleton(2)
    }
}

@Composable
internal fun AccountPage(ws: Workspace, page: String, id: String, navigate: (String) -> Unit) {
    val model = LocalModel.current
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    val desk = remember(ws) { AccountDesk(model, ws, scope, haptic) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        if (desk.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        desk.error?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error) }
        with(desk) {
            when (page) {
                "members" -> MembersPage(id, navigate)
                "transfer" -> TransferPage()
                "credits" -> CreditsPage()
                "plans" -> PlansPage()
                "referrals" -> ReferralsPage()
                "hosted" -> HostedPage()
            }
        }
    }
}

private fun Context.shareText(text: String) =
    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))

private val roleWords = mapOf("owner" to "Owner", "admin" to "Admin", "member" to "Member")

@Composable
private fun AccountDesk.MembersPage(id: String, navigate: (String) -> Unit) {
    val context = LocalContext.current
    val model = LocalModel.current
    val me by model.account.collectAsStateWithLifecycle()
    var member by remember { mutableStateOf<Member?>(null) }
    var inviting by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf<InviteLink?>(null) }
    val peer by ws.integrations.collectAsStateWithLifecycle()
    read("host", { host() }) { host ->
        val runs = host.role != "member"
        read("members", { ask { members(host.hostId) } }) { members ->
            val (here, gone) = members.partition { it.active }
            SectionLabel(host.memberLimit?.let { "${here.size} of $it people" } ?: "${here.size} people")
            for (person in here) SettingRow(person.name ?: person.email, listOfNotNull(roleWords[person.role], person.email.takeIf { person.name != null }).joinToString(" · "),
                Icons.Rounded.Person, onClick = { member = person })
            if (gone.isNotEmpty() && runs) {
                SectionLabel("Removed")
                for (person in gone) SettingRow(person.name ?: person.email, "Can’t open this server", Icons.Rounded.PersonOff, onClick = { member = person })
            }
        }
        if (runs) {
            SectionLabel("Invitations")
            SettingRow("Invite someone", "Make a link, or send it by email", Icons.Rounded.PersonAdd, onClick = { inviting = true })
            link?.let { made ->
                SettingRow("Your new invitation link", "It is shown only now. Tap to share it.", Icons.Rounded.Link, onClick = { runCatching { context.shareText(made.web()) } })
            }
            read("invites", { ask { invites(host.hostId) } }) { invites ->
                if (invites.isEmpty()) Hint("No open invitations.")
                for (invite in invites) SettingRow(invite.email ?: "Anyone with the link", listOfNotNull(roleWords[invite.role],
                    if (invite.permanent) "Works until you revoke it" else "Until ${moment(invite.expires)}", if (invite.uses > 0) "Used ${invite.uses} times" else null).joinToString(" · "),
                    Icons.Rounded.Mail, trailing = { TextButton({ act { ask { revoke(invite.id) } } }, enabled = !busy) { Text("Revoke") } })
            }
            peer?.let { session ->
                if (session.can("agent-access-v1")) SettingRow("Roles and agent access", "Decide who may see, use and change each agent", Icons.Rounded.Badge, onClick = { navigate(Routes.editors("roles")) })
            }
        }
        if (host.role == "owner") SettingRow("Hand over ownership", "Give this server to another member", Icons.Rounded.AdminPanelSettings, onClick = { navigate(Routes.editors("transfer")) })
        if (inviting) InviteDialog(host.role == "owner", { inviting = false }) { role, email, permanent ->
            inviting = false
            act { val made = ask { invite(host, role, email, permanent) }; link = made.takeIf { email == null } }
        }
        member?.let { person ->
            val self = person.email.equals(me.profile?.email, ignoreCase = true)
            MemberDialog(person, self, owner = host.role == "owner", admin = runs, dismiss = { member = null },
                role = { role -> member = null; act { ask { setRole(host.hostId, person.id, role, back = !person.active) } } },
                access = { member = null; navigate(Routes.editors("member-roles", person.id)) }.takeIf { runs && person.active && person.role == "member" && peer?.can("agent-access-v1") == true },
                remove = {
                    member = null
                    act { ask { remove(host.hostId, person.id) }; if (self) model.signOut() }
                })
        }
    }
}

@Composable
private fun InviteDialog(owner: Boolean, dismiss: () -> Unit, invite: (String, String?, Boolean) -> Unit) {
    var role by remember { mutableStateOf("member") }
    var email by remember { mutableStateOf("") }
    var permanent by remember { mutableStateOf(false) }
    val address = email.trim()
    val valid = address.isEmpty() || bot.openbot.nativeapp.data.emailError(address) == null
    GlassDialog("Invite someone", dismiss, DialogAction(if (address.isEmpty()) "Make a link" else "Send the invitation", enabled = valid) {
        invite(role, address.ifEmpty { null }, permanent && address.isEmpty())
    }, DialogAction("Cancel", onClick = dismiss), scrollBody = true) {
        if (owner) ChoiceChips(listOf("member" to "Member", "admin" to "Admin"), role) { role = it }
        DialogField(email, { email = it.take(254) }, "Email address (optional)")
        if (address.isEmpty()) {
            Text("Without an address you get a link to share. Anyone who has it can join.")
            toggle("Keep working after it was used", permanent) { permanent = it }
        } else Text("OpenBot sends the invitation to this address. Only this person can use it.")
    }
}

@Composable
private fun MemberDialog(person: Member, self: Boolean, owner: Boolean, admin: Boolean, dismiss: () -> Unit, role: (String) -> Unit, access: (() -> Unit)?, remove: () -> Unit) {
    var sure by remember { mutableStateOf(false) }
    // An admin may manage members. Only the owner may change an admin.
    val manage = !self && person.role != "owner" && (owner || admin && person.role == "member")
    if (sure) return AskDialog(if (self) "Leave this server?" else "Remove ${person.name ?: person.email}?",
        if (self) "This phone forgets the server and its saved chats. You need a new invitation to come back." else "They can no longer open this server. Their chats stay on it.",
        if (self) "Leave" else "Remove", dismiss) { remove() }
    GlassDialog(person.name ?: person.email, dismiss, DialogAction("Done", onClick = dismiss), scrollBody = true) {
        Text(listOfNotNull(person.email, person.joined?.let { "Joined ${moment(it)}" }).joinToString("\n"))
        if (manage && owner) {
            Text(if (person.active) "Role" else "Let this person back in as")
            ChoiceChips(listOf("member" to "Member", "admin" to "Admin"), person.role.takeIf { person.active }) { if (!person.active || it != person.role) role(it) }
        } else if (manage && !person.active) FilledTonalButton({ role("member") }) { Text("Let this person back in") }
        access?.let { FilledTonalButton(it) { Text("Roles of this member") } }
        if (person.active && (manage || self && person.role != "owner")) TextButton({ sure = true }) {
            Text(if (self) "Leave this server" else "Remove from this server", color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun AccountDesk.TransferPage() {
    var sure by remember { mutableStateOf<String?>(null) }
    var accept by remember { mutableStateOf<OwnerTransfer?>(null) }
    var email by remember { mutableStateOf("") }
    read("incoming", { ask { incomingTransfers() } }) { incoming ->
        if (incoming.isNotEmpty()) SectionLabel("Offered to you")
        for (offer in incoming) {
            SettingRow(offer.host, "From ${offer.from} · until ${moment(offer.expires)}", Icons.Rounded.MoveToInbox)
            Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
                Button({ accept = offer }, enabled = !busy) { Text("Accept") }
                TextButton({ act { ask { answerTransfer(offer.id, false) } } }, enabled = !busy) { Text("Decline") }
            }
        }
    }
    read("host", { host() }) { host ->
        SectionLabel(host.name)
        if (host.role != "owner") Hint("Only the owner can hand this server over.")
        else read("transfer", { ask { listOfNotNull(transfer(host.hostId)) } }) { open ->
            val offer = open.firstOrNull()
            if (offer != null) {
                SettingRow("Waiting for ${offer.to}", "The offer ends ${moment(offer.expires)}", Icons.Rounded.HourglassTop)
                TextButton({ act { ask { cancelTransfer(host.hostId) } } }, Modifier.padding(horizontal = 12.dp), enabled = !busy) { Text("Take the offer back") }
            } else {
                Hint("The new owner has to accept. You then stay on the server as an admin.")
                Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
                    field("Email of the new owner", email, 254) { email = it }
                    Button({ sure = email.trim() }, Modifier.fillMaxWidth(), enabled = !busy && email.isNotBlank() && bot.openbot.nativeapp.data.emailError(email.trim()) == null) { Text("Offer ownership") }
                }
            }
            sure?.let { to -> AskDialog("Hand over ${host.name}?", "$to can accept and becomes the owner. You can’t take it back after that.", "Offer", { sure = null }) { act { ask { startTransfer(host.hostId, to) } } } }
        }
    }
    accept?.let { offer -> AskDialog("Take over ${offer.host}?", "You become the owner of this server and responsible for it.", "Accept", { accept = null }, destructive = false) { act { ask { answerTransfer(offer.id, true) } } } }
}

private fun amount(value: Double) = java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(value)

@Composable
private fun AccountDesk.CreditsPage() {
    var move by remember { mutableStateOf<CreditWallet?>(null) }
    val uri = LocalUriHandler.current
    read("credits", { ask { credits() } }) { credits ->
        if (!credits.available) { Hint("OpenBot credits are not available for this account."); return@read }
        SectionLabel("Yours")
        SettingRow("${amount(credits.balance)} credits", credits.expiring?.let { (left, at) -> "${amount(left)} of them end ${moment(at)}" }, Icons.Rounded.Paid)
        if (credits.servers.isNotEmpty()) SectionLabel("Servers")
        for (server in credits.servers) SettingRow(server.name, "${amount(server.balance)} credits", Icons.Rounded.Computer, onClick = { move = server })
        move?.let { server ->
            var toServer by remember(server) { mutableStateOf(true) }
            var text by remember(server) { mutableStateOf("") }
            val number = text.replace(',', '.').toDoubleOrNull()
            val most = if (toServer) credits.balance else server.balance
            GlassDialog("Move credits", { move = null }, DialogAction("Move", enabled = number != null && number > 0 && number <= most && !busy) {
                move = null
                act { ask { moveCredits(server.server, toServer, checkNotNull(number)) } }
            }, DialogAction("Cancel") { move = null }) {
                // Only the owner may take credits back.
                ChoiceChips(listOfNotNull(true to "To ${server.name}", (false to "Back to you").takeIf { server.role == "owner" }), toServer) { toServer = it }
                DialogField(text, { text = it.take(12) }, "Credits (up to ${amount(most)})")
                Text("Credits on a server pay for what everyone does there.")
            }
        }
        SettingRow("Get credits", "Packs are sold on openbot.run", Icons.AutoMirrored.Rounded.OpenInNew, onClick = { runCatching { uri.openUri("https://openbot.run") } })
    }
    SectionLabel("Activity")
    read("activity", { ask { creditActivity() } }) { rows ->
        records(rows) { row ->
            val title = when (row.kind) {
                "generation" -> row.model ?: "Used by an agent"
                "purchase" -> "Bought"
                "move" -> "Moved"
                "free" -> "Free credits"
                "expired" -> "Ended"
                "refund" -> "Refunded"
                else -> "Changed"
            }
            SettingRow(title, listOfNotNull(row.who, moment(row.at)).joinToString(" · "), trailing = {
                Text((if (row.amount > 0) "+" else "") + amount(row.amount), color = if (row.amount > 0) MaterialTheme.colorScheme.primary else Color.Unspecified)
            })
        }
    }
}

@Composable
private fun AccountDesk.PlansPage() {
    val uri = LocalUriHandler.current
    read("plans", { ask { plans() } }) { plans ->
        if (plans.isEmpty()) Hint("This account pays for nothing.")
        for (plan in plans) SettingRow(plan.name, listOfNotNull("${plan.amount} a ${plan.interval}".takeIf { plan.amount.isNotEmpty() }, when (plan.status) {
            "active" -> if (plan.cancels) "Ends" else "Renews"
            "trialing" -> "Trial until"
            "past_due", "unpaid" -> "Payment failed ·"
            else -> plan.status.replace('_', ' ').replaceFirstChar { it.uppercase() } + " ·"
        }.let { word -> plan.until?.let { "$word ${moment(it)}" } ?: word.trim(' ', '·') }).joinToString(" · "), Icons.AutoMirrored.Rounded.ReceiptLong)
    }
    SettingRow("Payment method, invoices and plan changes", "On openbot.run", Icons.AutoMirrored.Rounded.OpenInNew, onClick = { runCatching { uri.openUri("https://openbot.run") } })
}

@Composable
private fun AccountDesk.ReferralsPage() {
    val context = LocalContext.current
    read("referrals", { ask { referrals() } }) { data ->
        if (!data.available || !data.link.startsWith("https://")) { Hint("Inviting friends is not available for this account."); return@read }
        SettingRow("Share your link", data.link, Icons.Rounded.Share, onClick = { runCatching { context.shareText(data.link) } })
        SettingRow("Earned", data.earned, Icons.Rounded.Paid)
        SettingRow("Still being checked", data.pending, Icons.Rounded.HourglassTop)
        SectionLabel("Friends")
        if (data.friends.isEmpty()) Hint("Nobody joined with your link yet.")
        for ((name, status, at) in data.friends) SettingRow(name, listOfNotNull(when (status) {
            "paying" -> "On a plan"
            "no-plan" -> "No plan yet"
            "stopped" -> "Stopped the plan"
            else -> status
        }, at.takeIf { it > 0 }?.let { "joined ${moment(it)}" }).joinToString(" · "), Icons.Rounded.Person)
    }
}

@Composable
private fun AccountDesk.HostedPage() {
    val uri = LocalUriHandler.current
    var restart by remember { mutableStateOf<HostedServer?>(null) }
    read("hosted", { ask { hosted() } }) { rows ->
        SectionLabel("Yours")
        if (rows.isEmpty()) Hint("You rent no server from OpenBot.")
        val moving = rows.any { it.state in setOf("creating", "starting", "stopping", "waking") }
        LaunchedEffect(moving, version) { if (moving) { kotlinx.coroutines.delay(10_000); version++ } }
        for (server in rows) SettingRow(server.name, listOfNotNull(server.plan.replaceFirstChar { it.uppercase() }, (server.problem ?: server.state).replace('_', ' ')).joinToString(" · "), Icons.Rounded.Cloud, trailing = {
            when (server.state) {
                "running", "error" -> TextButton({ restart = server }, enabled = !busy) { Text("Restart") }
                "stopped" -> TextButton({ act { ask { hostedAction(server.id, "wake") } } }, enabled = !busy) { Text("Wake") }
            }
        })
        restart?.let { server -> AskDialog("Restart ${server.name}?", "Agents at work there stop.", "Restart", { restart = null }) { act { ask { hostedAction(server.id, "restart") } } } }
    }
    val currency = remember { runCatching { java.util.Currency.getInstance(java.util.Locale.getDefault()).currencyCode }.getOrDefault("USD") }
    SectionLabel("Rent a server")
    Hint("OpenBot runs it for you, so no computer has to stay on.")
    read("plans", { ask { hostedPlans(currency) } }) { (used, plans) ->
        for (plan in plans) SettingRow(plan.id.replaceFirstChar { it.uppercase() }, "${money(plan.month, used)} a month or ${money(plan.year, used)} a year · ${plan.diskGb} GB · ${plan.members} people" +
            if (plan.soldOut) " · Sold out" else "", Icons.Rounded.Cloud)
        SettingRow("Choose a plan", "Servers are sold on openbot.run", Icons.AutoMirrored.Rounded.OpenInNew, onClick = { runCatching { uri.openUri("https://openbot.run") } })
    }
}

/** The picture other members see. */
@Composable
internal fun AccountPhoto(ws: Workspace) {
    val model = LocalModel.current
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    val desk = remember(ws) { AccountDesk(model, ws, scope, haptic) }
    var pick by remember { mutableStateOf(false) }
    val account by model.account.collectAsStateWithLifecycle()
    fun put(jpeg: ByteArray?) = desk.act { desk.ask { avatar(jpeg) }; model.refreshProfile(ws) }
    SettingRow("Profile picture", desk.error ?: if (desk.busy) "Saving…" else "Members of your servers see it", Icons.Rounded.AccountCircle, onClick = { if (!desk.busy) pick = true },
        trailing = { if (account.photo != null) TextButton({ put(null) }, enabled = !desk.busy) { Text("Remove") } })
    if (pick) CropPhoto("Profile picture", dismiss = { pick = false }) { pick = false; put(it) }
}
