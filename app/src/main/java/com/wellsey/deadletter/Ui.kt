@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.wellsey.deadletter

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wellsey.deadletter.mail.Route
import com.wellsey.deadletter.mail.Sender
import com.wellsey.deadletter.mail.Which

@Composable
fun DeadLetterUi() {
    val account by Store.account.collectAsStateWithLifecycle()
    val task by Store.task.collectAsStateWithLifecycle()

    // Phones like to pause apps once the screen goes off, so keep it on while working
    val view = LocalView.current
    DisposableEffect(task != null) {
        view.keepScreenOn = task != null
        onDispose { view.keepScreenOn = false }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (account == null) SignIn(task) else Home(task)
    }
}

@Composable
private fun SignIn(task: Task?) {
    val ctx = LocalContext.current
    val problem by Store.message.collectAsStateWithLifecycle()
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") } // not saved anywhere until Google accepts it
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState())) {
        AirmailStripe(height = 12.dp)
        Column(Modifier.padding(24.dp)) {
            Image(
                painterResource(R.drawable.ic_launcher_foreground), null,
                Modifier.size(112.dp).clip(RoundedCornerShape(28.dp)).background(Coral).scale(1.5f),
            )
            Spacer(Modifier.height(16.dp))
            Text("Dead Letter", fontSize = 48.sp, lineHeight = 52.sp, fontWeight = FontWeight.Black, letterSpacing = (-1.5).sp)
            Text(
                "Finds every newsletter in your Gmail, gets you off the list and bins the lot.",
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(28.dp))
            Text("Connect your Gmail", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("Google gives each app its own 16-letter password, so this one never sees your real one. Make one, copy it, then paste it here. You need 2-Step Verification switched on first.")
            Spacer(Modifier.height(12.dp))
            FilledTonalButton(onClick = { browse(ctx, "https://myaccount.google.com/apppasswords") }) { Text("Get an app password") }
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                email, { email = it }, Modifier.fillMaxWidth(), label = { Text("Gmail address") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                password, { password = it }, Modifier.fillMaxWidth(), label = { Text("App password") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            problem?.let { Spacer(Modifier.height(12.dp)); Text(it, color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { Store.signIn(email, password) }, modifier = Modifier.fillMaxWidth(),
                enabled = task == null && '@' in email && password.isNotBlank(),
            ) { Text(if (task != null) "Signing in…" else "Connect and scan") }
            Spacer(Modifier.height(16.dp))
            Text(
                "Your phone talks straight to Gmail. Nothing goes to anyone else, and the password is stored encrypted on this phone.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private enum class Tab(val label: String) { SORT("To sort"), NEVER("Never opened"), DONE("Done") }

/** What a confirm box is about to do. */
private data class Plan(val senders: List<Sender>, val unsubscribe: Boolean, val delete: Boolean)

@Composable
private fun Home(task: Task?) {
    val ctx = LocalContext.current
    val senders by Store.senders.collectAsStateWithLifecycle()
    val decisions by Store.decisions.collectAsStateWithLifecycle()
    val message by Store.message.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.SORT) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var open by remember { mutableStateOf<String?>(null) }
    var plan by remember { mutableStateOf<Plan?>(null) }
    var settings by rememberSaveable { mutableStateOf(false) }

    val groups = remember(senders, decisions) {
        val sorted = senders.sortedByDescending { it.uids.size }
        // Someone who ignored an unsubscribe needs sorting again
        val waiting = sorted.filter { s -> decisions[s.email].let { it == null || it.kind == Kind.FINISH || Store.ignoredYou(s, it) } && (s.uids.isNotEmpty() || s.email in decisions) }
            .sortedByDescending { decisions[it.email] != null }
        mapOf(
            Tab.SORT to waiting,
            Tab.NEVER to waiting.filter { it.neverOpened },
            Tab.DONE to sorted.filter { s -> decisions[s.email].let { it != null && it.kind != Kind.FINISH && !Store.ignoredYou(s, it) } }
                .sortedByDescending { decisions[it.email]?.at ?: 0 },
        )
    }
    val shown = groups.getValue(tab)
    val chosen = shown.filter { it.email in picked }
    BackHandler(picked.isNotEmpty()) { picked = emptySet() }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        if (task == null) AirmailStripe() else Working(task)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 72.dp)) {
            item(key = "top") { Top(senders, task != null) { settings = true } }
            message?.let { m ->
                item(key = "message") {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).clip(MaterialTheme.shapes.medium)
                            .background(MaterialTheme.colorScheme.secondaryContainer).padding(start = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(m, Modifier.weight(1f).padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSecondaryContainer)
                        TextButton(onClick = { Store.message.value = null }) { Text("OK") }
                    }
                }
            }
            item(key = "tabs") {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tab.entries.forEach { t ->
                        FilterChip(tab == t, { tab = t; picked = emptySet() }, { Text("${t.label}  ${groups.getValue(t).size}") })
                    }
                }
            }
            if (shown.isEmpty()) item(key = "empty") {
                Text(
                    when {
                        task != null -> "Newsletters will turn up here once the scan finishes."
                        tab == Tab.DONE -> "Senders you've dealt with end up here."
                        tab == Tab.NEVER -> "Nobody here. This lists anyone who's sent you three or more emails that are all still unread."
                        else -> "All clear. Nothing left to sort."
                    },
                    Modifier.padding(horizontal = 20.dp, vertical = 32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (tab != Tab.DONE) item(key = "all") {
                TextButton(onClick = { picked = if (chosen.size == shown.size) emptySet() else shown.map { it.email }.toSet() }, Modifier.padding(horizontal = 8.dp)) {
                    Text(if (chosen.size == shown.size) "Select none" else "Select all ${shown.size}")
                }
            }
            items(shown, key = { it.email }) { s ->
                SenderRow(
                    s, decisions[s.email], s.email in picked,
                    onPick = { picked = if (s.email in picked) picked - s.email else picked + s.email },
                    onOpen = { open = s.email },
                    onFinish = { finish(ctx, s) },
                )
            }
        }
        if (chosen.isNotEmpty()) PickedBar(chosen, task == null) { unsubscribe, delete -> plan = Plan(chosen, unsubscribe, delete) }
    }

    senders.firstOrNull { it.email == open }?.let { s ->
        Details(s, decisions[s.email], task == null, onClose = { open = null }, onPlan = { u, d -> open = null; plan = Plan(listOf(s), u, d) })
    }
    plan?.let { p -> Confirm(p, onClose = { plan = null }) { picked = emptySet() } }
    if (settings) SettingsSheet(task == null) { settings = false }
}

@Composable
private fun Working(task: Task) {
    Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) {
        AirmailStripe(progress = if (task.total > 0) (task.done.toFloat() / task.total).coerceAtLeast(0.02f) else 1f)
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                task.title + if (task.total > 0) "  ${number(task.done)} of ${number(task.total)}" else "…",
                Modifier.weight(1f), fontWeight = FontWeight.SemiBold,
            )
            TextButton(onClick = { Store.stop() }) { Text("Stop") }
        }
    }
}

@Composable
private fun Top(senders: List<Sender>, busy: Boolean, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val scannedAt by Store.scannedAt.collectAsStateWithLifecycle()
    val binned by Store.binned.collectAsStateWithLifecycle()
    Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Dead Letter", Modifier.weight(1f), fontSize = 36.sp, lineHeight = 42.sp, fontWeight = FontWeight.Black, letterSpacing = (-1).sp)
            IconButton(onClick = { Store.scan() }, enabled = !busy) { Icon(Icons.Filled.Refresh, "Scan again") }
            IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Settings") }
        }
        val soft = MaterialTheme.colorScheme.onSurfaceVariant
        Text(
            "${number(senders.sumOf { it.uids.size })} newsletters from ${number(senders.count { it.uids.isNotEmpty() })} senders, " +
                Formatter.formatShortFileSize(ctx, senders.sumOf { it.bytes }),
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            (if (scannedAt == 0L) "Not scanned yet" else "Scanned " + ago(scannedAt).replaceFirstChar { it.lowercase() }) +
                if (binned > 0) ". ${number(binned)} binned so far" else "",
            style = MaterialTheme.typography.bodyMedium, color = soft,
        )
    }
}

