package de.pierelucas.openjobnet.local

import de.pierelucas.openjobnet.api.JobModel
import kotlinx.coroutines.delay

/** Limits for the batch send. Single sends are never limited. */
object SendLimits {
    const val DEFAULT_GAP_SECONDS = 30
    const val DEFAULT_MAX_PER_RUN = 20

    // 0 s switches the gap off. 600 s (10 min) is the upper end: a run is only alive while
    // the app is open, so longer gaps would not finish in practice.
    const val MIN_GAP_SECONDS = 0
    const val MAX_GAP_SECONDS = 600

    // 100 per run keeps a mistake (wrong selection) small for one SMTP account.
    const val MIN_MAX_PER_RUN = 1
    const val MAX_MAX_PER_RUN = 100

    fun gapOrDefault(value: Int?): Int =
        value?.takeIf { it in MIN_GAP_SECONDS..MAX_GAP_SECONDS } ?: DEFAULT_GAP_SECONDS

    fun maxOrDefault(value: Int?): Int =
        value?.takeIf { it in MIN_MAX_PER_RUN..MAX_MAX_PER_RUN } ?: DEFAULT_MAX_PER_RUN

    /** Null when both inputs are valid, otherwise a message for the user. */
    fun validate(gap: String, max: String): String? {
        val g = gap.trim().toIntOrNull()
        if (g == null || g !in MIN_GAP_SECONDS..MAX_GAP_SECONDS) {
            return "Abstand: ganze Zahl von $MIN_GAP_SECONDS bis $MAX_GAP_SECONDS Sekunden"
        }
        val m = max.trim().toIntOrNull()
        if (m == null || m !in MIN_MAX_PER_RUN..MAX_MAX_PER_RUN) {
            return "Höchstzahl: ganze Zahl von $MIN_MAX_PER_RUN bis $MAX_MAX_PER_RUN"
        }
        return null
    }
}

/**
 * Spaces out mails. The first one goes immediately, every further one waits until
 * [gapMillis] after the previous attempt (failed attempts count, too).
 * Clock and sleep are injectable so the wait logic is testable without real time.
 */
class SendLimiter(
    private val gapMillis: Long,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private var lastAttemptAt: Long? = null

    suspend fun awaitTurn(onWait: (remainingMillis: Long) -> Unit = {}) {
        val last = lastAttemptAt ?: return
        while (true) {
            val remaining = last + gapMillis - now()
            if (remaining <= 0) return
            onWait(remaining)
            sleep(minOf(remaining, TICK_MILLIS))
        }
    }

    fun markAttempt() {
        lastAttemptAt = now()
    }

    companion object {
        const val TICK_MILLIS = 1_000L
    }
}

data class SendPlan(
    /** In send order, at most the per-run maximum. */
    val toSend: List<CoverDraft>,
    /** Sendable, but beyond the per-run maximum. They stay as drafts. */
    val deferred: Int,
    val skippedSent: Int,
    val skippedNoRecipient: Int,
    /** Template text after an LLM failure, not released for the batch. */
    val skippedHeld: Int,
    val skippedOther: Int,
) {
    val skippedTotal: Int get() = skippedSent + skippedNoRecipient + skippedHeld + skippedOther
}

object BatchPlanner {
    private val recipientRegex = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]{2,}$")

    fun hasValidRecipient(draft: CoverDraft): Boolean = recipientRegex.matches(draft.recipient.trim())

    /** Whether the batch may send this draft. */
    fun isSendable(draft: CoverDraft): Boolean =
        draft.kind == DraftKind.Application && !draft.postal.enabled && !draft.isSent && !draft.templateFallback &&
            hasValidRecipient(draft)

    /** Oldest first, so the order matches the order the drafts were generated in. */
    fun plan(selectedIds: Set<String>, drafts: List<CoverDraft>, maxPerRun: Int): SendPlan {
        val chosen = drafts.filter { it.id in selectedIds }.sortedBy { it.createdAt }
        var sent = 0
        var noRecipient = 0
        var held = 0
        var other = 0
        val sendable = mutableListOf<CoverDraft>()
        chosen.forEach { draft ->
            when {
                draft.kind != DraftKind.Application || draft.postal.enabled -> other++
                draft.isSent -> sent++
                !hasValidRecipient(draft) -> noRecipient++
                draft.templateFallback -> held++
                else -> sendable += draft
            }
        }
        val limit = SendLimits.maxOrDefault(maxPerRun)
        return SendPlan(
            toSend = sendable.take(limit),
            deferred = (sendable.size - limit).coerceAtLeast(0),
            skippedSent = sent,
            skippedNoRecipient = noRecipient,
            skippedHeld = held,
            skippedOther = other,
        )
    }

    /** Pure wait time for [count] mails with a gap in between (none before the first). */
    fun estimatedSeconds(count: Int, gapSeconds: Int): Long =
        (count - 1).coerceAtLeast(0).toLong() * gapSeconds

    /**
     * Jobs "Für alle Anschreiben generieren" works on: active, not applied yet
     * (no application draft of any status for that job) and with a recipient.
     */
    fun generationCandidates(jobs: List<JobModel>, drafts: List<CoverDraft>): List<JobModel> {
        val taken = drafts.filter { it.kind == DraftKind.Application && it.job.source == de.pierelucas.openjobnet.api.JobSource.Jobagent }.map { it.job.id }.toSet()
        return jobs.filter { it.active && it.id !in taken && it.applyEmail != null }
    }

    /** Active jobs without a draft that are left out because Jobnet has no address for them. */
    fun generationWithoutAddress(jobs: List<JobModel>, drafts: List<CoverDraft>): Int {
        val taken = drafts.filter { it.kind == DraftKind.Application && it.job.source == de.pierelucas.openjobnet.api.JobSource.Jobagent }.map { it.job.id }.toSet()
        return jobs.count { it.active && it.id !in taken && it.applyEmail == null }
    }

    /**
     * Bulk send of existing drafts: warn when no LLM is set up and at least one mail
     * would go out with template text (not known to be an LLM letter).
     * Old drafts have usedLlm == null and are treated as template, so the user is asked.
     */
    fun needsTemplateWarning(toSend: List<CoverDraft>, llmConfigured: Boolean): Boolean =
        !llmConfigured && toSend.any { it.usedLlm != true }
}

/**
 * When to request another page of the job list. Pure so the stop conditions are testable
 * without a server. [pagesFetched] counts extra pages after the ones already on screen.
 */
object JobPager {
    // 50 extra pages at the usual 12 jobs/page is 600 jobs, more than a typical agent holds.
    // A stuck or repeating next_url must not loop forever.
    const val MAX_EXTRA_PAGES = 50

    // Hard cap on the merged list, independent of page size.
    const val MAX_JOBS = 1000

    // Pause between page requests so a full backfill does not hammer the API.
    const val PAGE_GAP_MS = 500L

    fun shouldFetch(
        pagesFetched: Int,
        jobsLoaded: Int,
        nextOffset: Int?,
        lastFetchedOffset: Int?,
    ): Boolean {
        if (nextOffset == null) return false
        if (pagesFetched >= MAX_EXTRA_PAGES) return false
        if (jobsLoaded >= MAX_JOBS) return false
        if (lastFetchedOffset != null && nextOffset <= lastFetchedOffset) return false
        return true
    }

    fun merge(existing: List<de.pierelucas.openjobnet.api.JobModel>, incoming: List<de.pierelucas.openjobnet.api.JobModel>) =
        (existing + incoming).distinctBy { it.id }
}
