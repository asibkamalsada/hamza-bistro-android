package de.hamzabistro.printstation.core

import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toJavaDuration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

// The reminder to close the till (hamza-bistro-web
// 20261212120000_kasse_close_reminder): 15 minutes before the day's closing
// time, and again 15 minutes after it, while the till is open, the database
// writes a row to till_close_reminders. A device on shift watches it
// (Realtime, a slow poll underneath) and shows an ordinary notification
// whose tap opens the close dialog. Nothing personal is in it.

/** One row of public.till_close_reminders. */
@Serializable
data class TillCloseReminder(
    /** The Leipzig day whose close it reminds of. */
    @SerialName("business_day") val day: String,
    /** "before" or "after" the closing time. */
    val kind: String,
    /** The closing time. */
    @SerialName("close_at") @Serializable(with = InstantSerializer::class) val closeAt: Instant? = null,
    /** What a tap opens: [TillCloseReminders.OPEN]. */
    val open: String = TillCloseReminders.OPEN,
    @SerialName("sent_at") @Serializable(with = InstantSerializer::class) val sentAt: Instant? = null,
) {
    /** One reminder per day and kind. */
    val key: String
        get() = "$day:$kind"

    /** The one after the closing time: the till should be closed by now. */
    val late: Boolean
        get() = kind == AFTER

    companion object {
        const val BEFORE = "before"
        const val AFTER = "after"
    }
}

object TillCloseReminders {
    /** The server update that brought the reminders. */
    const val MIGRATION = "20261212120000_kasse_close_reminder"

    /** What a reminder opens: the close dialog. */
    const val OPEN = "till-close"

    const val COLUMNS = "business_day,kind,close_at,open,sent_at"

    /**
     * How long a reminder is worth showing: the database sends nothing later
     * than this after its moment either. A device that comes on shift late
     * does not show the evening's old reminder.
     */
    val FRESH: Duration = 30.minutes

    /** Where the look starts: [FRESH] before [now]. */
    fun since(now: Instant): Instant = now.minus(FRESH.toJavaDuration())

    /** Whether [reminder] is to be shown at [now]: one that opens the close dialog, sent less than [FRESH] ago. */
    fun fresh(reminder: TillCloseReminder, now: Instant): Boolean {
        if (reminder.open != OPEN) return false
        val sent = reminder.sentAt ?: return false
        return !sent.isBefore(since(now))
    }

    /** `select … where sent_at >= since order by sent_at`. */
    internal fun sinceUrl(base: HttpUrl.Builder, since: Instant): HttpUrl =
        base
            .addQueryParameter("select", COLUMNS)
            .addQueryParameter("sent_at", "gte.$since")
            .addQueryParameter("order", "sent_at.asc")
            .build()
}

/** Which reminders are new to this device: each is shown once, while fresh. */
class TillCloseReminderTracker {
    private val shown = mutableSetOf<String>()

    /** The reminders of [recent] to show now; each only once. */
    fun next(recent: List<TillCloseReminder>, now: Instant): List<TillCloseReminder> =
        recent.filter { TillCloseReminders.fresh(it, now) && shown.add(it.key) }
}

/** The reminders, over PostgREST as the signed-in account: staff may read them. */
interface TillCloseReminderBackend {
    /** The reminders sent since [since], oldest first. Null on a database without them. */
    suspend fun since(since: Instant): List<TillCloseReminder>?
}

class SupabaseTillCloseReminderBackend internal constructor(private val rest: SupabaseRest) : TillCloseReminderBackend {
    constructor(config: SupabaseConfig, http: OkHttpClient, sessions: SessionManager) :
        this(SupabaseRest(config, http, sessions))

    override suspend fun since(since: Instant): List<TillCloseReminder>? =
        rest.call({ it.url(TillCloseReminders.sinceUrl(rest.endpoint(TABLE), since)).get() }) { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                val e = rest.rejected(response.code, body, "till_close_reminders")
                if (e is BackendException && e.missingTable) return@call null
                throw e
            }
            json.decodeFromString(ListSerializer(TillCloseReminder.serializer()), body)
        }

    private companion object {
        const val TABLE = "rest/v1/till_close_reminders"
    }
}

/** What the device knows of the recent reminders. */
data class TillCloseRemindersState(
    /** Null until the database answered once; false on one without reminders. */
    val available: Boolean? = null,
    /** The fresh reminders, oldest first. */
    val recent: List<TillCloseReminder> = emptyList(),
)

/**
 * Keeps the recent reminders in view while on shift: Realtime on
 * till_close_reminders says within a second that one was written, and a slow
 * poll underneath catches a socket that died without saying so, as
 * [RatingWatch] does for the ratings.
 */
class TillCloseReminderWatch(
    private val backend: TillCloseReminderBackend,
    private val logger: Logger,
    private val now: () -> Instant = Instant::now,
    private val poll: Duration = 2.minutes,
    private val missingPoll: Duration = 15.minutes,
    private val debounce: Duration = 400.milliseconds,
) {
    private val _state = MutableStateFlow(TillCloseRemindersState())
    val state: StateFlow<TillCloseRemindersState> = _state.asStateFlow()

    private val asks = Channel<Unit>(Channel.CONFLATED)

    /** Forgets what was read: another account is about to sign in. */
    fun reset() {
        _state.value = TillCloseRemindersState()
    }

    @OptIn(FlowPreview::class)
    suspend fun run(changes: Flow<Unit>): Nothing = coroutineScope {
        asks.trySend(Unit)
        launch { changes.debounce(debounce).collect { asks.send(Unit) } }
        launch {
            while (true) {
                delay(if (_state.value.available == false) missingPoll else poll)
                asks.send(Unit)
            }
        }
        for (ask in asks) look()
        error("the look channel never closes")
    }

    private suspend fun look() {
        try {
            val recent = backend.since(TillCloseReminders.since(now()))
            _state.value =
                if (recent == null) TillCloseRemindersState(available = false) else TillCloseRemindersState(available = true, recent = recent)
        } catch (e: Exception) {
            if (e is CancellationException || e is SignedOutException) throw e
            // What was read last stays: only what is new is shown.
            logger.warn("Till close reminders could not be read", e)
        }
    }
}