@Composable
private fun SenderRow(s: Sender, d: Decision?, picked: Boolean, onPick: () -> Unit, onOpen: () -> Unit, onFinish: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(if (picked) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable(onClick = onOpen).padding(start = 12.dp, end = 20.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Tap the stamp to select, the rest to look closer
        Box(Modifier.selectable(picked, role = Role.Checkbox, onClick = onPick).padding(8.dp)) {
            Box(Modifier.size(44.dp).clip(Stamp).background(if (picked) AirRed else avatar(s.email)), contentAlignment = Alignment.Center) {
                if (picked) Icon(Icons.Filled.Check, "Selected", tint = Color.White)
                else Text(s.name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "@", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Black)
            }
        }
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(s.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val (line, bad) = when {
                d?.kind == Kind.FINISH -> "Needs finishing on their website" to false
                Store.ignoredYou(s, d) -> "Still emailing after you unsubscribed" to true
                d == null && s.dodgy -> "Looks dodgy, might be pretending" to true
                d == null && s.neverOpened -> "Never opened" to false
                else -> s.email to false
            }
            Text(
                line, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        when {
            d?.kind == Kind.FINISH && s.page() != null -> FilledTonalButton(onClick = onFinish) { Text("Finish") }
            d == null || Store.ignoredYou(s, d) -> Text(number(s.uids.size), fontSize = 20.sp, fontWeight = FontWeight.Black)
            else -> RubberStamp(
                when (d.kind) { Kind.KEPT -> "Kept"; Kind.BLOCKED -> "Blocked"; Kind.SPAM -> "Spam"; else -> "Dead" },
                if (d.kind == Kind.KEPT) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun PickedBar(chosen: List<Sender>, ready: Boolean, go: (unsubscribe: Boolean, delete: Boolean) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 12.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp)) {
            Text("${senders(chosen.size)}, ${number(chosen.sumOf { it.uids.size })} emails", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { go(true, true) }, enabled = ready, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = AirRed, contentColor = Color.White),
            ) { Text("Unsubscribe and delete") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { go(true, false) }, enabled = ready, modifier = Modifier.weight(1f)) { Text("Unsubscribe") }
                FilledTonalButton(onClick = { go(false, true) }, enabled = ready, modifier = Modifier.weight(1f)) { Text("Delete") }
            }
        }
    }
}

@Composable
private fun Confirm(p: Plan, onClose: () -> Unit, onGo: () -> Unit) {
    val keepSaved by Store.keepSaved.collectAsStateWithLifecycle()
    var which by remember { mutableStateOf(Which.ALL) }
    val safe = p.senders.filter { !it.dodgy }
    val pages = safe.count { it.route is Route.Page }
    val auto = safe.count { it.route is Route.OneClick || it.route is Route.Mail }
    val stuck = safe.count { it.route == null }
    val dodgy = p.senders.size - safe.size
    val title = when { p.unsubscribe && p.delete -> "Unsubscribe and delete?"; p.unsubscribe -> "Unsubscribe?"; else -> "Delete?" }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (p.unsubscribe) {
                    if (auto > 0) Text("You'll be taken off the list for ${senders(auto)}.")
                    if (pages > 0) Text("${senders(pages)} only ${if (pages == 1) "does" else "do"} it through a website, so you'll get a Finish button.")
                    if (stuck > 0) Text("${senders(stuck)} ${if (stuck == 1) "has" else "have"} no unsubscribe link. Block ${if (stuck == 1) "it" else "them"} instead.")
                    if (dodgy > 0) Text("${senders(dodgy)} ${if (dodgy == 1) "looks" else "look"} dodgy and won't be contacted, as replying tells spammers you're real.")
                }
                if (p.delete) {
                    if (p.unsubscribe) HorizontalDivider()
                    Text("Delete from ${senders(p.senders.size)}:", fontWeight = FontWeight.SemiBold)
                    Column {
                        for ((w, label) in listOf(
                            Which.ALL to "All ${number(p.senders.sumOf { it.uids.size })} newsletters",
                            Which.OLDER_THAN_MONTH to "Only ones over 30 days old", Which.UNREAD to "Only unread ones",
                        )) Row(
                            Modifier.fillMaxWidth().selectable(which == w, role = Role.RadioButton) { which = w }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) { RadioButton(which == w, null); Spacer(Modifier.width(10.dp)); Text(label) }
                    }
                    Text(
                        (if (keepSaved) "Starred and labelled emails are kept. " else "This includes starred and labelled emails. ") +
                            "Deleted ones sit in Gmail's bin for 30 days.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = p.delete || auto + pages > 0,
                onClick = { Store.cleanUp(p.senders, p.unsubscribe, if (p.delete) which else null); onGo(); onClose() },
            ) { Text(if (p.unsubscribe && p.delete) "Do both" else if (p.delete) "Delete" else "Unsubscribe") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
private fun Details(s: Sender, d: Decision?, ready: Boolean, onClose: () -> Unit, onPlan: (Boolean, Boolean) -> Unit) {
    val ctx = LocalContext.current
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Text(s.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(s.email, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            Text("${number(s.uids.size)} emails, ${number(s.unread)} unread, ${Formatter.formatShortFileSize(ctx, s.bytes)}", fontWeight = FontWeight.SemiBold)
            Text(
                (if (s.perMonth >= 1.5) "About ${s.perMonth.toInt()} a month" else "Once a month or less") + ". Last one " + ago(s.last).replaceFirstChar { it.lowercase() },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (s.dodgy) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "Gmail couldn't confirm this came from who it says. Don't unsubscribe, as that tells spammers your address works. Mark it as spam.",
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (s.subjects.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text("Latest", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                s.subjects.forEach { Text(it, Modifier.padding(top = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Spacer(Modifier.height(20.dp))
            val red = ButtonDefaults.buttonColors(containerColor = AirRed, contentColor = Color.White)
            fun mark(kind: Kind?) { Store.decide(listOf(s), kind); onClose() }
            val canLeave = !s.dodgy && s.route != null
            if (s.dodgy) Button(onClick = { Store.spam(listOf(s)); onClose() }, enabled = ready && s.uids.isNotEmpty(), modifier = Modifier.fillMaxWidth(), colors = red) { Text("Mark as spam") }
            else if (canLeave) Button(onClick = { onPlan(true, true) }, enabled = ready, modifier = Modifier.fillMaxWidth(), colors = red) { Text("Unsubscribe and delete") }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (canLeave) FilledTonalButton(onClick = { onPlan(true, false) }, enabled = ready) { Text("Unsubscribe") }
                if (s.uids.isNotEmpty()) FilledTonalButton(onClick = { onPlan(false, true) }, enabled = ready) { Text("Delete") }
                if (s.page() != null && !s.dodgy) FilledTonalButton(onClick = { finish(ctx, s); onClose() }) { Text("Open website") }
                if (d?.kind != Kind.BLOCKED) FilledTonalButton(onClick = { mark(Kind.BLOCKED) }) { Text("Block") }
                if (d == null) FilledTonalButton(onClick = { mark(Kind.KEPT) }) { Text("Keep") }
                else FilledTonalButton(onClick = { mark(null) }) { Text(if (d.kind == Kind.BLOCKED) "Unblock" else "Back to sorting") }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Blocking bins everything new from this address, receipts included. It's done every few hours, so you may see one briefly.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsSheet(ready: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val account by Store.account.collectAsStateWithLifecycle()
    val range by Store.range.collectAsStateWithLifecycle()
    val keepSaved by Store.keepSaved.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            com.wellsey.deadletter.SeasonalSetting()
            Spacer(Modifier.height(8.dp))
            Text("How far back to look", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Range.entries.forEach { r -> FilterChip(range == r, { Store.setRange(r) }, { Text(r.label) }) }
            }
            Text("Used the next time you scan. Deleting only covers what was scanned.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Keep starred and labelled emails", fontWeight = FontWeight.SemiBold)
                    Text("Leaves them alone when deleting", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(keepSaved, { Store.setKeepSaved(it) })
            }
            Spacer(Modifier.height(20.dp))
            Text("Travel bookings", fontWeight = FontWeight.SemiBold)
            Text("Finds flights, hotels, trains and tickets in your mail, to add to Where Next?", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(onClick = { onClose(); ctx.startActivity(Intent(ctx, BookingsActivity::class.java)) }, enabled = ready) { Text("Find bookings") }
            Spacer(Modifier.height(20.dp))
            var opening by remember { mutableStateOf(Opening.isOn(ctx)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Opening animation", fontWeight = FontWeight.SemiBold)
                    Text("Plays when you open Dead Letter", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(opening, { opening = it; Opening.setOn(ctx, it) })
            }
            Spacer(Modifier.height(20.dp))
            HorizontalDivider()
            Spacer(Modifier.height(16.dp))
            Text("Signed in as $account", fontWeight = FontWeight.SemiBold)
            Text(
                "Signing out wipes everything the app knows from this phone. To cut it off completely, delete its app password in your Google account too.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { onClose(); Store.signOut() }, enabled = ready) { Text("Sign out") }
                TextButton(onClick = { browse(ctx, "https://myaccount.google.com/apppasswords") }) { Text("App passwords") }
            }
        }
    }
}

private fun senders(n: Int) = if (n == 1) "1 sender" else "${number(n)} senders"

private fun ago(time: Long): String =
    if (System.currentTimeMillis() - time < DateUtils.MINUTE_IN_MILLIS) "just now"
    else DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

/** The web page for leaving, if there is one. */
private fun Sender.page(): String? = when (val r = route) {
    is Route.Page -> r.url
    is Route.OneClick -> r.url
    else -> null
}

/** Opens their page, and takes it that you'll see it through. If you don't, the next scans will show them still emailing. */
private fun finish(ctx: Context, s: Sender) {
    if (browse(ctx, s.page() ?: return)) Store.decide(listOf(s), Kind.LEFT)
}

private fun browse(ctx: Context, url: String): Boolean = try {
    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    true
} catch (e: ActivityNotFoundException) {
    Store.message.value = "There's no browser to open that with."
    false
}

private val stamps = listOf(0xFF1F4E9E, 0xFF2C7A68, 0xFF7A4B9C, 0xFFA8552A, 0xFF3D5A73, 0xFF93416B).map { Color(it) }
private fun avatar(email: String) = stamps[(email.hashCode() and 0x7fffffff) % stamps.size]
