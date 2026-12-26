package com.wellsey.deadletter

import android.content.Context
import android.content.SharedPreferences
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.wellsey.deadletter.mail.LoginRefused
import com.wellsey.deadletter.mail.Mailbox
import com.wellsey.deadletter.mail.OutOfDate
import com.wellsey.deadletter.mail.Route
import com.wellsey.deadletter.mail.Scan
import com.wellsey.deadletter.mail.Sender
import com.wellsey.deadletter.mail.Smtp
import com.wellsey.deadletter.mail.Unsubscribe
import com.wellsey.deadletter.mail.Which
import com.wellsey.deadletter.mail.secureSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

enum class Range(val label: String, val query: String) {
    MONTHS("3 months", "newer_than:3m"), YEAR("1 year", "newer_than:1y"), ALL("Everything", "")
}

/** What the app is busy with. [total] is 0 until it's known. */
data class Task(val title: String, val done: Int = 0, val total: Int = 0)

/** The app's state, and everything it can do. One job runs at a time. */
object Store {
    private lateinit var app: Context
    private lateinit var vault: Vault
    private lateinit var saved: Saved
    private lateinit var prefs: SharedPreferences
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    private val _account = MutableStateFlow<String?>(null)
    private val _senders = MutableStateFlow<List<Sender>>(emptyList())
    private val _decisions = MutableStateFlow<Map<String, Decision>>(emptyMap())
    private val _task = MutableStateFlow<Task?>(null)
    private val _scannedAt = MutableStateFlow(0L)
    private val _range = MutableStateFlow(Range.YEAR)
    private val _keepSaved = MutableStateFlow(true)
    private val _binned = MutableStateFlow(0)

    val account: StateFlow<String?> = _account
    val senders: StateFlow<List<Sender>> = _senders
    val decisions: StateFlow<Map<String, Decision>> = _decisions
    val task: StateFlow<Task?> = _task
    val scannedAt: StateFlow<Long> = _scannedAt
    val range: StateFlow<Range> = _range
    val keepSaved: StateFlow<Boolean> = _keepSaved
    /** How many emails the app has binned in total. */
    val binned: StateFlow<Int> = _binned

    /** A one-off line for the person: how a job went. */
    val message = MutableStateFlow<String?>(null)

    @Volatile private var validity = 0L

    fun init(ctx: Context) {
        app = ctx
        vault = Vault(ctx)
        saved = Saved(ctx.filesDir)
        prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        _account.value = vault.email
        _decisions.value = saved.decisions()
        saved.scan()?.let { validity = it.uidValidity; _senders.value = it.senders }
        _scannedAt.value = prefs.getLong("scannedAt", 0)
        _range.value = Range.entries.getOrElse(prefs.getInt("range", 1)) { Range.YEAR }
        _keepSaved.value = prefs.getBoolean("keepSaved", true)
        _binned.value = prefs.getInt("binned", 0)
    }

    fun setRange(r: Range) { _range.value = r; prefs.edit().putInt("range", r.ordinal).apply() }
    fun setKeepSaved(on: Boolean) { _keepSaved.value = on; prefs.edit().putBoolean("keepSaved", on).apply() }

    /** They've emailed since you unsubscribed, with three days' grace for it to go through. */
    fun ignoredYou(s: Sender, d: Decision?) = d?.kind == Kind.LEFT && s.last > d.at + 3 * DAY

    // Jobs

    fun signIn(email: String, password: String) = start("Signing in") { beat ->
        val address = email.trim().lowercase()
        val secret = password.filterNot { it.isWhitespace() } // Google shows it with spaces in
        Mailbox.open(address, secret, beat).use { box ->
            vault.save(address, secret)
            _account.value = address
            scan(box)
        }
    }

    fun scan() = start("Looking through your mail") { beat -> open(beat).use { scan(it) } }

    private fun scan(box: Mailbox) {
        _task.value = Task("Looking through your mail")
        val found = box.scan(_range.value.query) { done, total -> _task.value = Task("Looking through your mail", done, total) }
        val seen = found.senders.mapTo(HashSet()) { it.email }
        // Anyone you've dealt with stays on the list, even once their emails have gone
        val gone = _senders.value.filter { it.email !in seen && it.email in _decisions.value }.map { it.copy(uids = emptyList(), unread = 0, bytes = 0) }
        validity = found.uidValidity
        _senders.value = found.senders + gone
        saveScan()
        _scannedAt.value = System.currentTimeMillis()
        prefs.edit().putLong("scannedAt", _scannedAt.value).apply()
    }

    /** Unsubscribes, deletes, or both. Deleting happens even if some senders couldn't be unsubscribed from. */
    fun cleanUp(chosen: List<Sender>, unsubscribe: Boolean, delete: Which?) = start(if (unsubscribe) "Unsubscribing" else "Deleting") { beat ->
        val notes = ArrayList<String>()
        if (unsubscribe) {
            var left = 0
            var toFinish = 0
            var failed = 0
            val safe = chosen.filter { !it.dodgy && it.route != null }
            safe.forEachIndexed { i, s ->
                beat()
                _task.value = Task("Unsubscribing", i, safe.size)
                val kind = leave(s)
                when (kind) { Kind.LEFT -> left++; Kind.FINISH -> toFinish++; else -> failed++ }
                if (kind != null) decide(listOf(s), kind)
            }
            if (left > 0) notes += "Unsubscribed from $left."
            if (toFinish > 0) notes += if (toFinish == 1) "1 needs finishing on its website." else "$toFinish need finishing on their websites."
            if (failed > 0) notes += "Couldn't unsubscribe from $failed. Try again, or block them."
        }
        if (delete != null) {
            val count = take(beat, chosen, "Deleting") { box, uids, moved ->
                box.bin(uids, validity, delete, _keepSaved.value, System.currentTimeMillis(), moved)
            }
            notes += if (count == 0) "Nothing to delete." else "Moved ${number(count)} to Gmail's bin."
        }
        message.value = notes.joinToString(" ").ifEmpty { "None of those have a way to unsubscribe. You can block them instead." }
    }

