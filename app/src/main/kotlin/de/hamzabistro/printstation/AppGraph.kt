package de.hamzabistro.printstation

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import de.hamzabistro.printstation.alarm.AlarmPlayer
import de.hamzabistro.printstation.calls.TextSender
import de.hamzabistro.printstation.core.AddressRequestPlacer
import de.hamzabistro.printstation.core.AddressRequestWatch
import de.hamzabistro.printstation.core.AddressRequestsState
import de.hamzabistro.printstation.core.AddressSmsSender
import de.hamzabistro.printstation.core.AlarmDecision
import de.hamzabistro.printstation.core.AlarmPolicy
import de.hamzabistro.printstation.core.ApkDownload
import de.hamzabistro.printstation.core.BestsellerRanking
import de.hamzabistro.printstation.core.CallWatch
import de.hamzabistro.printstation.core.CallsState
import de.hamzabistro.printstation.core.CardChoice
import de.hamzabistro.printstation.core.CardTerminal
import de.hamzabistro.printstation.core.CardTerminals
import de.hamzabistro.printstation.core.CounterDevice
import de.hamzabistro.printstation.core.DeviceReport
import de.hamzabistro.printstation.core.Eta
import de.hamzabistro.printstation.core.FilePrintLog
import de.hamzabistro.printstation.core.GitHubReleases
import de.hamzabistro.printstation.core.IssueWatch
import de.hamzabistro.printstation.core.IssuesState
import de.hamzabistro.printstation.core.Logger
import de.hamzabistro.printstation.core.OrderQueue
import de.hamzabistro.printstation.core.OrdersRealtime
import de.hamzabistro.printstation.core.PhoneOrders
import de.hamzabistro.printstation.core.PrintStation
import de.hamzabistro.printstation.core.PrinterException
import de.hamzabistro.printstation.core.QueueState
import de.hamzabistro.printstation.core.RatingWatch
import de.hamzabistro.printstation.core.RatingsState
import de.hamzabistro.printstation.core.SupabaseTillCloseReminderBackend
import de.hamzabistro.printstation.core.TillCloseReminderWatch
import de.hamzabistro.printstation.core.TillCloseRemindersState
import de.hamzabistro.printstation.core.Reprints
import de.hamzabistro.printstation.core.SessionManager
import de.hamzabistro.printstation.core.SignedOutException
import de.hamzabistro.printstation.core.StaffOrder
import de.hamzabistro.printstation.core.SupabaseAddressRequestBackend
import de.hamzabistro.printstation.core.SupabaseAuth
import de.hamzabistro.printstation.core.SupabaseConfig
import de.hamzabistro.printstation.core.SupabaseCardTerminalBackend
import de.hamzabistro.printstation.core.SupabaseCounterBackend
import de.hamzabistro.printstation.core.SupabasePartStornoBackend
import de.hamzabistro.printstation.core.SupabaseStornoBackend
import de.hamzabistro.printstation.core.SupabaseDevicesBackend
import de.hamzabistro.printstation.core.SupabaseDishSalesBackend
import de.hamzabistro.printstation.core.SupabaseHistoryBackend
import de.hamzabistro.printstation.core.SupabaseInvoiceBackend
import de.hamzabistro.printstation.core.SupabaseIncomingCallsBackend
import de.hamzabistro.printstation.core.SupabaseIssuesBackend
import de.hamzabistro.printstation.core.SupabaseMenuBackend
import de.hamzabistro.printstation.core.SupabaseKassenausfallBackend
import de.hamzabistro.printstation.core.SupabaseKassenbuchBackend
import de.hamzabistro.printstation.core.SupabaseCardReportBackend
import de.hamzabistro.printstation.core.SupabaseNachschauBackend
import de.hamzabistro.printstation.core.SupabaseOpsBackend
import de.hamzabistro.printstation.core.SupabasePhoneOrderBackend
import de.hamzabistro.printstation.core.SupabasePrintBackend
import de.hamzabistro.printstation.core.SupabaseRatingsBackend
import de.hamzabistro.printstation.core.SupabaseReceiptBackend
import de.hamzabistro.printstation.core.SupabaseShopBackend
import de.hamzabistro.printstation.core.SupabaseStaffBackend
import de.hamzabistro.printstation.core.Till
import de.hamzabistro.printstation.core.UpdateChecker
import de.hamzabistro.printstation.core.UpdateInstaller
import de.hamzabistro.printstation.printer.BlePrinter
import de.hamzabistro.printstation.queue.PendingSteps
import de.hamzabistro.printstation.security.KeystoreSessionStore
import de.hamzabistro.printstation.station.Role
import de.hamzabistro.printstation.station.StationSettings
import de.hamzabistro.printstation.station.StationState
import de.hamzabistro.printstation.station.wire
import de.hamzabistro.printstation.ui.ShopView
import de.hamzabistro.printstation.update.AndroidApkInstaller
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The app's objects, made once per process. By hand rather than with a DI
 * framework: there are a few dozen of them, and each is plain to see here.
 */
