package de.hamzabistro.printstation.core

import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class TillCloseRemindersTest {
    private val test = TestServer()
    private val store = MemorySessionStore(StoredSession("refresh-0", Account("user-1", null)))
    private val sessions = SessionManager(SupabaseAuth(test.config, test.client) { 0L }, store) { 0L }
    private val backend = SupabaseTillCloseReminderBackend(test.config, test.client, sessions)

    @AfterTest fun close() = test.close()

    private val now = Instant.parse("2026-12-12T21:46:00Z")

    private fun reminder(kind: String, sent: String, day: String = "2026-12-12", open: String = "till-close") =
        TillCloseReminder(day = day, kind = kind, closeAt = Instant.parse("2026-12-12T22:00:00Z"), open = open, sentAt = Instant.parse(sent))

    private val before = reminder("before", "2026-12-12T21:45:00Z")

    // The reads.

    @Test
    fun `reads the reminders sent since, oldest first`() = runBlocking<Unit> {
        test.token("access-1", "refresh-1")
        test.reply(
            200,
            """[{"business_day":"2026-12-12","kind":"before","close_at":"2026-12-12T22:00:00+00:00","open":"till-close",""" +
                """"sent_at":"2026-12-12T21:45:00+00:00"}]""",
        )

        assertEquals(listOf(before), backend.since(Instant.parse("2026-12-12T21:16:00Z")))

        test.server.takeRequest()
        val request = test.server.takeRequest()
        assertEquals("/rest/v1/till_close_reminders", request.url.encodedPath)
        assertEquals(TillCloseReminders.COLUMNS, request.url.queryParameter("select"))
        assertEquals("gte.2026-12-12T21:16:00Z", request.url.queryParameter("sent_at"))
        assertEquals("sent_at.asc", request.url.queryParameter("order"))
    }

    @Test
    fun `is quiet on a database without the reminders`() = runBlocking<Unit> {
        test.token("access-1", "refresh-1")
        test.reply(404, """{"code":"PGRST205","message":"Could not find the table 'public.till_close_reminders' in the schema cache"}""")
        assertNull(backend.since(now))
    }

    @Test
    fun `fails on any other refusal, for the watch to shrug off`() = runBlocking<Unit> {
        test.token("access-1", "refresh-1")
        test.reply(500, """{"code":"XX000","message":"boom"}""")
        assertFailsWith<BackendException> { backend.since(now) }
    }

    @Test
    fun `looks back as far as a reminder is worth showing`() {
        assertEquals(Instant.parse("2026-12-12T21:16:00Z"), TillCloseReminders.since(now))
    }

    // Which to show.

    @Test
    fun `shows a fresh reminder once`() {
        val seen = TillCloseReminderTracker()
        assertEquals(listOf(before), seen.next(listOf(before), now))
        // Read again by Realtime and the poll: once is once.
        assertEquals(emptyList(), seen.next(listOf(before), now))
        val after = reminder("after", "2026-12-12T22:15:00Z")
        assertEquals(listOf(after), seen.next(listOf(before, after), Instant.parse("2026-12-12T22:15:30Z")))
    }

    @Test
    fun `does not show a reminder that is too old by the time it is read`() {
        val seen = TillCloseReminderTracker()
        assertEquals(emptyList(), seen.next(listOf(before), Instant.parse("2026-12-12T22:16:00Z")))
    }

    @Test
    fun `shows only what opens the close dialog`() {
        val seen = TillCloseReminderTracker()
        assertEquals(emptyList(), seen.next(listOf(before.copy(open = "something-else")), now))
    }

    @Test
    fun `the same kind on another day is another reminder`() {
        val seen = TillCloseReminderTracker()
        seen.next(listOf(before), now)
        val tomorrow = before.copy(day = "2026-12-13", sentAt = Instant.parse("2026-12-13T21:45:00Z"))
        assertEquals(listOf(tomorrow), seen.next(listOf(tomorrow), Instant.parse("2026-12-13T21:46:00Z")))
    }

    // The watch.

    private class FakeReminders(var recent: List<TillCloseReminder>?, var failing: Boolean = false) : TillCloseReminderBackend {
        var looks = 0
        var asked: Instant? = null

        override suspend fun since(since: Instant): List<TillCloseReminder>? {
            looks++
            asked = since
            if (failing) throw BackendException(503, "down")
            return recent
        }
    }

    @Test
    fun `reads on a change, keeps the last read when a look fails, and says when there are none`() = runBlocking<Unit> {
        val fake = FakeReminders(emptyList())
        val watch =
            TillCloseReminderWatch(fake, Logger.NONE, now = { now }, poll = kotlin.time.Duration.parse("1h"), debounce = kotlin.time.Duration.ZERO)
        val changes = kotlinx.coroutines.flow.MutableSharedFlow<Unit>()
        val job = launch(kotlinx.coroutines.Dispatchers.Default) { watch.run(changes) }

        suspend fun until(check: (TillCloseRemindersState) -> Boolean) =
            kotlinx.coroutines.withTimeout(5_000) { watch.state.first { check(it) } }

        assertEquals(TillCloseRemindersState(true, emptyList()), until { it.available == true })
        assertEquals(TillCloseReminders.since(now), fake.asked)
        fake.recent = listOf(before)
        kotlinx.coroutines.withTimeout(5_000) { while (changes.subscriptionCount.value == 0) kotlinx.coroutines.delay(10) }
        changes.emit(Unit)
        until { it.recent.size == 1 }
        fake.failing = true
        changes.emit(Unit)
        kotlinx.coroutines.withTimeout(5_000) { while (fake.looks < 3) kotlinx.coroutines.delay(10) }
        assertEquals(listOf(before), watch.state.value.recent)
        fake.failing = false
        fake.recent = null
        changes.emit(Unit)
        assertEquals(TillCloseRemindersState(available = false), until { it.available == false })
        job.cancel()
    }
}