    private fun leave(s: Sender): Kind? = when (val r = s.route) {
        is Route.OneClick -> {
            // Some sites refuse the automatic request but work fine in a browser
            if (runCatching { Unsubscribe.oneClick(r.url) }.getOrDefault(false)) Kind.LEFT else Kind.FINISH
        }
        is Route.Mail -> try {
            Smtp.send(secureSocket("smtp.gmail.com", 465), vault.email!!, vault.password() ?: throw LoginRefused(""), r)
            Kind.LEFT
        } catch (e: IOException) { null }
        is Route.Page -> Kind.FINISH
        null -> null
    }

    /** Marks as spam: moves what's there to the spam folder, so Gmail learns. */
    fun spam(chosen: List<Sender>) = start("Marking as spam") { beat ->
        val count = take(beat, chosen, "Marking as spam") { box, uids, moved -> box.spam(uids, validity, System.currentTimeMillis(), moved) }
        decide(chosen, Kind.SPAM)
        message.value = "Moved ${number(count)} to Gmail's spam folder."
    }

    private fun take(beat: () -> Unit, chosen: List<Sender>, title: String, go: (Mailbox, List<Long>, (List<Long>) -> Unit) -> Unit): Int {
        val uids = chosen.flatMap { it.uids }
        if (uids.isEmpty()) return 0
        val gone = HashSet<Long>()
        var batches = 0
        _task.value = Task(title, 0, uids.size)
        try {
            open(beat).use { box ->
                go(box, uids) { moved ->
                    gone += moved
                    _task.value = Task(title, minOf(++batches * 500, uids.size), uids.size)
                }
            }
        } finally {
            // Even if it stopped part way, remember what has already gone
            if (gone.isNotEmpty()) {
                _senders.value = _senders.value.map { s ->
                    val left = s.uids.filterNot { it in gone }
                    if (left.size == s.uids.size) s else s.copy(uids = left, unread = minOf(s.unread, left.size), bytes = s.bytes * left.size / s.uids.size)
                }
                saveScan()
                if (title == "Deleting") addBinned(gone.size)
            }
        }
        return gone.size
    }

    fun stop() { job?.cancel() }

    private fun start(title: String, work: (beat: () -> Unit) -> Unit) {
        // A stopped job still has a step to finish, so wait for it to be properly over
        if (job?.isCompleted == false) return
        message.value = null
        _task.value = Task(title)
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val here = this
                    work { here.ensureActive() }
                }
            } catch (e: CancellationException) {
                message.value = "Stopped."
                throw e
            } catch (e: Exception) {
                message.value = explain(e)
            } finally {
                _task.value = null
            }
        }
    }

    private fun explain(e: Exception): String = when (e) {
        is LoginRefused -> "Google didn't accept that. Use an app password (16 letters), not your normal password, and check the address."
        is OutOfDate -> e.message!!
        is UnknownHostException -> "Can't reach Gmail. Are you online?"
        is IOException -> "Lost touch with Gmail (${e.message ?: "no reason given"}). Try again."
        else -> "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
    }

    /** Looks through recent mail for trip bookings. Blocking, so call it off the main thread. */
    fun bookings(beat: () -> Unit, progress: (Int, Int) -> Unit): List<com.wellsey.deadletter.mail.Booking> = open(beat).use { it.bookings(progress) }

    private fun open(beat: () -> Unit) = Mailbox.open(vault.email ?: throw LoginRefused(""), vault.password() ?: throw LoginRefused(""), beat)

    // Decisions

    @Synchronized
    fun decide(chosen: List<Sender>, kind: Kind?) {
        val now = System.currentTimeMillis()
        val names = chosen.map { it.email }
        _decisions.value = if (kind == null) _decisions.value - names.toSet() else _decisions.value + names.map { it to Decision(kind, now) }
        saved.save(_decisions.value)
        if (kind == Kind.BLOCKED) scheduleSweep()
    }

    /** Bins new mail from blocked senders. Runs a few times a day. */
    fun sweep() {
        val blocked = saved.decisions().filterValues { it.kind == Kind.BLOCKED }.mapValues { it.value.at }
        if (blocked.isEmpty() || vault.email == null) return
        val count = open {}.use { it.sweep(blocked) }
        if (count > 0) addBinned(count)
    }

    private fun scheduleSweep() {
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(
            "sweep", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<SweepWorker>(4, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build(),
        )
    }

    fun signOut() {
        job?.cancel()
        WorkManager.getInstance(app).cancelUniqueWork("sweep")
        vault.clear()
        saved.clear()
        prefs.edit().clear().apply()
        _senders.value = emptyList()
        _decisions.value = emptyMap()
        _scannedAt.value = 0
        _binned.value = 0
        _range.value = Range.YEAR
        _keepSaved.value = true
        _account.value = null
    }

    private fun saveScan() = saved.save(Scan(validity, _senders.value))

    @Synchronized
    private fun addBinned(n: Int) {
        _binned.value += n
        prefs.edit().putInt("binned", _binned.value).apply()
    }

    private const val DAY = 86_400_000L
}

fun number(n: Int): String = String.format(java.util.Locale.UK, "%,d", n)