class AppGraph(context: Context) {
    private val context = context.applicationContext

    val logger: Logger = AndroidLogger

    /** Milliseconds since boot: intervals that a clock change cannot bend. */
    private val monotonic: () -> Long = SystemClock::elapsedRealtime

    /**
     * For the work that outlives a screen: the queue, the steps on their undo
     * window. A failure nothing caught is logged and ends only its own
     * coroutine, never the app: the queue and the alarm run on regardless.
     */
    val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> logger.warn("Background work failed", e) }
        )

    val config = SupabaseConfig(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_KEY)

    private val http: OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()

    val sessions = SessionManager(SupabaseAuth(config, http, monotonic), KeystoreSessionStore(this.context), monotonic)

    val backend = SupabasePrintBackend(config, http, sessions, logger)

    val staff = SupabaseStaffBackend(config, http, sessions)

    /** Opening and closing the shop, and its delivery hours. */
    val shop = SupabaseShopBackend(config, http, sessions)

    /**
     * Whether the shop takes orders, as last read or switched — one line
     * for the queue and the hours screen alike, so they never disagree.
     */
    val shopView = MutableStateFlow(ShopView())

    /** "Letzte Bestellungen" and today's takings. */
    val history = SupabaseHistoryBackend(config, http, sessions)

    /** A past sale's receipts, for reprinting from the Verlauf (#110). */
    val receipts = SupabaseReceiptBackend(config, http, sessions)

    /** "Rechnung an …" on a paid sale's receipt (#113). */
    val invoices = SupabaseInvoiceBackend(config, http, sessions)

    /** Kassen-Nachschau: the files a tax inspection is handed (hamza-bistro-web 20261127190000_kassen_nachschau). */
    val nachschau = SupabaseNachschauBackend(config, http, sessions)

    /** Who hears about orders, the print stations, the address check. */
    val devices = SupabaseDevicesBackend(config, http, sessions)

    /** What is sold out, and what a dish is and costs. */
    val menu = SupabaseMenuBackend(config, http, sessions)

    /** "Neue Bestellung": phone and walk-in orders, typed in on the tablet (#9). */
    val phoneOrders = SupabasePhoneOrderBackend(config, http, sessions)

    /** The database's till, which the Kasse is an input device of (hamza-bistro-web#225). */
    val counter = SupabaseCounterBackend(config, http, sessions, ::counterDevice)

    /** The S-POS phones "Karte" names (hamza-bistro-web 20261128100000_card_terminals). */
    private val cardTerminalBackend = SupabaseCardTerminalBackend(config, http, sessions)

    /** The S-POS phones, switched-off ones included; empty until read, and on a database without them. */
    val cardTerminals = MutableStateFlow<List<CardTerminal>>(emptyList())

    /** Reads the S-POS phones again. A failure keeps what was known: "Karte" still works, phone unknown at worst. */
    suspend fun refreshCardTerminals() {
        try {
            cardTerminals.value = cardTerminalBackend.list()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn("Reading the S-POS phones failed: ${e.javaClass.simpleName}")
        }
    }

    /** What "Karte" does on this device now. */
    fun cardChoice(): CardChoice = CardTerminals.choice(cardTerminals.value, settings.device.value.cardTerminal)

    /** A phone picked with "Karte": this device's usual one from now on. */
    fun rememberCardTerminal(terminal: CardTerminal) {
        if (settings.device.value.cardTerminal != terminal.id) settings.update { it.copy(cardTerminal = terminal.id) }
    }

    /** Storno: a delivered order taken back by a second Beleg (hamza-bistro-web 20261127100000_storno). */
    val stornos = SupabaseStornoBackend(config, http, sessions, ::counterDevice)

    /** Teilstorno: part of a delivered order taken back (hamza-bistro-web 20261128200000_teilstorno). */
    val partStornos = SupabasePartStornoBackend(config, http, sessions, ::counterDevice)

    /** The Kassenbuch: float, Geldtransit, private money, the count (hamza-bistro-web 20261128130000_kassenbuch). */
    val kassenbuch = SupabaseKassenbuchBackend(config, http, sessions, ::counterDevice)

    /** The Kassenausfall: the outage note and the paper Notbelege entered afterwards (hamza-bistro-web 20261128140000_kassenausfall). */
    val kassenausfall = SupabaseKassenausfallBackend(config, http, sessions, ::counterDevice)

    /** The S-POS Tagesabgleich: each phone's day total as S-POS shows it (hamza-bistro-web 20261205110000_card_reconcile). */
    val cardReports = SupabaseCardReportBackend(config, http, sessions, ::counterDevice)

    /** The Kasse: one for the process, so a sale being paid outlives its screen. Keeps nothing on the device. */
    val till = Till(counter, newId = { UUID.randomUUID().toString() }, logger)

    /** The dishes the Kasse shows first: worked out once a day from what was sold. */
    val bestsellers = BestsellerRanking(SupabaseDishSalesBackend(config, http, sessions), now = Instant::now, logger = logger)

    val realtime = OrdersRealtime(config, http, sessions, logger, monotonic)

    /** The customers' problem reports: ☰ → "Reklamationen" (hamza-bistro-web#88). */
    val issues = SupabaseIssuesBackend(config, http, sessions)

    /** The customers' ratings: stars in the history, a chime for a bad one (hamza-bistro-web#89). */
    val ratings = SupabaseRatingsBackend(config, http, sessions)

    /** The reminders to close the till (hamza-bistro-web 20261212120000_kasse_close_reminder). */
    val tillCloseReminders = SupabaseTillCloseReminderBackend(config, http, sessions)

    /** The monitoring: the lines above the queue and "Überwachung" (hamza-bistro-web#92). */
    val ops = SupabaseOpsBackend(config, http, sessions)

    val settings = StationSettings(this.context)

    /** Not in a backup, like everything else: see data_extraction_rules.xml. */
    private val printLog = FilePrintLog(File(this.context.noBackupFilesDir, "print-log.json"))

    /** What the print station is doing, for the screen. */
    val stationState = MutableStateFlow<StationState>(StationState.Stopped)

    // -----------------------------------------------------------------------
    // The queue
    // -----------------------------------------------------------------------

    /**
     * Runs [body] while somebody is signed in, for ever: it waits out a
     * sign-out and starts again with the next account. Anything else that
     * stops [body] — any exception or error — is logged and [body] starts
     * again after [RUNNER_RETRY], so one bad answer never ends the queue,
     * nor the app.
     */
    private fun signedInRunner(what: String, body: suspend () -> Unit): Flow<Nothing> = flow {
        while (true) {
            sessions.account.first { it != null }
            try {
                body()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SignedOutException) {
                logger.warn("$what stopped: signed out")
                sessions.account.first { it == null }
            } catch (e: Throwable) {
                logger.warn("$what failed, starting again", e)
                delay(RUNNER_RETRY)
            }
        }
    }

    /** The open orders, read for the screen and the alarm alike. */
    val queue =
        OrderQueue(
            backend = staff,
            logger = logger,
            now = monotonic,
            wallClock = System::currentTimeMillis,
            report = ::deviceReport,
        )

    /**
     * Keeps [queue] read while anybody — the queue screen, the shift service
     * — collects [liveQueue]. Waits out a sign-out and starts again with the
     * next account, so it never ends while somebody listens.
     */
    private val queueRunner =
        signedInRunner("The queue") {
                queue.reset()
                queue.run(realtime.changes(OrdersRealtime.Watch.ALL))
            }
            .shareIn(scope, SharingStarted.WhileSubscribed(5_000))

    /** The queue as it is read, kept fresh for as long as it is collected. */
    val liveQueue: Flow<QueueState> = merge(queueRunner, queue.state)

    /** What this device says about itself while it is on shift; nothing while it is not. */
    private fun deviceReport(): DeviceReport? {
        val device = settings.device.value
        if (device.role != Role.STAFF || !device.onShift) return null
        return DeviceReport(settings.stationId, deviceLabel(), device.alarm.newOrders.wire, BuildConfig.VERSION_NAME)
    }

    /** This device as the till records it. */
    private fun counterDevice() =
        CounterDevice(settings.stationId, deviceLabel(), Build.MANUFACTURER.orEmpty(), Build.MODEL.orEmpty(), BuildConfig.VERSION_NAME)

    /**
     * What this device is called on the site — on "Wer von Bestellungen
     * erfährt", and in the Kassensturz beside what it delivered. Unnamed, it
     * goes by its model, which beats "Unbenanntes Gerät" on the list.
     */
    fun deviceLabel(): String = settings.device.value.label.trim().ifEmpty { Build.MODEL }

    /**
     * The minutes the ETA buttons are built around, from the dishes and the
     * ring, the wait for the order's kitchen slot, plus busy mode's while it
     * is on at [now].
     */
    fun suggestedEta(order: StaffOrder, prep: Map<Long, Int>, now: Instant): Int =
        Eta.estimate(order, prep, shopView.value.hours?.busyMinutes(now) ?: 0, now)

    val steps =
        PendingSteps(
            scope = scope,
            backend = staff,
            queue = queue,
            logger = logger,
            undoSeconds = { settings.device.value.undoSeconds },
            now = System::currentTimeMillis,
        )

    // -----------------------------------------------------------------------
    // The problem reports
    // -----------------------------------------------------------------------

    /** How many reports are open, for the badge and the chime. */
    val issueWatch = IssueWatch(issues, logger)

    /** Keeps [issueWatch] counting while anybody collects [liveIssues], through sign-outs, as [queueRunner] does. */
    private val issueRunner =
        signedInRunner("The problem reports") {
                issueWatch.reset()
                issueWatch.run(realtime.changes(OrdersRealtime.Watch.ISSUES))
            }
            .shareIn(scope, SharingStarted.WhileSubscribed(5_000))

    /** The open reports as counted, kept fresh for as long as it is collected. */
    val liveIssues: Flow<IssuesState> = merge(issueRunner, issueWatch.state)

    // -----------------------------------------------------------------------
    // The ratings
    // -----------------------------------------------------------------------

    /** The last day's ratings, for "Schlechte Bewertung". */
    val ratingWatch = RatingWatch(ratings, logger)

    /** Keeps [ratingWatch] reading while anybody collects [liveRatings], through sign-outs, as [issueRunner] does. */
    private val ratingRunner =
        signedInRunner("The ratings") {
                ratingWatch.reset()
                ratingWatch.run(realtime.changes(OrdersRealtime.Watch.RATINGS))
            }
            .shareIn(scope, SharingStarted.WhileSubscribed(5_000))

    /** The last day's ratings as read, kept fresh for as long as it is collected. */
    val liveRatings: Flow<RatingsState> = merge(ratingRunner, ratingWatch.state)

    // -----------------------------------------------------------------------
    // The reminders to close the till
    // -----------------------------------------------------------------------

    /** The fresh reminders to close the till, for the shift's notification. */
    val tillCloseReminderWatch = TillCloseReminderWatch(tillCloseReminders, logger)

    /** Keeps [tillCloseReminderWatch] reading while anybody collects [liveTillCloseReminders], as [ratingRunner] does. */
    private val tillCloseReminderRunner =
        signedInRunner("The till close reminders") {
                tillCloseReminderWatch.reset()
                tillCloseReminderWatch.run(realtime.changes(OrdersRealtime.Watch.TILL_CLOSE))
            }
            .shareIn(scope, SharingStarted.WhileSubscribed(5_000))

    /** The fresh reminders as read, kept fresh for as long as it is collected: on shift. */
    val liveTillCloseReminders: Flow<TillCloseRemindersState> = merge(tillCloseReminderRunner, tillCloseReminderWatch.state)

    // -----------------------------------------------------------------------
    // The calls
    // -----------------------------------------------------------------------

    /**
     * Who is calling the shop's phone: filed by the app on that phone,
     * shown by the one that takes the orders (hamza-bistro-web:
     * 20261013120000_incoming_calls).
     */
    val calls = SupabaseIncomingCallsBackend(config, http, sessions)

    /** The last minutes' calls, for the banner. */
    val callWatch = CallWatch(calls, logger)

    /** Keeps [callWatch] reading while anybody collects [liveCalls], through sign-outs, as [ratingRunner] does. */
    private val callRunner =
        signedInRunner("The calls") {
                callWatch.reset()
                callWatch.run(realtime.changes(OrdersRealtime.Watch.CALLS))
            }
            .shareIn(scope, SharingStarted.WhileSubscribed(5_000))

    /** The last minutes' calls as read, kept fresh for as long as it is collected. */
    val liveCalls: Flow<CallsState> = merge(callRunner, callWatch.state)

    // -----------------------------------------------------------------------
    // The address by SMS
    // -----------------------------------------------------------------------

    /**
     * The links texted to callers to type their address into, and the phone
     * orders waiting for them (hamza-bistro-web:
     * 20261013170000_address_requests).
     */
    val addressRequests = SupabaseAddressRequestBackend(config, http, sessions)

    /** The last day's links, for the call order screens and the waiting cards. */
    val addressWatch = AddressRequestWatch(addressRequests, logger)

    /** This phone's SIM, for the texts: only with "SMS-Links senden" on. */
    val texts = TextSender(this.context)

    /**
     * Puts a waiting basket into the kitchen once its caller has typed the
     * address, on the device that took it — with the minutes an incoming
     * order would be offered: cooking, the ride to the ring, busy mode's.
     */
    private val addressPlacer =
        AddressRequestPlacer(
            requests = addressRequests,
            orders = phoneOrders,
            logger = logger,
            minutes = { items, postalCode, zone ->
                val travel = Eta.travelMinutes(postalCode, zone)
                val busy = shopView.value.hours?.busyMinutes(Instant.now()) ?: 0
                Eta.quote(Eta.prepMinutes(items, queue.state.value.prep), travel, busy).coerceIn(PhoneOrders.ETA_MIN, PhoneOrders.ETA_MAX)
            },
        )

    /** This device watches the links only to send their texts: "SMS-Links senden" on, and not on shift. */
    private fun textsOnly(): Boolean = settings.device.value.let { it.sendTexts && !it.onShift }

    private val textSender =
        AddressSmsSender(
            backend = addressRequests,
            logger = logger,
            enabled = { settings.device.value.sendTexts && texts.canSend() },
            send = texts::send,
        )

    /**
     * Keeps [addressWatch] reading — and, beside it, places what has its
     * address and sends what this phone is to send — while anybody collects
     * [liveAddressRequests], through sign-outs, as [callRunner] does.
     */
    private val addressRunner =
        signedInRunner("The address links") {
                addressWatch.reset()
                coroutineScope {
                    // Not from a phone that is only here to send the texts: it reads neither the queue nor the
                    // hours, so its "fertig in" would be a guess, and it may be signed in as the tablet is.
                    launch { addressPlacer.run(addressWatch.state) { sessions.account.value?.userId?.takeUnless { textsOnly() } } }
                    launch { textSender.run(addressWatch.state) }
                    addressWatch.run(realtime.changes(OrdersRealtime.Watch.ADDRESS_REQUESTS))
                }
            }
            .shareIn(scope, SharingStarted.WhileSubscribed(5_000))

    /** The last day's links as read, kept fresh — and acted on — for as long as it is collected. */
    val liveAddressRequests: Flow<AddressRequestsState> = merge(addressRunner, addressWatch.state)

    // -----------------------------------------------------------------------
    // A newer build
    // -----------------------------------------------------------------------

    /**
     * Whether CI has published a newer APK than this one, from GitHub: a
     * host of its own, so a slow or refusing GitHub holds up no call to the
     * shop's database.
     */
    val updates =
        UpdateChecker(
            source = GitHubReleases(http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build(), "HamzaTeam/${BuildConfig.VERSION_NAME}"),
            installed = BuildConfig.VERSION_CODE,
            logger = logger,
            now = monotonic,
        )

    /**
     * "Installieren": that APK fetched here and handed to Android's
     * installer, with no browser in between. Given minutes rather than the
     * seconds every other call gets: it is megabytes, perhaps on a phone's
     * weak signal.
     */
    val installer =
        UpdateInstaller(
            source = ApkDownload(http.newBuilder().callTimeout(5, TimeUnit.MINUTES).build(), "HamzaTeam/${BuildConfig.VERSION_NAME}"),
            dir = File(this.context.cacheDir, AndroidApkInstaller.DIR),
            device = AndroidApkInstaller(this.context),
            logger = logger,
        )

    // -----------------------------------------------------------------------
    // The alarm
    // -----------------------------------------------------------------------

    val alarmPolicy = AlarmPolicy()

    val alarmPlayer = AlarmPlayer(this.context)

    /** What the alarm is doing, for the alarm screen and the queue's banner. */
    val alarm = MutableStateFlow(AlarmDecision())

    /** Bumped to have the alarm decide again at once — after "Stumm". */
    val alarmPoke = MutableStateFlow(0)

    /** "Stumm": what rings now stays quiet for a while; an order still waiting rings again after. */
    fun silence() {
        alarmPolicy.silence(Instant.now(), settings.device.value.alarm.silenceSeconds)
        alarmPlayer.stopLoop()
        alarmPoke.value++
    }

    // -----------------------------------------------------------------------
    // Printing
    // -----------------------------------------------------------------------

    private var printer: BlePrinter? = null

    /**
     * The printer at [address]. One object for the service, the test print
     * and a ticket by hand: the printer takes one connection at a time, and
     * this is where tickets queue for it.
     */
    @Synchronized
    fun printer(address: String): BlePrinter =
        printer?.takeIf { it.address == address }
            ?: BlePrinter(context, address, logger).also {
                printer?.close()
                printer = it
            }

    fun station(printer: BlePrinter) =
        PrintStation(
            backend = backend,
            printer = printer,
            log = printLog,
            station = settings.stationId,
            label = STATION_LABEL,
            lang = TICKET_LANG,
            bagSlip = { settings.bagSlip },
            logger = logger,
            now = monotonic,
            wallClock = System::currentTimeMillis,
        )

    /**
     * One order's ticket on this device's printer, by hand: a second copy, a
     * jammed one, or the first on a device that does not print by itself.
     * Recorded as printed, as the site's "Bon drucken" does.
     */
    suspend fun printByHand(order: StaffOrder) {
        val chosen = settings.printer ?: throw PrinterException("no printer chosen")
        val ticket =
            backend.ticket(order.id, TICKET_LANG, settings.bagSlip) ?: throw PrinterException("the order is gone")
        withTimeoutOrNull(TICKET_TIMEOUT) { printer(chosen.address).print(ticket) }
            ?: throw PrinterException("the printer did not answer")
        printLog.markDone(listOf(order.id))
        runCatching { backend.finish(order.id, true) }
        queue.refresh()
    }

    /**
     * The customer's receipt of a counter sale's order, on this device's
     * printer. A [copy] — a reprint from the Verlauf — says "KOPIE" on top.
     */
    suspend fun printReceipt(order: String, copy: Boolean = false) {
        val chosen = settings.printer ?: throw PrinterException("no printer chosen")
        val receipt = backend.receipt(order, TICKET_LANG) ?: throw PrinterException("there is no receipt for this sale")
        withTimeoutOrNull(TICKET_TIMEOUT) { printer(chosen.address).print(copied(receipt, copy)) }
            ?: throw PrinterException("the printer did not answer")
    }

    /** The receipt of an order's Storno, on this device's printer; "KOPIE" on top for a [copy]. */
    suspend fun printStornoReceipt(order: String, copy: Boolean = false) {
        val chosen = settings.printer ?: throw PrinterException("no printer chosen")
        val receipt = backend.stornoReceipt(order, TICKET_LANG) ?: throw PrinterException("there is no signed Storno for this order")
        withTimeoutOrNull(TICKET_TIMEOUT) { printer(chosen.address).print(copied(receipt, copy)) }
            ?: throw PrinterException("the printer did not answer")
    }

    /** The receipt of one of an order's Teilstornos, on this device's printer; "KOPIE" on top for a [copy]. */
    suspend fun printPartStornoReceipt(order: String, partStorno: String, copy: Boolean = false) {
        val chosen = settings.printer ?: throw PrinterException("no printer chosen")
        val receipt =
            backend.partStornoReceipt(order, partStorno, TICKET_LANG) ?: throw PrinterException("there is no signed Teilstorno of this order")
        withTimeoutOrNull(TICKET_TIMEOUT) { printer(chosen.address).print(copied(receipt, copy)) }
            ?: throw PrinterException("the printer did not answer")
    }

    /** A sale's receipt as a Bewirtungsbeleg (#113), on this device's printer; "KOPIE" on top for a [copy]. */
    suspend fun printBewirtung(order: String, copy: Boolean = false) {
        val chosen = settings.printer ?: throw PrinterException("no printer chosen")
        val receipt = backend.bewirtungReceipt(order, TICKET_LANG) ?: throw PrinterException("there is no receipt for this sale")
        withTimeoutOrNull(TICKET_TIMEOUT) { printer(chosen.address).print(copied(receipt, copy)) }
            ?: throw PrinterException("the printer did not answer")
    }

    private fun copied(receipt: ByteArray, copy: Boolean): ByteArray = if (copy) Reprints.markCopy(receipt) else receipt

    /**
     * A dish's photo, for the preview beside its form: at most
     * [PHOTO_PREVIEW_BYTES], over HTTPS like everything else, or null.
     */
    suspend fun photoPreview(url: String): ByteArray? =
        withContext(Dispatchers.IO) {
            val address = url.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return@withContext null
            runCatching {
                http.newCall(Request.Builder().url(address).build()).execute().use { response ->
                    val source = response.body.source()
                    // More than the limit buffered is too big, whatever the length header said.
                    if (!response.isSuccessful || source.request(PHOTO_PREVIEW_BYTES + 1)) null
                    else source.buffer.readByteArray()
                }
            }.getOrNull()
        }

    companion object {
        private const val PHOTO_PREVIEW_BYTES = 2L * 1024 * 1024

        /** How the station is listed under "Druckstationen" on /orders/settings. */
        const val STATION_LABEL = "Android-App"

        /** The kitchen's language. */
        const val TICKET_LANG = "de"

        private val TICKET_TIMEOUT = 20.seconds

        /** How long a runner that failed waits before it starts again. */
        private val RUNNER_RETRY = 5.seconds
    }
}

/**
 * The core's log, into logcat. Only this app and adb read it, and nothing
 * the core logs carries a token or what is on a ticket.
 */
private object AndroidLogger : Logger {
    private const val TAG = "HamzaTeam"

    override fun info(message: String) {
        Log.i(TAG, message)
    }

    override fun warn(message: String, error: Throwable?) {
        Log.w(TAG, if (error == null) message else "$message: ${error.message}")
    }
}
