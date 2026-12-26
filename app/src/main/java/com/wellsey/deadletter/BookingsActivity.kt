package com.wellsey.deadletter

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wellsey.deadletter.mail.Booking
import com.wellsey.deadletter.mail.upcoming
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Finds trip bookings in your mail (flights, hotels, trains, events) and sends them to Where Next?. Also opened by Where Next? itself. */
class BookingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val from = intent.getStringExtra("from")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val to = intent.getStringExtra("to")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        setContent { DeadLetterTheme { SeasonalTheme { BookingsScreen(from, to) { finish() } } } }
    }
}

private const val WHERE_NEXT = "com.wellsey.wherenext"

private fun whereNext() = Intent("$WHERE_NEXT.ADD").setPackage(WHERE_NEXT)

@Composable
private fun BookingsScreen(from: LocalDate?, to: LocalDate?, back: () -> Unit) {
    val ctx = LocalContext.current
    var found by remember { mutableStateOf<List<Booking>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf(0 to 0) }
    var round by remember { mutableStateOf(0) }
    val hasWhereNext = remember { ctx.packageManager.resolveActivity(whereNext(), 0) != null }
    val signedIn = Store.account.value != null

    LaunchedEffect(round) {
        if (!signedIn) return@LaunchedEffect
        found = null; problem = null
        try {
            val all = withContext(Dispatchers.IO) { Store.bookings({}) { d, t -> done = d to t } }
            found = all.upcoming(LocalDate.now())
        } catch (e: Exception) {
            problem = if (e is com.wellsey.deadletter.mail.LoginRefused) "Gmail didn't accept the saved sign-in. Sign in again in Dead Letter."
            else "Couldn't look through your mail (${e.message ?: "no connection"}). Try again."
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Travel bookings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        val list = found
        when {
            !signedIn -> Note("Sign in to Dead Letter first, then come back here.")
            problem != null -> Column(Modifier.padding(20.dp)) {
                Text(problem!!)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { round++ }) { Text("Try again") }
            }
            list == null -> Column(Modifier.padding(20.dp)) {
                Text("Looking for flights, hotels, trains and tickets in your mail…")
                Spacer(Modifier.height(12.dp))
                if (done.second > 0) LinearProgressIndicator({ done.first / done.second.toFloat() }, Modifier.fillMaxWidth())
                else CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text("Only emails that look like bookings are opened, and only on this phone.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            list.isEmpty() -> Note("No upcoming bookings found in the last year of mail. This finds bookings that come with " +
                "the details built in, which most airlines, hotels, rail and ticket sites do. Some only send a PDF; add those in Where Next? by hand.")
            else -> {
                val (during, other) = if (from != null && to != null) list.partition { !it.date.isBefore(from) && !it.date.isAfter(to) } else list to emptyList()
                LazyColumn(contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!hasWhereNext) item { Text("Get Where Next? from Knock-Off to add these to a trip.", color = MaterialTheme.colorScheme.error) }
                    if (from != null && to != null) item { Heading(if (during.isEmpty()) "Nothing during this trip" else "During this trip") }
                    items(during) { BookingCard(it, hasWhereNext) }
                    if (other.isNotEmpty()) item { Heading(if (from != null) "Other upcoming bookings" else "Upcoming") }
                    items(other) { BookingCard(it, hasWhereNext) }
                }
            }
        }
    }
}

@Composable
private fun Note(s: String) = Text(s, Modifier.padding(20.dp))

@Composable
private fun Heading(s: String) = Text(s, Modifier.padding(top = 8.dp), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun BookingCard(b: Booking, hasWhereNext: Boolean) {
    val ctx = LocalContext.current
    var sent by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(b.kind.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Text(b.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(b.date.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy")) + (b.time?.let { ", " + it.format(DateTimeFormatter.ofPattern("HH:mm")) } ?: ""))
            if (b.place.isNotEmpty()) Text(b.place, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (b.notes.isNotEmpty()) Text(b.notes, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (b.ref.isNotEmpty()) Text("Booking ${b.ref}", fontWeight = FontWeight.SemiBold)
            Text("From: ${b.subject}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Spacer(Modifier.height(10.dp))
            if (hasWhereNext) {
                val label = if (sent) "Sent to Where Next?" else "Add to Where Next?"
                val go = {
                    val i = whereNext().putExtra("name", b.name).putExtra("place", b.place).putExtra("date", b.date.toString())
                        .putExtra("time", b.time?.toString()).putExtra("ref", b.ref).putExtra("notes", b.notes)
                    try { ctx.startActivity(i); sent = true } catch (_: Exception) {
                        Toast.makeText(ctx, "Update Where Next? from Knock-Off first", Toast.LENGTH_LONG).show()
                    }
                }
                if (sent) OutlinedButton(onClick = go) { Text(label) } else Button(onClick = go) { Text(label) }
            }
        }
    }
}
