package de.pierelucas.openjobnet.local

import de.pierelucas.openjobnet.api.JobModel
import de.pierelucas.openjobnet.api.JobContact
import de.pierelucas.openjobnet.letter.LlmProviders
import de.pierelucas.openjobnet.api.JobSource
import de.pierelucas.openjobnet.postal.Postal
import de.pierelucas.openjobnet.postal.Order
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchPlannerTest {
    private fun draft(
        id: String,
        recipient: String = "bewerbung@firma.de",
        status: DraftStatus = DraftStatus.Draft,
        held: Boolean = false,
        kind: DraftKind = DraftKind.Application,
        created: Long = 0,
        jobId: Int = id.hashCode(),
    ) = CoverDraft(
        id = id,
        kind = kind,
        job = JobSnapshot(id = jobId),
        recipient = recipient,
        status = status,
        createdAt = created,
        templateFallback = held,
    )

    @Test
    fun planKeepsOnlyDraftsThatMayBeSent() {
        val drafts = listOf(
            draft("ok"),
            draft("sent", status = DraftStatus.Sent),
            draft("noMail", recipient = ""),
            draft("badMail", recipient = "kein-at"),
            draft("held", held = true),
            draft("letter", kind = DraftKind.Letter),
            draft("failed", status = DraftStatus.Failed),
            draft("unselected"),
        )
        val ids = setOf("ok", "sent", "noMail", "badMail", "held", "letter", "failed")
        val plan = BatchPlanner.plan(ids, drafts, maxPerRun = 20)
        assertEquals(setOf("ok", "failed"), plan.toSend.map { it.id }.toSet())
        assertEquals(1, plan.skippedSent)
        assertEquals(2, plan.skippedNoRecipient)
        assertEquals(1, plan.skippedHeld)
        assertEquals(1, plan.skippedOther)
        assertEquals(0, plan.deferred)
        assertEquals(5, plan.skippedTotal)
    }

    @Test
    fun planCapsAtMaximumOldestFirstAndCountsRest() {
        val drafts = (1..25).map { draft("d$it", created = (100 - it).toLong()) }
        val plan = BatchPlanner.plan(drafts.map { it.id }.toSet(), drafts, maxPerRun = 20)
        assertEquals(20, plan.toSend.size)
        assertEquals(5, plan.deferred)
        // d25 has the smallest createdAt, so it goes first.
        assertEquals("d25", plan.toSend.first().id)
        assertFalse(plan.toSend.any { it.id == "d1" })
    }

    @Test
    fun planWithOutOfRangeMaximumFallsBackToDefault() {
        val drafts = (1..30).map { draft("d$it") }
        val plan = BatchPlanner.plan(drafts.map { it.id }.toSet(), drafts, maxPerRun = 0)
        assertEquals(SendLimits.DEFAULT_MAX_PER_RUN, plan.toSend.size)
    }

    @Test
    fun emptySelectionPlansNothing() {
        val plan = BatchPlanner.plan(emptySet(), listOf(draft("a")), 20)
        assertTrue(plan.toSend.isEmpty())
        assertEquals(0, plan.skippedTotal)
    }

    @Test
    fun estimatedDurationHasNoWaitBeforeFirstMail() {
        assertEquals(0, BatchPlanner.estimatedSeconds(0, 30))
        assertEquals(0, BatchPlanner.estimatedSeconds(1, 30))
        assertEquals(570, BatchPlanner.estimatedSeconds(20, 30))
    }

    @Test
    fun limitsAreValidated() {
        assertNull(SendLimits.validate("30", "20"))
        assertNull(SendLimits.validate("0", "1"))
        assertNull(SendLimits.validate("600", "100"))
        assertNotNull(SendLimits.validate("601", "20"))
        assertNotNull(SendLimits.validate("-1", "20"))
        assertNotNull(SendLimits.validate("abc", "20"))
        assertNotNull(SendLimits.validate("30", "0"))
        assertNotNull(SendLimits.validate("30", "101"))
        assertNotNull(SendLimits.validate("", ""))
        assertEquals(30, SendLimits.gapOrDefault(null))
        assertEquals(30, SendLimits.gapOrDefault(9999))
        assertEquals(20, SendLimits.maxOrDefault(-5))
        assertEquals(5, SendLimits.maxOrDefault(5))
    }

    @Test
    fun generationTakesActiveJobsWithAddressWithoutDraft() {
        fun job(id: Int, active: Boolean = true, mail: String? = "bewerbung@firma.de") =
            JobModel(id = id, active = active, contact = mail?.let { JobContact(email = it) })
        val jobs = listOf(job(1), job(2), job(3, active = false), job(4, mail = null), job(5))
        val drafts = listOf(
            draft("a", jobId = 2),
            draft("b", jobId = 5, status = DraftStatus.Sent),
            draft("letter", jobId = 1, kind = DraftKind.Letter),
        )
        assertEquals(listOf(1), BatchPlanner.generationCandidates(jobs, drafts).map { it.id })
        assertEquals(1, BatchPlanner.generationWithoutAddress(jobs, drafts))
    }

    @Test
    fun generationIsPerChannelAndIncludesJobsWithoutEmailForPost() {
        val jobs = (1..7).map { id ->
            JobModel(id = id, active = id != 6, contact = if (id == 1) null else JobContact(email = "test@example.org"))
        }
        val existing = listOf(
            draft("mail", jobId = 2),
            draft("post", jobId = 3).copy(postal = Postal(enabled = true)),
            draft("sent", jobId = 4, status = DraftStatus.Sent),
            draft("other", jobId = 5).copy(job = JobSnapshot(id = 5, source = JobSource.Jobnews)),
            draft("letter", jobId = 7, kind = DraftKind.Letter),
        )
        fun ids(channel: DeliveryChannel) =
            BatchPlanner.generationCandidates(jobs + jobs, existing, channel).map { it.id }
        assertEquals(listOf(3, 5, 7), ids(DeliveryChannel.Email))
        assertEquals(listOf(1, 2, 5, 7), ids(DeliveryChannel.Post))
        assertEquals(1, BatchPlanner.generationWithoutAddress(jobs, existing))
    }

    @Test
    fun unresolvedRealPostBlocksMailBatchButTestAndCancellationDoNot() {
        val job = JobModel(id = 8, active = true, contact = JobContact(email = "test@example.org"))
        val mail = draft("mail", jobId = job.id)
        val pending = Order("ref", "user", false, 1, 100, 1)
        for (order in listOf(pending, pending.copy(test = true), pending.copy(status = "canceled"))) {
            val post = draft("post", jobId = job.id).copy(postal = Postal(enabled = true, order = order))
            val blocked = order == pending
            assertEquals(blocked, BatchPlanner.generationCandidates(listOf(job), listOf(post)).isEmpty())
            assertEquals(blocked, BatchPlanner.plan(setOf(mail.id), listOf(mail, post), 10).toSend.isEmpty())
        }
    }

    // ---- SendLimiter ----

    private class FakeTime {
        var now = 0L
        val sleeps = mutableListOf<Long>()
        val sleep: suspend (Long) -> Unit = { ms -> sleeps += ms; now += ms }
    }

    @Test
    fun firstMailGoesOutImmediately() = runBlocking {
        val time = FakeTime()
        val limiter = SendLimiter(30_000, { time.now }, time.sleep)
        limiter.awaitTurn()
        assertEquals(0, time.now)
        assertTrue(time.sleeps.isEmpty())
    }

    @Test
    fun secondMailWaitsExactlyTheGapInOneSecondSteps() = runBlocking {
        val time = FakeTime()
        val limiter = SendLimiter(30_000, { time.now }, time.sleep)
        limiter.awaitTurn()
        limiter.markAttempt()
        val ticks = mutableListOf<Long>()
        limiter.awaitTurn { ticks += it }
        assertEquals(30_000, time.now)
        assertEquals(30, time.sleeps.size)
        assertEquals(30_000L, ticks.first())
        assertEquals(1_000L, ticks.last())
    }

    @Test
    fun timeSpentSendingCountsTowardsTheGap() = runBlocking {
        val time = FakeTime()
        val limiter = SendLimiter(30_000, { time.now }, time.sleep)
        limiter.markAttempt()
        time.now += 12_000 // the mail itself took a while
        limiter.awaitTurn()
        assertEquals(30_000, time.now)
    }

    @Test
    fun zeroGapNeverWaits() = runBlocking {
        val time = FakeTime()
        val limiter = SendLimiter(0, { time.now }, time.sleep)
        repeat(5) {
            limiter.awaitTurn()
            limiter.markAttempt()
        }
        assertTrue(time.sleeps.isEmpty())
    }

    @Test
    fun waitSurvivesFractionalGap() = runBlocking {
        val time = FakeTime()
        val limiter = SendLimiter(1_500, { time.now }, time.sleep)
        limiter.markAttempt()
        limiter.awaitTurn()
        assertEquals(1_500, time.now)
        assertEquals(listOf(1_000L, 500L), time.sleeps)
    }

    // ---- https only ----

    @Test
    fun llmUrlMustBeHttps() {
        assertNull(LlmProviders.validateBaseUrl(""))
        assertNull(LlmProviders.validateBaseUrl("https://api.openai.com/v1"))
        assertNotNull(LlmProviders.validateBaseUrl("http://192.168.1.5:11434/v1"))
        assertNotNull(LlmProviders.validateBaseUrl("HTTP://example.org"))
        assertNotNull(LlmProviders.validateBaseUrl("example.org/v1"))
        assertNotNull(LlmProviders.validateBaseUrl("https://"))
        assertTrue(LlmProviders.validateBaseUrl("http://x")!!.contains("https"))
    }

    @Test
    fun templateWarningOnlyWithoutLlmAndUnknownOrTemplateDrafts() {
        val template = draft("t")
        val llm = draft("l").copy(usedLlm = true)
        val old = draft("o").copy(usedLlm = null)
        assertFalse(BatchPlanner.needsTemplateWarning(listOf(llm), llmConfigured = false))
        assertTrue(BatchPlanner.needsTemplateWarning(listOf(template), llmConfigured = false))
        assertTrue(BatchPlanner.needsTemplateWarning(listOf(old), llmConfigured = false))
        assertTrue(BatchPlanner.needsTemplateWarning(listOf(llm, template), llmConfigured = false))
        assertFalse(BatchPlanner.needsTemplateWarning(listOf(template), llmConfigured = true))
        assertFalse(BatchPlanner.needsTemplateWarning(emptyList(), llmConfigured = false))
    }

    @Test
    fun pagerStopsOnNullRepeatRewindCapAndFullList() {
        assertFalse(JobPager.shouldFetch(0, 0, null, null))
        assertTrue(JobPager.shouldFetch(0, 12, 12, null))
        assertFalse(JobPager.shouldFetch(0, 12, 12, 12)) // repeat
        assertFalse(JobPager.shouldFetch(0, 12, 11, 12)) // rewind
        assertTrue(JobPager.shouldFetch(0, 12, 24, 12))
        assertFalse(JobPager.shouldFetch(JobPager.MAX_EXTRA_PAGES, 12, 600, 588))
        assertFalse(JobPager.shouldFetch(0, JobPager.MAX_JOBS, 12, null))
        assertTrue(JobPager.shouldFetch(JobPager.MAX_EXTRA_PAGES - 1, JobPager.MAX_JOBS - 1, 999, 10))
    }

    @Test
    fun pagerMergeIsDistinctById() {
        fun job(id: Int) = JobModel(id = id)
        val merged = JobPager.merge(listOf(job(1), job(2)), listOf(job(2), job(3)))
        assertEquals(listOf(1, 2, 3), merged.map { it.id })
    }
}

