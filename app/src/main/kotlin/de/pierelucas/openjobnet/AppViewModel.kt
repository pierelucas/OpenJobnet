package de.pierelucas.openjobnet

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.pierelucas.openjobnet.api.FilterOption
import de.pierelucas.openjobnet.api.formatNoteText
import de.pierelucas.openjobnet.api.JobFilters
import de.pierelucas.openjobnet.api.ProfessionProfile
import de.pierelucas.openjobnet.api.ProfessionOption
import de.pierelucas.openjobnet.api.JobSource
import de.pierelucas.openjobnet.api.JobnewsClient
import de.pierelucas.openjobnet.api.JobModel
import de.pierelucas.openjobnet.api.JobnetClient
import de.pierelucas.openjobnet.api.JobnetException
import de.pierelucas.openjobnet.api.RawRow
import de.pierelucas.openjobnet.api.UserCounts
import de.pierelucas.openjobnet.api.UserSummary
import de.pierelucas.openjobnet.api.isJobnetUrl
import de.pierelucas.openjobnet.api.textOrNull
import de.pierelucas.openjobnet.letter.DinLetter
import de.pierelucas.openjobnet.letter.EmailFinder
import de.pierelucas.openjobnet.letter.JobText
import de.pierelucas.openjobnet.letter.LetterGenerator
import de.pierelucas.openjobnet.letter.LetterTemplates
import de.pierelucas.openjobnet.letter.LlmCatalog
import de.pierelucas.openjobnet.letter.LlmConfig
import de.pierelucas.openjobnet.letter.LlmProviders
import de.pierelucas.openjobnet.letter.ResumePdf
import de.pierelucas.openjobnet.local.CoverDraft
import de.pierelucas.openjobnet.local.DeliveryChannel
import de.pierelucas.openjobnet.local.BatchPlanner
import de.pierelucas.openjobnet.local.JobPager
import de.pierelucas.openjobnet.local.DocCategory
import de.pierelucas.openjobnet.local.DocKind
import de.pierelucas.openjobnet.local.DocumentStore
import de.pierelucas.openjobnet.local.DraftKind
import de.pierelucas.openjobnet.local.DraftStatus
import de.pierelucas.openjobnet.local.DraftStore
import de.pierelucas.openjobnet.local.ExportService
import de.pierelucas.openjobnet.local.JOBNET_CV_ID
import de.pierelucas.openjobnet.local.JobSnapshot
import de.pierelucas.openjobnet.local.LocalDocument
import de.pierelucas.openjobnet.local.SendLimiter
import de.pierelucas.openjobnet.local.SendLimits
import de.pierelucas.openjobnet.mail.MailAttachment
import de.pierelucas.openjobnet.mail.SmtpConfig
import de.pierelucas.openjobnet.mail.SmtpSender
import de.pierelucas.openjobnet.session.Accent
import de.pierelucas.openjobnet.session.ApplicantProfile
import de.pierelucas.openjobnet.session.ApplicationContacts
import de.pierelucas.openjobnet.session.ContactPrivacy
import de.pierelucas.openjobnet.session.LetterAccent
import de.pierelucas.openjobnet.session.LetterFont
import de.pierelucas.openjobnet.session.LetterTemplate
import de.pierelucas.openjobnet.session.PdfStyle
import de.pierelucas.openjobnet.letter.LetterAssets
import de.pierelucas.openjobnet.session.SecretStore
import de.pierelucas.openjobnet.session.Session
import de.pierelucas.openjobnet.session.SettingsStore
import de.pierelucas.openjobnet.session.SmtpSecurity
import de.pierelucas.openjobnet.session.ThemeMode
import de.pierelucas.openjobnet.session.TokenStore
import de.pierelucas.openjobnet.session.WritingStyle
import de.pierelucas.openjobnet.session.profile
import de.pierelucas.openjobnet.ui.DemoData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID
import de.pierelucas.openjobnet.postal.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf

enum class AuthState { SignedOut, SignedIn, Expired }

private sealed interface RefreshResult {
    data class Ok(val token: String) : RefreshResult
    data object Rejected : RefreshResult
    data object Unavailable : RefreshResult
}

sealed interface Route {
    data object Jobs : Route
    data class JobDetail(val job: JobModel) : Route
    data class JobAd(val url: String) : Route
    data object Applications : Route
    data class DraftDetail(val id: String) : Route
    data class Preview(val id: String) : Route
    data class TemplatePreview(val path: String) : Route
    data class PdfPreview(val path: String, val title: String) : Route
    data object Documents : Route
    data object Notepad : Route
    data class NotepadDetail(val id: Int) : Route
    data object Messages : Route
    data class MessageDetail(val id: Int) : Route
    data class MessageCompose(val draftId: Int? = null) : Route
    data object Chat : Route
    data class ChatThread(val id: Int) : Route
    data class Call(val link: String, val name: String = "", val photo: String = "") : Route
    data object Account : Route
    data object More : Route
    data object Resume : Route
    data object ProfessionProfile : Route
    data object Questionnaire : Route
    data object Privacy : Route
    data object Settings : Route
}

data class EditorState(
    val draftId: String,
    val postal: Postal = Postal(),
    val recipient: String = "",
    val subject: String = "",
    val letterText: String = "",
    val mailText: String = "",
    val style: WritingStyle = WritingStyle.Standard,
    val instruction: String = "",
    val attachmentIds: List<String> = emptyList(),
    val generating: Boolean = false,
    val previewPath: String? = null,
)

enum class BatchMode { LoadJobs, Generate, Send }

data class BatchState(
    val mode: BatchMode,
    val channel: DeliveryChannel? = null,
    val total: Int,
    val done: Int = 0,
    /** Generate: drafts created. Send: mails sent (in test mode: simulated). */
    val sent: Int = 0,
    val failed: Int = 0,
    val skipped: Int = 0,
    /** Generate: drafts that hold the template text after an LLM failure. */
    val held: Int = 0,
    /** Send: sendable drafts beyond the per-run maximum. They stay as drafts. */
    val deferred: Int = 0,
    /** Send: seconds until the next mail. 0 while a mail is going out. */
    val waitSeconds: Int = 0,
    val simulated: Boolean = false,
    val running: Boolean = true,
    val cancelled: Boolean = false,
    val summary: String? = null,
)

data class UiState(
    val auth: AuthState = AuthState.SignedOut,
    val route: Route = Route.Jobs,
    val backStack: List<Route> = emptyList(),
    val busy: Boolean = false,
    val error: String? = null,
    val info: String? = null,
    val jobs: List<JobModel> = emptyList(),
    val jobQuery: String = "",
    val jobFilters: JobFilters? = null,
    val jobFilterSelection: Map<String, String> = emptyMap(),
    val jobsTotal: Int = 0,
    val jobsNextOffset: Int? = null,
    val counts: UserCounts? = null,
    val notepad: List<RawRow> = emptyList(),
    val notepadStatuses: List<FilterOption> = emptyList(),
    val notepadFilter: Int = 0,
    val messages: List<RawRow> = emptyList(),
    val messageType: Int = 0,
    val account: UserSummary? = null,
    val professionSaved: ProfessionProfile? = null,
    val professionDraft: ProfessionProfile? = null,
    val professionSid: String = "jnagjid",
    val discardProfessionChanges: Boolean = false,
    val resume: JsonObject? = null,
    val questionnaire: JsonObject? = null,
    val questionnaireAnswers: Map<Int, Set<Int>> = emptyMap(),
    val questionnaireText: Map<Int, String> = emptyMap(),
    val privacyText: String? = null,
    val drafts: List<CoverDraft> = emptyList(),
    val documents: List<LocalDocument> = emptyList(),
    val editor: EditorState? = null,
    val batch: BatchState? = null,
    val themeMode: ThemeMode = ThemeMode.System,
    val accent: Accent = Accent.Green,
    val letterTemplate: LetterTemplate = LetterTemplate.DinB,
    val letterAccent: LetterAccent = LetterAccent.Graphite,
    /** Open sub page of the settings (see SettingsPage), null = overview. */
    val settingsPage: String? = null,
    val letterFont: LetterFont = LetterFont.Auto,
    /** null = automatic by job type. */
    val defaultStyle: WritingStyle? = null,
    val profile: ApplicantProfile = ApplicantProfile("", "", "", "", "", "", ""),
    val defaultAttachmentIds: List<String> = emptyList(),
    val llmConfigured: Boolean = false,
    val llmEnabled: Boolean = true,
    val llmKeySaved: Boolean = false,
    val smtpConfigured: Boolean = false,
    val llmBaseUrl: String = "",
    val llmModel: String = "",
    val llmProvider: String = "openai",
    val llmModels: List<String> = emptyList(),
    val llmModelsLive: Boolean? = null,
    val llmModelsLoading: Boolean = false,
    val sendGapSeconds: Int = SendLimits.DEFAULT_GAP_SECONDS,
    val sendMaxPerRun: Int = SendLimits.DEFAULT_MAX_PER_RUN,
    val smtpHost: String = "",
    val smtpPort: Int = 587,
    val smtpSecurity: SmtpSecurity = SmtpSecurity.StartTls,
    val smtpUser: String = "",
    val smtpFromName: String = "",
    val smtpFromEmail: String = "",
    val notepadDetail: RawRow? = null,
    val notepadDocumentation: String? = null,
    val messageDetail: RawRow? = null,
    val language: String = "de",
    val notificationSound: Boolean = true,
    val notificationVibration: Boolean = true,
    val demo: Boolean = false,
    val chatContacts: List<de.pierelucas.openjobnet.chat.ChatContact> = emptyList(),
    val chatLines: List<de.pierelucas.openjobnet.chat.ChatLine> = emptyList(),
    val chatConnected: Boolean = false,
    val chatSelfId: Int = 0,
    val composeSubject: String = "",
    val composeBody: String = "",
    val composeEmail: String = "",
) {
    val professionDirty: Boolean
        get() {
            val baseline = professionSaved ?: return false
            return professionDraft?.patchFrom(baseline)?.isNotEmpty() == true
        }

    val visibleJobs: List<JobModel>
        get() {
            val query = jobQuery.trim()
            if (query.isEmpty()) return jobs
            return jobs.filter { job ->
                listOfNotNull(job.position, job.companyName, job.location, job.workType)
                    .any { it.contains(query, ignoreCase = true) }
            }
        }

    val applications: List<CoverDraft>
        get() = drafts.filter { it.kind == DraftKind.Application }
            .sortedByDescending { it.updatedAt }

    val letters: List<CoverDraft>
        get() = drafts.filter { it.kind == DraftKind.Letter }
            .sortedByDescending { it.updatedAt }
}

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val client = JobnetClient()
    private val app = application as OpenJobnetApplication
    private val store: TokenStore = app.tokenStore
    private val settings: SettingsStore = app.settings
    var contactPrivacy by mutableStateOf(settings.contactPrivacy)
        private set

    fun updateContactPrivacy(value: ContactPrivacy) {
        if (value == contactPrivacy) return
        settings.contactPrivacy = value
        contactPrivacy = value
        dismissReview()
    }

    private fun applicationContacts() = ApplicationContacts(settings.profile(), contactPrivacy)

    private val secrets: SecretStore = app.secrets
    private val draftStore = DraftStore(application)
    private val documentStore = DocumentStore(application)
    private val generator = LetterGenerator()
    private val llmCatalog = LlmCatalog()
    private val smtp = SmtpSender()
    private val draftMutex = Mutex()
    private val refreshMutex = Mutex()
    private val chatSocket = de.pierelucas.openjobnet.chat.ChatSocket(client.httpClient())
    private var chatAccepted = false
    private var chatRefreshTried = false
    private var chatEpoch = 0
    private val readSent = mutableSetOf<Int>()
    private var jobAdToken: String? = null
    private var batchJob: Job? = null
    private var jobsRevision = 0
    private var callLineSeq = 0

    /** Negative ids, distinct from server message ids. Main thread only. */
    private fun nextCallLineId(): Int {
        callLineSeq += 1
        return -(1_000_000 + callLineSeq)
    }
    private val demoMode = BuildConfig.DEBUG && File(application.filesDir, "demo.flag").exists()

    /**
     * Demo stays offline even when an old session is stored: no Jobnet call, no SMTP.
     * Before, a stored session let demo screens read and write the real account
     * (delete note, delete message, send). An explicit login in demo ends the demo.
     */
    private var demoActive = demoMode

    private val jobSearch = JobSearch(
        viewModelScope, JobnewsClient(), application.getSharedPreferences("jobnews", 0),
        demo = { demoActive },
    )
    val searchResults = jobSearch.results
    private var searchDetail: Job? = null

    fun startJobSearch() = jobSearch.start()
    fun searchJobs(query: String) = jobSearch.query(query)
    fun refreshJobSearch() = jobSearch.refresh()
    fun loadMoreSearchJobs() = jobSearch.more()
    fun setSearchFilters(filters: Map<String, String>) = jobSearch.filters(filters)
    fun dismissSearchError() = jobSearch.dismiss()
    suspend fun searchJobLocations(query: String) = jobSearch.locations(query)
    fun jobnewsBookmarks() = jobSearch.bookmarks()

    fun openSearchJob(job: JobModel) {
        navigate(Route.JobDetail(job))
        loadSearchDetail(job)
    }

    private fun loadSearchDetail(job: JobModel) {
        searchDetail?.cancel()
        _state.update { it.copy(error = null) }
        searchDetail = viewModelScope.launch {
            try {
                val detail = jobSearch.detail(job)
                ensureActive()
                updateJobDetails(detail) { it.copy(raw = detail.raw, contact = detail.contact) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                val current = _state.value.route as? Route.JobDetail
                if (current?.job?.source == job.source && current.job.id == job.id) {
                    _state.update { it.copy(error = "Stellendetails konnten nicht geladen werden.") }
                }
            }
        }
    }

    private fun updateJobDetails(job: JobModel, update: (JobModel) -> JobModel) {
        _state.update { current ->
            fun updateRoute(route: Route): Route {
                val detail = route as? Route.JobDetail ?: return route
                return if (detail.job.source == job.source && detail.job.id == job.id) {
                    Route.JobDetail(update(detail.job))
                } else route
            }
            current.copy(route = updateRoute(current.route), backStack = current.backStack.map(::updateRoute))
        }
    }

    fun removeJobnewsBookmark(job: JobModel) {
        jobSearch.removeBookmark(job)
        updateJobDetails(job) { it.copy(inNotepad = false) }
    }

    private val _state = MutableStateFlow(
        UiState(
            demo = demoMode,
            themeMode = settings.themeMode,
            accent = settings.accent,
            letterTemplate = settings.letterTemplate,
            letterAccent = settings.letterAccent,
            letterFont = settings.letterFont,
            defaultStyle = settings.defaultStyle,
            profile = settings.profile(),
            defaultAttachmentIds = settings.defaultAttachmentIds,
            llmConfigured = llmConfig().configured,
            smtpConfigured = smtpConfig().configured,
            llmEnabled = settings.llmEnabled,
            llmKeySaved = secrets.llmApiKey(settings.llmBaseUrl).isNotBlank(),
            llmBaseUrl = settings.llmBaseUrl,
            llmModel = settings.llmModel,
            llmProvider = settings.llmProvider,
            language = settings.language,
            notificationSound = settings.notificationSound,
            notificationVibration = settings.notificationVibration,
            sendGapSeconds = settings.sendGapSeconds,
            sendMaxPerRun = settings.sendMaxPerRun,
            smtpHost = settings.smtpHost,
            smtpPort = settings.smtpPort,
            smtpSecurity = settings.smtpSecurity,
            smtpUser = settings.smtpUser,
            smtpFromName = settings.smtpFromName,
            smtpFromEmail = settings.smtpFromEmail,
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val drafts = draftStore.load()
            val documents = documentStore.load(settings.legacyActiveCvId)
            _state.update {
                it.copy(
                    drafts = drafts,
                    documents = documents,
                    defaultAttachmentIds = settings.defaultAttachmentIds,
                )
            }
            if (demoMode) {
                val first = de.pierelucas.openjobnet.ui.DemoData.page(0)
                _state.update {
                    it.copy(
                        auth = AuthState.SignedIn,
                        jobs = first.jobs,
                        jobsTotal = first.count,
                        jobsNextOffset = first.nextOffset,
                        account = DemoData.account(),
                        counts = DemoData.counts(),
                        notepad = DemoData.notepad(),
                        messages = DemoData.messages(),
                        resume = DemoData.resume(),
                        questionnaire = DemoData.questionnaire(),
                        privacyText = DemoData.privacy(),
                        demo = true,
                    )
                }
            }
        }
        if (!demoMode) {
            val session = store.load()
            if (session != null) {
                _state.update { it.copy(auth = AuthState.SignedIn) }
                viewModelScope.launch { restoreSession(session) }
            }
        }
    }

    // ---- Navigation ----

    /** Bottom bar. Clears the stack, so these screens are roots. */
    fun selectTab(route: Route) {
        if (_state.value.route is Route.DraftDetail) saveEditor()
        _state.update { it.copy(route = route, backStack = emptyList()) }
        loadTab(route)
    }

    fun navigate(route: Route) {
        if (route == _state.value.route) return
        when (route) {
            is Route.DraftDetail -> openDraft(route.id)
            is Route.Preview -> {
                // The file name is stable per draft. Keeping the old path made the screen
                // render the previous (or half-written) PDF before the new one was ready.
                _state.update { it.copy(editor = it.editor?.copy(previewPath = null)) }
                push(route)
                preparePreview(route.id)
            }
            is Route.JobAd -> push(route)
            is Route.TemplatePreview -> push(route)
            is Route.PdfPreview -> push(route)
            Route.Jobs, Route.Applications, Route.Notepad, Route.Messages, Route.More -> {
                push(route)
                loadTab(route)
            }
            Route.Documents -> {
                push(route)
                loadDocuments()
            }
            Route.Account -> {
                push(route)
                if (!demoActive && _state.value.account == null) loadAccount()
            }
            Route.Settings -> push(route)
            Route.Resume -> {
                push(route)
                loadResume()
            }
            Route.ProfessionProfile -> {
                _state.update { it.copy(professionSaved = null, professionDraft = null, error = null) }
                push(route)
                loadProfessionProfile()
            }
            Route.Questionnaire -> {
                push(route)
                loadQuestionnaire()
            }
            Route.Privacy -> {
                push(route)
                loadPrivacy()
                if (!demoActive && _state.value.account == null) loadAccount()
            }
            is Route.MessageCompose -> {
                // Clear first: opening draft B must not show draft A while B loads.
                _state.update { it.copy(composeSubject = "", composeBody = "", composeEmail = "") }
                push(route)
                route.draftId?.let(::loadComposeDraft)
            }
            Route.Chat -> {
                push(route)
                openChat()
            }
            is Route.ChatThread -> {
                push(route)
                openChatThread(route.id)
            }
            is Route.Call -> push(route)
            is Route.NotepadDetail -> {
                push(route)
                loadNotepadDetail(route.id)
            }
            is Route.MessageDetail -> {
                push(route)
                loadMessageDetail(route.id)
            }
            else -> push(route)
        }
    }

    private fun loadTab(route: Route) {
        when (route) {
            Route.Jobs -> if (!demoActive && _state.value.jobs.isEmpty()) loadJobs()
            Route.Applications -> if (!demoActive && _state.value.jobs.isEmpty()) loadJobs()
            Route.More -> if (!demoActive) {
                if (_state.value.counts == null) loadCounts()
                // The account card on "Mehr" showed "nicht geladen" until another screen loaded it.
                if (_state.value.account == null) loadAccount()
            }
            Route.Notepad -> loadNotepad()
            Route.Messages -> loadMessages()
            else -> Unit
        }
    }

    private fun push(route: Route) {
        _state.update { it.copy(backStack = it.backStack + it.route, route = route) }
    }

    fun back() {
        val current = _state.value.route
        if (current == Route.Settings && _state.value.settingsPage != null) {
            _state.update { it.copy(settingsPage = null) }
            return
        }
        if (current == Route.ProfessionProfile) {
            val state = _state.value
            if (state.busy) return
            if (state.professionDirty) {
                _state.update { it.copy(discardProfessionChanges = true) }
                return
            }
        }
        if (current is Route.DraftDetail) saveEditor()
        _state.update { value ->
            if (value.backStack.isNotEmpty()) {
                value.copy(route = value.backStack.last(), backStack = value.backStack.dropLast(1))
            } else if (value.route != Route.Jobs) {
                value.copy(route = Route.Jobs)
            } else {
                value
            }
        }
    }

    fun openSettingsPage(page: String?) = _state.update { it.copy(settingsPage = page) }

    fun setQuery(query: String) = _state.update { it.copy(jobQuery = query) }

    // ---- Auth ----

    fun recoverPassword(email: String) {
        val address = email.trim()
        if (!address.contains('@')) {
            _state.update { it.copy(error = "Bitte eine E-Mail-Adresse eintragen") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null, info = null) }
            runCatching { client.recoverPassword(address) }
                .onSuccess {
                    _state.update {
                        it.copy(busy = false, info = "Falls das Konto existiert, wurde eine E-Mail gesendet")
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(busy = false, error = error.message ?: "Zurücksetzen fehlgeschlagen")
                    }
                }
        }
    }

    fun login(username: String, password: String) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null, info = null) }
            runCatching { client.login(username.trim(), password) }
                .onSuccess { response ->
                    val access = response.accessToken
                    val refresh = response.refreshToken
                    if (access.isNullOrBlank() || refresh.isNullOrBlank()) {
                        _state.update {
                            it.copy(busy = false, error = "Antwort ohne Sitzung", auth = AuthState.SignedOut)
                        }
                        return@onSuccess
                    }
                    closeChat()
                    jobAdToken = null
                    demoActive = false
                    store.save(access, refresh, response.expiresIn ?: 0L)
                    val drafts = draftStore.load()
                    val documents = documentStore.load(settings.legacyActiveCvId)
                    // Replace, do not copy: the previous account's jobs and chat must not survive.
                    _state.update {
                        sessionState(
                            AuthState.SignedIn,
                            drafts = drafts,
                            documents = documents,
                        )
                    }
                    loadJobs()
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            busy = false,
                            error = error.message ?: "Anmeldung fehlgeschlagen",
                            auth = AuthState.SignedOut,
                        )
                    }
                }
        }
    }

    fun logout() {
        searchDetail?.cancel()
        jobSearch.reset()
        jobsRevision++
        batchJob?.cancel()
        closeChat()
        jobAdToken = null
        store.clear()
        _state.update { signedOutState() }
    }

    /** Signing out must keep local settings but drop all server-backed data. */
    private fun signedOutState(info: String? = null): UiState = sessionState(AuthState.SignedOut, info)

    private fun sessionState(
        auth: AuthState,
        info: String? = null,
        drafts: List<CoverDraft> = emptyList(),
        documents: List<LocalDocument> = emptyList(),
    ): UiState = UiState(
        auth = auth,
        info = info,
        drafts = drafts,
        documents = documents,
        themeMode = settings.themeMode,
        accent = settings.accent,
        letterTemplate = settings.letterTemplate,
        letterAccent = settings.letterAccent,
        letterFont = settings.letterFont,
        profile = settings.profile(),
        defaultAttachmentIds = settings.defaultAttachmentIds,
        llmConfigured = llmConfig().configured,
        smtpConfigured = smtpConfig().configured,
        llmEnabled = settings.llmEnabled,
        llmKeySaved = secrets.llmApiKey(settings.llmBaseUrl).isNotBlank(),
        llmBaseUrl = settings.llmBaseUrl,
        llmModel = settings.llmModel,
        llmProvider = settings.llmProvider,
        language = settings.language,
        notificationSound = settings.notificationSound,
        notificationVibration = settings.notificationVibration,
        sendGapSeconds = settings.sendGapSeconds,
        sendMaxPerRun = settings.sendMaxPerRun,
        smtpHost = settings.smtpHost,
        smtpPort = settings.smtpPort,
        smtpSecurity = settings.smtpSecurity,
        smtpUser = settings.smtpUser,
        smtpFromName = settings.smtpFromName,
        smtpFromEmail = settings.smtpFromEmail,
    )

    fun dismissMessage() = _state.update { it.copy(error = null, info = null) }

    // ---- Jobnet ----

    fun loadJobs() {
        if (loadingJobPages()) return
        val revision = ++jobsRevision
        val filters = _state.value.jobFilterSelection
        if (demoActive) {
            val first = de.pierelucas.openjobnet.ui.DemoData.page(0)
            _state.update {
                it.copy(jobs = first.jobs, jobsTotal = first.count, jobsNextOffset = first.nextOffset)
            }
            return
        }
        withSession { token ->
            val page = client.jobsPage(
                token,
                type = 0,
                filters = filters,
            )
            if (revision != jobsRevision) return@withSession
            _state.update {
                it.copy(
                    jobs = page.jobs,
                    jobFilters = page.filters,
                    jobsTotal = page.count,
                    jobsNextOffset = page.nextOffset,
                )
            }
        }
    }

    fun loadMoreJobs() {
        if (loadingJobPages()) return
        val current = _state.value
        val offset = current.jobsNextOffset ?: return
        val revision = jobsRevision
        if (demoActive) {
            applyJobsPage(de.pierelucas.openjobnet.ui.DemoData.page(offset), replace = false)
            return
        }
        withSession { token ->
            val page = client.jobsPage(
                token,
                type = 0,
                offset = offset,
                filters = current.jobFilterSelection,
            )
            if (revision == jobsRevision && _state.value.jobsNextOffset == offset) {
                applyJobsPage(page, replace = false)
            }
        }
    }

    private fun applyJobsPage(page: de.pierelucas.openjobnet.api.JobsPage, replace: Boolean) {
        _state.update { current ->
            val merged = if (replace) page.jobs else de.pierelucas.openjobnet.local.JobPager.merge(current.jobs, page.jobs)
            current.copy(
                jobs = merged,
                jobFilters = page.filters ?: current.jobFilters,
                jobsTotal = maxOf(page.count, merged.size),
                jobsNextOffset = page.nextOffset,
            )
        }
    }

    fun applyJobFilters(filters: Map<String, String>) {
        if (loadingJobPages()) return
        _state.update {
            if (it.jobFilterSelection == filters) it else it.copy(
                jobFilterSelection = filters,
                jobFilters = it.jobFilters?.copy(selected = filters),
                jobs = emptyList(),
                jobsTotal = 0,
                jobsNextOffset = null,
            )
        }
        loadJobs()
    }

    fun clearJobFilters() = applyJobFilters(emptyMap())

    private fun loadingJobPages(): Boolean =
        _state.value.batch?.let { it.running && it.mode == BatchMode.LoadJobs } == true

    fun openJob(job: JobModel) = navigate(Route.JobDetail(job))

    fun addToNotepad(job: JobModel) {
        if (job.source == JobSource.Jobnews) {
            jobSearch.mark(job, bookmark = true)
            updateJobDetails(job) { it.copy(inNotepad = true) }
            _state.update { it.copy(info = "Lokal im Notizblock gespeichert") }
            return
        }
        if (demoActive) {
            _state.update { it.copy(info = "Demo: Stelle würde im Notizblock landen") }
            return
        }
        withSession { token ->
            client.addJobToNotepad(token, job.id)
            updateJobDetails(job) { it.copy(inNotepad = true) }
            _state.update { current ->
                current.copy(
                    jobs = current.jobs.map { if (it.id == job.id) it.copy(inNotepad = true) else it },
                    info = "Im Notizblock gespeichert",
                )
            }
        }
    }

    fun loadCounts() {
        if (demoActive) return
        withSession { token ->
            val counts = client.counts(token)
            _state.update { it.copy(counts = counts) }
        }
    }

    /**
     * Opens a job ad only after the session is usable, and only adds the bearer for
     * Jobnet hosts. Sending it to a third-party ad host would leak the access token.
     */
    fun openJobAd(job: JobModel) {
        val url = job.adUrl ?: return
        if (job.source == JobSource.Jobnews) navigate(Route.JobAd(url)) else openJobAd(url)
    }

    fun openJobAd(url: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            val session = if (demoActive) null else store.load()
            if (session != null) {
                val token = usableToken(session)
                if (token == null) {
                    expire()
                    return@launch
                }
                jobAdToken = token
            }
            navigate(Route.JobAd(url))
        }
    }

    /** Header for the in-app job ad WebView; empty for third-party hosts or signed out. */
    fun jobAdHeaders(url: String): Map<String, String> {
        if (!isJobnetUrl(url)) return emptyMap()
        if (demoActive) return emptyMap()
        val token = jobAdToken ?: store.load()?.accessToken ?: return emptyMap()
        return mapOf("Authorization" to "Bearer $token")
    }

    fun markSeen(job: JobModel) {
        if (job.source == JobSource.Jobnews) {
            jobSearch.mark(job, bookmark = false)
            updateJobDetails(job) { it.copy(seen = true) }
            return
        }
        if (demoActive) {
            _state.update { current ->
                val detail = current.route as? Route.JobDetail
                current.copy(
                    jobs = current.jobs.map { if (it.id == job.id) it.copy(seen = true) else it },
                    route = if (detail?.job?.id == job.id) Route.JobDetail(job.copy(seen = true)) else current.route,
                )
            }
            return
        }
        markSeenRemote(job)
    }

    private fun markSeenRemote(job: JobModel) = withSession { token ->
        client.markSeen(token, job.id)
        updateJobDetails(job) { it.copy(seen = true) }
        _state.update { current ->
            current.copy(jobs = current.jobs.map { if (it.id == job.id) it.copy(seen = true) else it })
        }
    }

    fun openNotedJob(jobId: Int) {
        val job = _state.value.jobs.firstOrNull { it.id == jobId }
        if (job == null) {
            _state.update { it.copy(info = "Stelle ist in der geladenen Liste nicht vorhanden") }
            if (!demoActive && _state.value.jobs.isEmpty()) loadJobs()
            return
        }
        navigate(Route.JobDetail(job))
    }

    fun loadNotepad() {
        if (demoActive) return
        withSession { token ->
            val page = client.notepadPage(token, _state.value.notepadFilter.takeIf { it > 0 })
            _state.update {
                it.copy(notepad = page.rows, notepadStatuses = page.statuses)
            }
        }
    }

    fun setNotepadFilter(statusId: Int) {
        _state.update { it.copy(notepadFilter = statusId) }
        loadNotepad()
    }

    fun setNoteStatus(noteId: Int, statusId: Int) {
        if (!requireServerId(noteId)) return
        withSession { token ->
            client.updateNoteStatus(token, noteId, statusId)
            _state.update { current ->
                current.copy(
                    notepadDetail = current.notepadDetail?.let { row ->
                        row.copy(
                            raw = kotlinx.serialization.json.JsonObject(
                                row.raw + ("notepad_status_id" to JsonPrimitive(statusId)),
                            ),
                        )
                    },
                    info = "Status gespeichert",
                )
            }
        }
    }

    fun deleteNote(noteId: Int) {
        if (!requireServerId(noteId)) return
        withSession { token ->
            client.deleteNotepad(token, noteId)
            _state.update { current ->
                val onDetail = (current.route as? Route.NotepadDetail)?.id == noteId
                current.copy(
                    notepad = current.notepad.filterNot { it.id == noteId },
                    notepadDetail = if (current.notepadDetail?.id == noteId) null else current.notepadDetail,
                    route = if (onDetail) current.backStack.lastOrNull() ?: Route.Notepad else current.route,
                    backStack = if (onDetail) current.backStack.dropLast(1) else current.backStack,
                    info = "Notiz gelöscht",
                )
            }
        }
    }

    fun loadNotepadDetail(id: Int) {
        val row = _state.value.notepad.firstOrNull { it.id == id }
        _state.update { it.copy(notepadDetail = row, notepadDocumentation = null) }
        withSession { token ->
            val detail = client.notepadDetail(token, id)
            val docs = client.notepadDocumentation(token, id)
            _state.update { current ->
                if ((current.route as? Route.NotepadDetail)?.id != id) return@update current
                val base = row ?: detail?.let {
                    RawRow(
                        id = id,
                        title = it.textOrNull("position") ?: it.textOrNull("title") ?: "Notiz",
                        subtitle = "",
                        body = "",
                        raw = it,
                    )
                }
                current.copy(
                    notepadDetail = base?.copy(raw = detail ?: base.raw),
                    notepadDocumentation = formatNoteText(docs).ifBlank { null },
                )
            }
        }
    }

    fun archiveNotepad(id: Int) {
        if (!requireServerId(id)) return
        archiveNotepadRemote(id)
    }

    private fun archiveNotepadRemote(id: Int) = withSession { token ->
        client.archiveNotepad(token, id)
        _state.update { current ->
            val onDetail = (current.route as? Route.NotepadDetail)?.id == id
            current.copy(
                notepad = current.notepad.filterNot { it.id == id },
                notepadDetail = if (current.notepadDetail?.id == id) null else current.notepadDetail,
                route = if (onDetail) current.backStack.lastOrNull() ?: Route.Notepad else current.route,
                backStack = if (onDetail) current.backStack.dropLast(1) else current.backStack,
                info = "Notiz archiviert",
            )
        }
    }

    fun loadMessages() {
        if (demoActive) return
        withSession { token ->
            val rows = client.messages(token, _state.value.messageType)
            _state.update { it.copy(messages = rows) }
        }
    }

    fun setMessageType(type: Int) {
        if (_state.value.messageType == type) return
        _state.update { it.copy(messageType = type, messages = emptyList()) }
        loadMessages()
    }

    fun loadMessageDetail(id: Int) {
        val row = _state.value.messages.firstOrNull { it.id == id }
        // Never keep the previous message visible while the selected one loads.
        _state.update { it.copy(messageDetail = row) }
        withSession { token ->
            val detail = client.messageDetail(token, id, _state.value.messageType) ?: row?.raw
            _state.update { current ->
                if ((current.route as? Route.MessageDetail)?.id != id) return@update current
                val base = row ?: RawRow(
                    id = id,
                    title = detail?.textOrNull("subject") ?: "Nachricht",
                    subtitle = "",
                    body = "",
                    raw = detail ?: JsonObject(emptyMap()),
                )
                current.copy(
                    messageDetail = base.copy(
                        title = detail?.textOrNull("subject") ?: base.title,
                        subtitle = listOfNotNull(
                            detail?.textOrNull("name"),
                            detail?.textOrNull("date") ?: base.subtitle.takeIf { it.isNotBlank() },
                        ).joinToString(" · "),
                        body = detail?.textOrNull("body") ?: base.body,
                        raw = detail ?: base.raw,
                    ),
                )
            }
        }
    }

    /** Sends a message to the consultant ([typeReceiver] 3) or to [receiverEmail] (6). */
    fun composeMessage(
        subject: String,
        body: String,
        typeReceiver: Int = 3,
        receiverEmail: String = "",
        copyByEmail: Boolean = false,
    ) {
        val cleanBody = body.trim()
        if (cleanBody.isEmpty()) return
        withSession { token ->
            val payload = buildJsonObject {
                put("type_receiver", typeReceiver)
                put("subject", subject.trim().ifBlank { "Nachricht über OpenJobnet" })
                put("body", cleanBody)
                if (receiverEmail.isNotBlank()) put("receiver_email", receiverEmail.trim())
                if (copyByEmail) put("copy_by_email", true)
            }
            client.sendMessage(token, payload)
            // A 401 here would make withSession retry the whole block and send twice.
            val messages = reloadQuietly { client.messages(token, _state.value.messageType) }
                ?: _state.value.messages
            _state.update { current ->
                current.leavingCompose().copy(
                    messages = messages,
                    info = "Nachricht gesendet",
                )
            }
        }
    }

    fun sendMessage(text: String) = composeMessage("Nachricht über OpenJobnet", text)

    fun deleteMessage(id: Int) {
        if (!requireServerId(id)) return
        withSession { token ->
            client.deleteMessage(token, id, _state.value.messageType)
            _state.update { current ->
                val onDetail = (current.route as? Route.MessageDetail)?.id == id
                current.copy(
                    messages = current.messages.filterNot { it.id == id },
                    messageDetail = if (current.messageDetail?.id == id) null else current.messageDetail,
                    route = if (onDetail) current.backStack.lastOrNull() ?: Route.Messages else current.route,
                    backStack = if (onDetail) current.backStack.dropLast(1) else current.backStack,
                    info = "Nachricht gelöscht",
                )
            }
        }
    }

    fun loadAccount() = withSession { token ->
        val account = client.userInfo(token)
        _state.update { it.copy(account = account) }
    }

    fun loadProfessionProfile() {
        if (demoActive) {
            val profile = ProfessionProfile(buildJsonObject {
                put("profession_groups", buildJsonObject {
                    put("vam", buildJsonArray {
                        add(buildJsonObject {
                            put("group", "83112")
                            put("name", "Kinderbetreuung und -erziehung")
                            put("rating", 0)
                            put("training", 0)
                        })
                    })
                })
                put("location_groups", JsonArray(emptyList()))
            })
            _state.update { it.copy(professionSaved = profile, professionDraft = profile, error = null) }
            return
        }
        withSession { token ->
            val editor = client.readEditor(token, _state.value.language)
            val account = _state.value.account ?: client.userInfo(token)
            val appInfo = account.rawObject()?.get("app") as? JsonObject
            val sid = (appInfo?.get("sid") as? JsonPrimitive)?.content ?: "jnagjid"
            val profile = ProfessionProfile(editor)
            _state.update { it.copy(professionSaved = profile, professionDraft = profile, professionSid = sid) }
        }
    }

    fun editProfessionProfile(profile: ProfessionProfile) {
        _state.update { it.copy(professionDraft = profile, error = null) }
    }

    fun closeProfessionDiscard(discard: Boolean) {
        _state.update {
            it.copy(
                discardProfessionChanges = false,
                professionDraft = if (discard) it.professionSaved else it.professionDraft,
            )
        }
        if (discard) back()
    }

    suspend fun findProfessions(query: String, parent: String?, levels: Set<Int>, training: Boolean): List<ProfessionOption> {
        if (demoActive) return listOf(
            ProfessionOption("1", "26212", "Berufe in der Bauelektrik – Fachkräfte"),
            ProfessionOption("2", "83112", "Kinderbetreuung und -erziehung"),
            ProfessionOption("3", "63301", "Berufe im Gastronomieservice"),
        ).filter { it.name.contains(query, ignoreCase = true) || it.code.startsWith(query) }
        return client.professionCatalog(_state.value.professionSid, query, parent, levels, training)
    }

    suspend fun findProfileLocations(query: String): List<FilterOption> =
        if (demoActive) listOf(FilterOption("1206NW31", "Minden-Lübbecke")).filter { it.name.contains(query, true) }
        else client.profileLocations(_state.value.professionSid, query)

    fun saveProfessionProfile() {
        val current = _state.value
        if (current.busy || current.batch?.running == true) return
        val draft = current.professionDraft ?: return
        val baseline = current.professionSaved ?: return
        val patch = draft.patchFrom(baseline)
        if (patch.isEmpty()) return
        if (demoActive) {
            _state.update { it.copy(professionSaved = draft, info = "Berufsprofil im Demo-Modus übernommen") }
            return
        }
        withSession { token ->
            val lang = _state.value.language
            if (!client.saveEditor(token, patch, lang)) throw JobnetException("Berufsprofil konnte nicht gespeichert werden.")
            val confirmed = reloadQuietly { client.readEditor(token, lang) }?.let(::ProfessionProfile)
            val saved = confirmed ?: draft
            val pending = draft.patchFrom(saved).filterKeys { it in patch.keys }
            val remaining = ProfessionProfile(JsonObject(saved.values + pending))
            _state.update {
                it.copy(
                    professionSaved = saved, professionDraft = remaining, resume = saved.values,
                    info = when {
                        pending.isNotEmpty() -> null
                        confirmed == null -> "Jobnet hat das Speichern bestätigt. Das Profil konnte noch nicht neu geladen werden."
                        else -> "Berufsprofil gespeichert"
                    },
                    error = if (pending.isEmpty()) null else "Jobnet hat nicht alle Änderungen übernommen.",
                )
            }
            jobsRevision++
            val refreshed = reloadQuietly { client.jobsPage(token, filters = _state.value.jobFilterSelection) }
            if (refreshed != null) applyJobsPage(refreshed, replace = true)
            else _state.update { it.copy(jobs = emptyList(), jobsTotal = 0, jobsNextOffset = null) }
        }
    }

    // ---- Resume editor ----

    fun loadResume() {
        if (demoActive) {
            _state.update { it.copy(info = "Demo: Profildaten sind nicht mit Jobnet verbunden") }
            return
        }
        withSession { token ->
            val resume = client.editor(token, _state.value.language)
            _state.update { it.copy(resume = resume) }
        }
    }

    fun saveResume(patch: JsonObject, info: String = "Profil gespeichert") {
        if (patch.isEmpty()) {
            _state.update { it.copy(info = "Keine Änderungen") }
            return
        }
        withSession { token ->
            val ok = client.saveEditor(token, patch, _state.value.language)
            if (!ok) throw JobnetException("Profil konnte nicht gespeichert werden")
            val resume = reloadQuietly { client.editor(token, _state.value.language) } ?: _state.value.resume
            _state.update { it.copy(resume = resume, info = info) }
        }
    }

    // ---- Questionnaire ----

    fun loadQuestionnaire() {
        if (demoActive) {
            _state.update { it.copy(info = "Demo: Fragebogen ist nicht mit Jobnet verbunden") }
            return
        }
        withSession { token ->
            val poll = client.questionnaire(token, _state.value.language)
            _state.update { it.copy(questionnaire = poll) }
        }
    }

    fun toggleQuestionAnswer(questionId: Int, answerId: Int, multi: Boolean) {
        _state.update { current ->
            val answers = current.questionnaireAnswers.toMutableMap()
            if (multi) {
                val selected = answers[questionId].orEmpty().toMutableSet()
                if (!selected.add(answerId)) selected.remove(answerId)
                answers[questionId] = selected
            } else {
                answers[questionId] = setOf(answerId)
            }
            current.copy(questionnaireAnswers = answers)
        }
    }

    fun setQuestionText(questionId: Int, text: String) {
        _state.update { current ->
            current.copy(questionnaireText = current.questionnaireText + (questionId to text))
        }
    }

    fun submitQuestionnaire() {
        val state = _state.value
        val poll = state.questionnaire ?: return
        val questions = (poll["questions"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        if (questions.isEmpty()) {
            _state.update { it.copy(info = "Kein Fragebogen verfügbar") }
            return
        }
        val now = System.currentTimeMillis() / 1000
        val answers = buildJsonArray {
            questions.forEach { question ->
                val id = (question["id"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return@forEach
                val type = (question["answer_type"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
                val selected = state.questionnaireAnswers[id].orEmpty()
                val text = state.questionnaireText[id].orEmpty()
                if (selected.isEmpty() && text.isBlank()) return@forEach
                add(buildJsonObject {
                    put("question", id)
                    if (type == 4) {
                        put("answer", buildJsonArray { selected.forEach { add(JsonPrimitive(it)) } })
                    } else if (selected.isNotEmpty()) {
                        put("answer", selected.first())
                    } else {
                        put("answer", text)
                    }
                    if (text.isNotBlank() && selected.isNotEmpty()) put("additional_input", text)
                    put("start_time", now)
                    put("end_time", System.currentTimeMillis() / 1000)
                })
            }
        }
        if (answers.isEmpty()) {
            _state.update { it.copy(info = "Bitte zuerst Antworten auswählen") }
            return
        }
        withSession { token ->
            client.answerQuestionnaire(token, answers)
            val pollAfter = reloadQuietly { client.questionnaire(token, _state.value.language) }
            _state.update {
                it.copy(
                    questionnaire = pollAfter,
                    questionnaireAnswers = emptyMap(),
                    questionnaireText = emptyMap(),
                    info = "Antworten gespeichert",
                )
            }
        }
    }

    fun saveMessageDraft(subject: String, body: String, typeReceiver: Int, receiverEmail: String) {
        val cleanBody = body.trim()
        val cleanSubject = subject.trim()
        if (cleanBody.isEmpty() && cleanSubject.isEmpty()) return
        val draftId = (_state.value.route as? Route.MessageCompose)?.draftId
        withSession { token ->
            val payload = buildJsonObject {
                put("type_receiver", typeReceiver)
                put("subject", cleanSubject.ifBlank { "Nachricht über OpenJobnet" })
                put("body", cleanBody)
                if (receiverEmail.isNotBlank()) put("receiver_email", receiverEmail.trim())
                // MessageWrite.N adds bcc of the applicant mail only for the email draft.
                if (typeReceiver == 6) {
                    val own = _state.value.account?.email?.trim().orEmpty()
                    if (own.isNotBlank()) put("bcc", kotlinx.serialization.json.buildJsonArray {
                        add(kotlinx.serialization.json.JsonPrimitive(own))
                    })
                }
            }
            client.saveMessageDraft(token, payload, draftId)
            val messages = reloadQuietly { client.messages(token, 2) } ?: _state.value.messages
            _state.update { current ->
                current.leavingCompose().copy(
                    messages = messages,
                    messageType = 2,
                    info = "Entwurf gespeichert",
                )
            }
        }
    }

    /**
     * Leaves the composer for the message list. The detail underneath still holds the
     * pre-edit text, so it is dropped instead of shown as if it were current.
     */
    private fun UiState.leavingCompose(): UiState {
        val compose = route as? Route.MessageCompose ?: return this
        var stack = backStack.dropLast(1)
        if (compose.draftId != null && (stack.lastOrNull() as? Route.MessageDetail)?.id == compose.draftId) {
            stack = stack.dropLast(1)
        }
        return copy(
            route = Route.Messages,
            backStack = stack,
            composeSubject = "",
            composeBody = "",
            composeEmail = "",
            messageDetail = if (messageDetail?.id == compose.draftId) null else messageDetail,
        )
    }

    private fun loadComposeDraft(id: Int) = withSession { token ->
        val detail = client.messageDetail(token, id, 2)
            ?: _state.value.messages.firstOrNull { it.id == id }?.raw
        val subject = detail?.textOrNull("subject").orEmpty()
        val body = detail?.textOrNull("body").orEmpty()
        val email = detail?.textOrNull("receiver_email").orEmpty()
        _state.update { current ->
            if ((current.route as? Route.MessageCompose)?.draftId != id) return@update current
            current.copy(composeSubject = subject, composeBody = body, composeEmail = email)
        }
    }

    fun openChat() {
        if (demoActive) {
            _state.update { it.copy(info = "Demo: Chat ist nicht verbunden") }
            return
        }
        if (chatAccepted && _state.value.chatConnected) {
            chatSocket.send(de.pierelucas.openjobnet.chat.chatContactsFrame())
            return
        }
        viewModelScope.launch {
            val session = store.load()
            if (session == null) {
                _state.update { it.copy(error = "Chat braucht eine Anmeldung") }
                return@launch
            }
            val token = usableToken(session)
            if (token == null) {
                expire()
                return@launch
            }
            if (_state.value.account == null) {
                val account = runCatching { client.userInfo(token) }.getOrNull()
                if (account != null) _state.update { it.copy(account = account) }
            }
            val id = applicantId()
            if (id == null) {
                _state.update { it.copy(error = "Chat braucht die Nutzer-Id aus dem Konto") }
                return@launch
            }
            connectChat(id, token)
        }
    }

    /** The refresh action reconnects instead of reusing a possibly stale socket. */
    fun refreshChat() {
        closeChat()
        openChat()
    }

    fun openChatThread(id: Int) {
        openChat()
        if (chatAccepted) sendHistory(id)
        markVisibleRead(id)
    }

    fun sendChat(text: String): Boolean {
        val id = (_state.value.route as? Route.ChatThread)?.id ?: return false
        val clean = text.trim()
        if (clean.isEmpty()) return false
        val frame = de.pierelucas.openjobnet.chat.chatSendFrame(id, clean, System.currentTimeMillis() / 1000)
        if (!chatSocket.send(frame)) {
            _state.update { it.copy(error = "Chat nicht verbunden") }
            return false
        }
        sendHistory(id)
        return true
    }

    fun startCall() {
        if (!de.pierelucas.openjobnet.session.Features.VIDEO_CALL) return
        val id = (_state.value.route as? Route.ChatThread)?.id ?: return
        val contact = _state.value.chatContacts.firstOrNull { it.id == id }
        if (contact?.isRtc != true) return
        val frame = de.pierelucas.openjobnet.chat.chatOpenCallFrame(id, System.currentTimeMillis() / 1000)
        if (!chatSocket.send(frame)) {
            _state.update { it.copy(error = "Chat nicht verbunden") }
        }
    }

    fun acceptCall() {
        val call = _state.value.route as? Route.Call ?: return
        if (call.link.isBlank()) return
        openJobAd(call.link)
    }

    fun declineCall() = back()

    suspend fun loadChatImage(url: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val token = store.load()?.let { usableToken(it) }
            val request = okhttp3.Request.Builder().url(url).get().apply {
                // Chat media lives on the Jobnet host; never send the bearer elsewhere.
                if (token != null && isJobnetUrl(url)) header("Authorization", "Bearer $token")
            }.build()
            client.httpClient().newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else response.body.bytes()
            }
        }.getOrNull()
    }

    private fun connectChat(applicantId: Int, token: String) {
        val epoch = ++chatEpoch
        chatAccepted = false
        _state.update { it.copy(chatConnected = false, chatSelfId = applicantId) }
        chatSocket.onText = { raw ->
            viewModelScope.launch {
                if (epoch != chatEpoch) return@launch
                handleChatFrame(raw)
            }
        }
        chatSocket.onClosed = {
            viewModelScope.launch {
                if (epoch != chatEpoch) return@launch
                _state.update { it.copy(chatConnected = false) }
            }
        }
        chatSocket.connect(applicantId, token)
    }

    private fun handleChatFrame(raw: String) {
        when (val event = de.pierelucas.openjobnet.chat.parseChatEvent(raw)) {
            de.pierelucas.openjobnet.chat.ChatEvent.TokenAccepted -> {
                chatAccepted = true
                chatRefreshTried = false
                _state.update { it.copy(chatConnected = true) }
                chatSocket.send(de.pierelucas.openjobnet.chat.chatInitFrame())
                chatSocket.send(de.pierelucas.openjobnet.chat.chatContactsFrame())
                (_state.value.route as? Route.ChatThread)?.let { sendHistory(it.id) }
            }
            de.pierelucas.openjobnet.chat.ChatEvent.InvalidToken -> {
                if (chatRefreshTried) return
                chatRefreshTried = true
                viewModelScope.launch {
                    val refresh = store.load()?.refreshToken ?: return@launch
                    val next = (refreshToken(refresh) as? RefreshResult.Ok)?.token ?: return@launch
                    val id = applicantId() ?: return@launch
                    connectChat(id, next)
                }
            }
            is de.pierelucas.openjobnet.chat.ChatEvent.Contacts ->
                _state.update { it.copy(chatContacts = event.contacts) }
            is de.pierelucas.openjobnet.chat.ChatEvent.Messages -> {
                _state.update { current ->
                    val merged = LinkedHashMap<Int, de.pierelucas.openjobnet.chat.ChatLine>()
                    current.chatLines.forEach { merged[it.id] = it }
                    event.lines.forEach { merged[it.id] = it }
                    current.copy(chatLines = merged.values.sortedBy { it.isoTime })
                }
                markVisibleRead((_state.value.route as? Route.ChatThread)?.id)
            }
            is de.pierelucas.openjobnet.chat.ChatEvent.CallLink -> {
                val thread = _state.value.route as? Route.ChatThread
                if (de.pierelucas.openjobnet.session.Features.VIDEO_CALL) {
                    val contact = _state.value.chatContacts.firstOrNull { it.id == thread?.id }
                    navigate(Route.Call(event.url, contact?.title.orEmpty(), contact?.photo.orEmpty()))
                } else {
                    // Flag off: no ring dialog. Place a quiet line with the link, or a short info.
                    val contactId = de.pierelucas.openjobnet.chat.resolveCallLinkContact(
                        fromId = event.fromId,
                        toId = event.toId,
                        selfId = _state.value.chatSelfId,
                        currentThreadId = thread?.id,
                        contactIds = _state.value.chatContacts.map { it.id }.toSet(),
                    )
                    val url = de.pierelucas.openjobnet.api.upgradeToHttps(event.url)
                    if (contactId != null) {
                        val line = de.pierelucas.openjobnet.chat.callLinkChatLine(
                            url = url,
                            contactId = contactId,
                            selfId = _state.value.chatSelfId,
                            nowMillis = System.currentTimeMillis(),
                            id = nextCallLineId(),
                        )
                        _state.update { current ->
                            val merged = current.chatLines.filterNot { it.id == line.id } + line
                            current.copy(chatLines = merged.sortedBy { it.isoTime })
                        }
                    } else {
                        _state.update { it.copy(info = "Gesprächslink empfangen: $url") }
                    }
                }
            }
            de.pierelucas.openjobnet.chat.ChatEvent.Ignored -> Unit
        }
    }

    private fun sendHistory(rosterId: Int) {
        if (!chatAccepted) return
        chatSocket.send(
            de.pierelucas.openjobnet.chat.chatHistoryFrame(rosterId, System.currentTimeMillis() / 1000),
        )
    }

    private fun markVisibleRead(contactId: Int?) {
        if (contactId == null) return
        val sid = accountSid() ?: return
        val selfId = _state.value.chatSelfId
        _state.value.chatLines
            .filter { it.belongsTo(contactId) && it.isoReadTime == null && it.fromId != selfId && it.id !in readSent }
            .forEach { line ->
                val sent = chatSocket.send(de.pierelucas.openjobnet.chat.chatReadFrame(sid, line.id))
                if (sent) readSent += line.id
            }
    }

    private fun applicantId(): Int? {
        val applicant = _state.value.account?.rawObject()?.get("applicant") as? JsonObject ?: return null
        return (applicant["id"] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull
    }

    private fun closeChat() {
        chatEpoch++
        chatSocket.close()
        chatAccepted = false
        _state.update { it.copy(chatConnected = false) }
        readSent.clear()
    }

    override fun onCleared() {
        dismissReview()
        closeChat()
        super.onCleared()
    }

    // ---- Privacy, password, account ----

    fun loadPrivacy() {
        if (_state.value.privacyText != null) return
        if (demoActive) {
            _state.update { it.copy(privacyText = "Demo: Datenschutz ist nicht geladen.") }
            return
        }
        val sid = accountSid() ?: ""
        withSession { token ->
            val text = runCatching { client.privacyPolicy(token, _state.value.language, sid, "mobile") }
                .recoverCatching { client.privacyPolicy(token, _state.value.language, sid, "privacy") }
                .getOrElse { it.message ?: "Datenschutz konnte nicht geladen werden" }
            _state.update { it.copy(privacyText = text) }
        }
    }

    fun imprintText(): String? =
        (_state.value.account?.rawObject()?.get("app") as? JsonObject)?.textOrNull("imprint")

    private fun accountSid(): String? {
        val app = _state.value.account?.rawObject()?.get("app") as? JsonObject
        return (app?.get("sid") as? JsonPrimitive)?.content
    }

    fun changePassword(old: String, new: String, confirm: String) {
        if (new.length < 6) {
            _state.update { it.copy(error = "Das neue Passwort braucht mindestens 6 Zeichen") }
            return
        }
        if (new != confirm) {
            _state.update { it.copy(error = "Die Passwörter stimmen nicht überein") }
            return
        }
        withSession { token ->
            client.changePassword(token, old, new, confirm)
            _state.update { it.copy(info = "Passwort geändert") }
        }
    }

    fun deleteAccount() {
        withSession { token ->
            closeChat()
            jobAdToken = null
            client.deleteAccount(token)
            store.clear()
            _state.update { sessionState(AuthState.SignedOut, info = "Konto gelöscht") }
        }
    }

    // ---- LLM ----

    fun setLlmEnabled(enabled: Boolean) {
        settings.llmEnabled = enabled
        _state.update { it.copy(llmEnabled = enabled) }
    }

    fun selectLlmProvider(providerId: String) {
        val provider = LlmProviders.byId(providerId) ?: return
        // Switching to "custom" keeps the address; an old http:// address is refused in saveLlm.
        settings.llmProvider = provider.id
        if (provider.baseUrl.isNotBlank()) settings.llmBaseUrl = provider.baseUrl
        _state.update {
            it.copy(
                llmProvider = provider.id,
                llmBaseUrl = settings.llmBaseUrl,
                llmModels = provider.suggestedModels,
                llmModelsLive = false,
                llmKeySaved = secrets.llmApiKey(settings.llmBaseUrl).isNotBlank(),
                llmConfigured = llmConfig().configured,
            )
        }
        fetchLlmModels(quiet = true)
    }

    fun fetchLlmModels(quiet: Boolean = false) {
        if (!_state.value.llmEnabled || _state.value.llmModelsLoading) return
        val baseUrl = _state.value.llmBaseUrl.trim()
        if (baseUrl.isBlank()) {
            _state.update { it.copy(error = "Zuerst eine Base-URL eintragen") }
            return
        }
        LlmProviders.validateBaseUrl(baseUrl)?.let { problem ->
            _state.update { it.copy(error = problem) }
            return
        }
        val key = secrets.llmApiKey(baseUrl)
        viewModelScope.launch {
            _state.update { it.copy(llmModelsLoading = true) }
            runCatching { withContext(Dispatchers.IO) { llmCatalog.models(baseUrl, key) } }
                .onSuccess { result ->
                    _state.update {
                        if (it.llmBaseUrl != baseUrl) return@update it.copy(llmModelsLoading = false)
                        it.copy(
                            llmModelsLoading = false,
                            llmModels = result.models,
                            llmModelsLive = result.live,
                            info = when {
                                quiet -> it.info
                                result.live -> "${result.models.size} Modelle geladen"
                                else -> "${result.models.size} Vorschläge (Liste nicht abrufbar)"
                            },
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        if (it.llmBaseUrl != baseUrl) return@update it.copy(llmModelsLoading = false)
                        it.copy(
                            llmModelsLoading = false,
                            error = "Modellliste nicht abrufbar: ${error.message?.take(140)}",
                        )
                    }
                }
        }
    }

    // ---- Documents ----

    fun loadDocuments() {
        viewModelScope.launch {
            val documents = documentStore.load(settings.legacyActiveCvId)
            _state.update { it.copy(documents = documents) }
        }
    }

    fun importDocument(uri: Uri, category: DocCategory, kind: DocKind) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            runCatching {
                withContext(Dispatchers.IO) {
                    val resolver = getApplication<Application>().contentResolver
                    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "dokument"
                    runCatching {
                        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                            if (it.moveToFirst()) name = it.getString(0) ?: name
                        }
                    }
                    val mime = resolver.getType(uri) ?: "application/octet-stream"
                    // Read at most MAX_BYTES + 1: a huge pick must not load fully into memory first.
                    val bytes = resolver.openInputStream(uri)?.use { input ->
                        val buffer = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(64 * 1024)
                        var total = 0
                        while (true) {
                            val read = input.read(chunk)
                            if (read < 0) break
                            total += read
                            check(total <= DocumentStore.MAX_BYTES) { "Datei ist größer als 15 MB" }
                            buffer.write(chunk, 0, read)
                        }
                        buffer.toByteArray()
                    } ?: error("Datei nicht lesbar")
                    val included = category == DocCategory.OwnCv &&
                        _state.value.documents.none { it.category == DocCategory.OwnCv && it.includeByDefault }
                    documentStore.import(name, mime, bytes, category, kind, included)
                }
            }.onSuccess { document ->
                if (document.includeByDefault) {
                    settings.defaultAttachmentIds = (settings.defaultAttachmentIds + document.id).distinct()
                }
                val documents = documentStore.load(settings.legacyActiveCvId)
                _state.update {
                    it.copy(
                        busy = false,
                        documents = documents,
                        defaultAttachmentIds = settings.defaultAttachmentIds,
                        info = "Dokument importiert",
                    )
                }
            }.onFailure { fail(it) }
        }
    }

    fun deleteDocument(id: String) {
        viewModelScope.launch {
            val document = _state.value.documents.firstOrNull { it.id == id } ?: return@launch
            documentStore.delete(document)
            settings.defaultAttachmentIds = settings.defaultAttachmentIds - id
            val documents = documentStore.load(settings.legacyActiveCvId)
            _state.update {
                it.copy(
                    documents = documents,
                    defaultAttachmentIds = settings.defaultAttachmentIds,
                    info = "Dokument gelöscht",
                )
            }
        }
    }

    fun setDocumentIncluded(id: String, included: Boolean) {
        viewModelScope.launch {
            val target = _state.value.documents.firstOrNull { it.id == id }
            var next = if (included) {
                (settings.defaultAttachmentIds + id).distinct()
            } else {
                settings.defaultAttachmentIds - id
            }
            // Only one own CV is the default CV.
            if (included && target?.category == DocCategory.OwnCv) {
                val replaced = _state.value.documents
                    .filter { it.category == DocCategory.OwnCv && it.id != id && it.includeByDefault }
                replaced.forEach { documentStore.setIncluded(it.id, false) }
                next = next - replaced.map { it.id }.toSet()
            }
            documentStore.setIncluded(id, included)
            settings.defaultAttachmentIds = next
            val documents = documentStore.load(settings.legacyActiveCvId)
            _state.update {
                it.copy(
                    documents = documents,
                    defaultAttachmentIds = next,
                    info = if (included) "Wird standardmäßig angehängt" else "Nicht mehr angehängt",
                )
            }
        }
    }

    fun setJobnetCvIncluded(included: Boolean) {
        val next = if (included) {
            (settings.defaultAttachmentIds + JOBNET_CV_ID).distinct()
        } else {
            settings.defaultAttachmentIds - JOBNET_CV_ID
        }
        settings.defaultAttachmentIds = next
        _state.update {
            it.copy(
                defaultAttachmentIds = next,
                info = if (included) "Jobnet-Lebenslauf wird angehängt" else "Jobnet-Lebenslauf nicht angehängt",
            )
        }
    }

    fun uploadDocumentToJobnet(id: String) = withSession { token ->
        val document = _state.value.documents.firstOrNull { it.id == id }
            ?: throw IllegalStateException("Dokument nicht gefunden")
        val bytes = documentStore.bytesFor(document) ?: throw IllegalStateException("Datei fehlt")
        client.uploadDocument(token, bytes, document.name, document.mime)
        documentStore.markUploaded(id)
        val documents = documentStore.load(settings.legacyActiveCvId)
        _state.update {
            it.copy(documents = documents, info = "Zu Jobnet hochgeladen")
        }
    }

    fun documentFile(id: String): File? =
        _state.value.documents.firstOrNull { it.id == id }?.let { documentStore.fileFor(it) }

    // ---- Drafts ----

    private fun newDraft(job: JobModel, kind: DraftKind): CoverDraft = CoverDraft(
        id = UUID.randomUUID().toString(),
        kind = kind,
        job = JobSnapshot(
            id = job.id,
            source = job.source,
            title = job.position.orEmpty(),
            company = job.companyName.orEmpty(),
            location = job.location.orEmpty(),
            link = (job.originalUrl ?: job.jobLink).orEmpty(),
            description = JobText.description(job.raw),
        ),
        recipient = if (kind == DraftKind.Application) job.applyEmail.orEmpty() else "",
        subject = if (kind == DraftKind.Application) {
            LetterTemplates.subject(JobSnapshot(title = job.position.orEmpty()))
        } else {
            "Anschreiben"
        },
        postal = Postal(address = Address(company = job.companyName.orEmpty()), options = printDefaults),
        attachmentIds = settings.defaultAttachmentIds,
    )

    fun startFromJob(job: JobModel, kind: DraftKind, sendNow: Boolean, byPost: Boolean = false) {
        if (_state.value.busy) return
        val draft = newDraft(job, kind).let { it.copy(postal = it.postal.copy(enabled = byPost)) }
        viewModelScope.launch {
            addDraft(draft)
            openDraft(draft.id)
            _state.update { it.copy(busy = true, error = null) }
            val outcome = generateFor(draft.id, resolveStyle(draft.job), "")
            _state.update { it.copy(busy = false) }
            if (sendNow && kind == DraftKind.Application) {
                val current = _state.value.drafts.firstOrNull { it.id == draft.id }
                when {
                    // The LLM message from generateFor stays; nothing is sent with a template text.
                    outcome == GenOutcome.TemplateAfterLlmFailure -> Unit
                    outcome == GenOutcome.Failed -> Unit
                    current?.recipient.isNullOrBlank() -> _state.update {
                        it.copy(info = "Kein Empfänger in den Jobnet-Daten. Bitte eintragen und senden.")
                    }
                    else -> sendDraft(draft.id, allowTemplateText = false)
                }
            }
        }
    }

    fun openDraft(id: String) {
        postalMessage = null
        val draft = _state.value.drafts.firstOrNull { it.id == id } ?: return
        _state.update {
            it.copy(
                backStack = it.backStack + it.route,
                route = Route.DraftDetail(id),
                editor = EditorState(
                    draftId = id,
                    postal = draft.postal,
                    recipient = draft.recipient,
                    subject = draft.subject,
                    letterText = draft.letterText,
                    mailText = draft.mailText,
                    style = WritingStyle.parse(draft.style),
                    attachmentIds = draft.attachmentIds,
                ),
            )
        }
    }

    internal var postalAccess by mutableStateOf(secrets.postalCredentials())
        private set
    val printDefaults get() = secrets.printDefaults()
    var postalBusy by mutableStateOf(false)
        private set
    var postalMessage by mutableStateOf<String?>(null)
        private set
    var review by mutableStateOf<Review?>(null)
        private set

    class Review(val editor: EditorState, val output: CoverDraft, val print: PrintFile, val auth: Credentials, val price: Int?, val balance: Int?)

    fun dismissReview() {
        review?.print?.file?.delete()
        review = null
    }


    private fun postalTask(block: suspend () -> Unit) {
        if (postalBusy) return
        postalBusy = true
        postalMessage = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: Exception) {
                postalMessage = when (e) {
                    is IllegalStateException, is IllegalArgumentException -> e.message?.takeIf {
                        it.startsWith("LetterXpress") || it.startsWith("Bitte") || it.startsWith("Auftrag") ||
                            it.startsWith("Druckdatei") || it.startsWith("Anlage") || it.contains("bereitstellen")
                    }
                    else -> null
                } ?: "Brief nicht verarbeitet. Verbindung, Zugang und PDF-Anlagen prüfen."
            } finally {
                postalBusy = false
            }
        }
    }

    fun savePostal(user: String, key: String, test: Boolean, options: PrintOptions) {
        secrets.savePostal(user.trim(), key.trim(), test, options)
        postalAccess = secrets.postalCredentials()
        postalMessage = "Briefversand gespeichert"
    }

    fun checkBalance() = postalTask {
        check(!demoActive) { "Bitte außerhalb der Demo testen." }
        val balance = withContext(Dispatchers.IO) { LetterXpress(postalAccess).balance() }
        postalMessage = "Verbunden · Guthaben ${euro(balance)}"
    }

    fun editPostal(postal: Postal) {
        if (postalBusy || _state.value.editor?.postal?.locked == true) return
        postalMessage = null
        updateEditor { it.copy(postal = postal) }
        saveEditor()
    }

    fun copyTestDraft() {
        val current = _state.value.editor ?: return
        val draft = _state.value.drafts.singleOrNull { it.id == current.draftId } ?: return
        if (draft.postal.order?.test != true || postalBusy) return
        viewModelScope.launch {
            val copy = draft.copy(id = UUID.randomUUID().toString(), createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis(), postal = draft.postal.copy(order = null))
            addDraft(copy)
            openDraft(copy.id)
        }
    }

    fun preparePostal(quote: Boolean) = postalTask {
        val editor = requireNotNull(_state.value.editor)
        val contacts = applicationContacts()
        val profile = contacts.profile
        val postal = editor.postal
        require(postal.enabled && !postal.locked && postal.address.valid && postal.address.confirmed) {
            "Bitte die vollständige Empfängeradresse bestätigen."
        }
        require(profile.hasAddress && profile.zip.matches(Regex("[0-9]{5}"))) { "Bitte Absender im Profil vervollständigen." }
        require(editor.letterText.isNotBlank()) { "Bitte ein Anschreiben eingeben." }
        persistEditor(editor)
        val draft = _state.value.drafts.single { it.id == editor.draftId }
        check(!draft.isSent && draft.postal == postal && draft.kind == DraftKind.Application)
        val auth = postalAccess
        val documents = _state.value.documents.associateBy { it.id }
        val resume = if (JOBNET_CV_ID in editor.attachmentIds) {
            requireNotNull(ensureResume()) { "Bitte Jobnet-Lebenslauf laden oder abwählen." }
        } else null
        val output = contacts.draft(draft)
        val print = withContext(Dispatchers.IO) {
            var size = 0L
            val extras = editor.attachmentIds.distinct().sortedBy {
                when {
                    it == JOBNET_CV_ID -> 0
                    documents[it]?.category == DocCategory.OwnCv -> 1
                    else -> 2
                }
            }.map { id ->
                val pair = if (id == JOBNET_CV_ID) "Lebenslauf.pdf" to ExportService.resumePdfBytes(profile, contacts.resume(resume))
                else {
                    val doc = requireNotNull(documents[id]) { "Anlage fehlt. Bitte Auswahl prüfen." }
                    doc.name to requireNotNull(documentStore.bytesFor(doc)) { "Anlage fehlt. Bitte Auswahl prüfen." }
                }
                size += pair.second.size
                require(size <= 12_000_000) { "Anlagen über 12 MB. Bitte verkleinern." }
                pair
            }
            val cover = ExportService.pdfBytes(profile, output, PdfStyle(), extras.map { it.first }, letterAssets())
            assemble(getApplication<Application>(), cover, extras)
        }
        try {
            val api = LetterXpress(auth)
            val priced = quote && !demoActive && auth.configured
            val price = if (priced) withContext(Dispatchers.IO) { api.price(postal.options, print.pages) } else null
            val balance = if (priced) withContext(Dispatchers.IO) { api.balance() } else null
            if (contacts.privacy == contactPrivacy && editor == _state.value.editor && _state.value.route == Route.DraftDetail(editor.draftId)) {
                review = Review(editor, output, print, auth, price, balance)
            } else print.file.delete()
        } catch (e: Exception) {
            print.file.delete()
            throw e
        }
    }

    private suspend fun recordOrder(id: String, order: Order, output: CoverDraft? = null) {
        mutateDraft(id) {
            val sent = !order.test && order.id != null && order.status in listOf("queue", "hold", "done")
            (output ?: it).copy(postal = it.postal.copy(order = order), status = if (sent) DraftStatus.Sent else DraftStatus.Draft,
                sentAt = if (sent) order.created else null, error = null)
        }
        updateEditor { if (it.draftId == id) it.copy(postal = it.postal.copy(order = order)) else it }
    }

    fun submitPostal() = postalTask {
        val r = requireNotNull(review)
        val auth = postalAccess
        val id = r.editor.draftId
        check(!demoActive && auth.test == r.auth.test && auth.user == r.auth.user && auth.key == r.auth.key)
        val api = LetterXpress(auth)
        val options = r.editor.postal.options
        val price = withContext(Dispatchers.IO) { api.price(options, r.print.pages) }
        check(price == r.price) { "Bitte erneut prüfen. Der Preis hat sich geändert." }
        check(auth.test || withContext(Dispatchers.IO) { api.balance() } >= price) { "Bitte Guthaben aufladen." }
        val bytes = withContext(Dispatchers.IO) { r.print.file.readBytes() }
        check(review === r && r.editor == _state.value.editor && !r.editor.postal.locked)
        check(_state.value.drafts.any { it.id == id && !it.isSent && it.postal == r.editor.postal })
        val pending = Order(UUID.randomUUID().toString(), auth.user, auth.test, r.print.pages, price, System.currentTimeMillis())
        withContext(NonCancellable) {
            // Persist the reference before touching the network. A lost response must never enable a second POST.
            recordOrder(id, pending, r.output)
            dismissReview()
            try {
                val result = withContext(Dispatchers.IO) { api.submit(pending, options, bytes) }
                recordOrder(id, result)
                postalMessage = if (auth.test) "Testauftrag übertragen. Kein Postversand." else "Auftrag übermittelt."
            } catch (e: Exception) {
                postalMessage = "Auftrag unklar. Status aktualisieren und im Konto prüfen. Nicht erneut senden."
            }
        }
    }

    fun updateOrder(cancel: Boolean) = postalTask {
        val editor = requireNotNull(_state.value.editor)
        val order = requireNotNull(editor.postal.order)
        val auth = postalAccess
        check(!demoActive && auth.user == order.account && auth.test == order.test) {
            "Bitte dasselbe LetterXpress-Konto und denselben Testmodus verwenden."
        }
        val api = LetterXpress(auth)
        val result = withContext(Dispatchers.IO) { if (cancel) api.cancel(order) else api.refresh(order) }
        recordOrder(editor.draftId, result)
        postalMessage = result.label
    }

    fun editRecipient(value: String) = updateEditor { it.copy(recipient = value) }
    fun editSubject(value: String) = updateEditor { it.copy(subject = value) }
    fun editLetter(value: String) = updateEditor { it.copy(letterText = value) }
    fun editMail(value: String) = updateEditor { it.copy(mailText = value) }
    fun editStyle(value: WritingStyle) = updateEditor { it.copy(style = value) }
    fun editInstruction(value: String) = updateEditor { it.copy(instruction = value) }

    fun toggleDraftAttachment(id: String) {
        val editor = _state.value.editor ?: return
        val next = if (id in editor.attachmentIds) {
            editor.attachmentIds - id
        } else {
            editor.attachmentIds + id
        }
        updateEditor { it.copy(attachmentIds = next) }
        saveEditor()
    }

    private fun updateEditor(transform: (EditorState) -> EditorState) {
        _state.update { it.copy(editor = it.editor?.let(transform)) }
    }

    fun saveEditor(showInfo: Boolean = false) {
        val editor = _state.value.editor ?: return
        viewModelScope.launch {
            persistEditor(editor)
            if (showInfo) _state.update { it.copy(info = "Entwurf gespeichert") }
        }
    }

    private suspend fun persistEditor(editor: EditorState) {
        mutateDraft(editor.draftId) {
            if (it.isSent || it.postal.locked) return@mutateDraft it
            // Whoever edits the text has read it: the template flag no longer blocks the batch send.
            val edited = editor.letterText != it.letterText || editor.mailText != it.mailText
            it.copy(
                postal = editor.postal,
                recipient = editor.recipient.trim(),
                subject = editor.subject.trim(),
                letterText = editor.letterText,
                mailText = editor.mailText,
                style = editor.style.name,
                attachmentIds = editor.attachmentIds,
                updatedAt = System.currentTimeMillis(),
                templateFallback = it.templateFallback && !edited,
            )
        }
        _state.update { value ->
            if (value.editor?.draftId == editor.draftId) {
                value.copy(editor = value.editor.copy(generating = value.editor.generating))
            } else {
                value
            }
        }
    }

    fun regenerate(sendAfter: Boolean = false) {
        val editor = _state.value.editor ?: return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null, info = null) }
            persistEditor(editor)
            val outcome = generateFor(editor.draftId, editor.style, editor.instruction)
            _state.update { it.copy(busy = false) }
            // Only a real LLM text goes out directly after generating.
            if (outcome == GenOutcome.Ok && sendAfter) sendDraft(editor.draftId, allowTemplateText = false)
        }
    }

    /**
     * [allowTemplateText] is true for the manual send button in the editor: the user sees the text.
     * 1-click and "generate and send" pass false so a template after an LLM failure never goes out.
     */
    fun sendDraft(id: String, allowTemplateText: Boolean = true) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            _state.value.editor?.takeIf { it.draftId == id }?.let { persistEditor(it) }
            val ok = doSend(id, quiet = false, allowTemplateText = allowTemplateText)
            _state.update { it.copy(busy = false) }
            if (ok) {
                _state.update { it.copy(info = "Bewerbung gesendet") }
                val editor = _state.value.editor
                if (editor?.draftId == id) {
                    _state.update {
                        it.copy(editor = it.editor?.copy(generating = false))
                    }
                }
            }
        }
    }

    fun deleteDraft(id: String) {
        if (postalBusy) return
        viewModelScope.launch {
            removeDraft(id)
            _state.update { value ->
                val onDetail = (value.route as? Route.DraftDetail)?.id == id
                value.copy(
                    route = if (onDetail) value.backStack.lastOrNull() ?: Route.Applications else value.route,
                    backStack = if (onDetail) value.backStack.dropLast(1) else value.backStack,
                    editor = if (value.editor?.draftId == id) null else value.editor,
                    info = "Eintrag gelöscht",
                )
            }
        }
    }

    fun clearDraftError(id: String) {
        viewModelScope.launch { mutateDraft(id) { it.copy(error = null) } }
    }

    fun deleteDrafts(ids: Set<String>) {
        if (postalBusy) return
        if (ids.isEmpty()) return
        viewModelScope.launch {
            draftMutex.withLock {
                val next = _state.value.drafts.filterNot { it.id in ids }
                _state.update { it.copy(drafts = next, info = "${ids.size} Einträge gelöscht") }
                draftStore.save(next)
            }
        }
    }

    // ---- Batch ----

    fun generateForAll(channel: DeliveryChannel) {
        if (_state.value.busy || batchJob?.isActive == true) return
        batchJob = viewModelScope.launch {
            try {
                val loaded = loadRemainingJobPages()
                if (!loaded) return@launch
                val candidates = BatchPlanner.generationCandidates(_state.value.jobs, _state.value.drafts, channel)
                val skipped = _state.value.jobs.size - candidates.size
                if (candidates.isEmpty()) {
                    _state.update {
                        it.copy(
                            batch = it.batch?.copy(running = false, summary = "Keine neuen Stellen für ${channel.label}-Entwürfe."),
                            info = "Keine neuen Stellen für ${channel.label}-Entwürfe.",
                        )
                    }
                    return@launch
                }
                runGenerateFor(candidates, skipped, channel)
            } catch (cancel: CancellationException) {
                val done = _state.value.batch?.done ?: 0
                val total = _state.value.batch?.total ?: done
                _state.update {
                    it.copy(
                        batch = it.batch?.copy(
                            running = false,
                            cancelled = true,
                            summary = "Abgebrochen nach $done von $total",
                        ),
                        info = "Abgebrochen nach $done von $total",
                    )
                }
                throw cancel
            } finally {
                batchJob = null
            }
        }
    }

    /**
     * Fetches remaining job-list pages (GET only) with a short pause between requests.
     * Returns false if the user cancelled. A network error or the page cap stops the
     * backfill; generation then continues with whatever is already loaded.
     */
    private suspend fun loadRemainingJobPages(): Boolean {
        if (_state.value.jobsNextOffset == null) return true
        val revision = ++jobsRevision
        val startCount = _state.value.jobs.size
        val advertised = maxOf(_state.value.jobsTotal, startCount)
        _state.update {
            it.copy(
                batch = BatchState(mode = BatchMode.LoadJobs, total = advertised, done = startCount),
                error = null,
                info = null,
            )
        }
        var pages = 0
        var lastOffset: Int? = null
        var stoppedEarly = false
        try {
            while (JobPager.shouldFetch(pages, _state.value.jobs.size, _state.value.jobsNextOffset, lastOffset)) {
                currentCoroutineContext().ensureActive()
                val offset = _state.value.jobsNextOffset ?: break
                if (pages > 0) delay(JobPager.PAGE_GAP_MS)
                currentCoroutineContext().ensureActive()
                val before = _state.value.jobs.size
                val page = if (demoActive) {
                    de.pierelucas.openjobnet.ui.DemoData.page(offset)
                } else {
                    requestJobsPage(offset)
                }
                currentCoroutineContext().ensureActive()
                if (revision != jobsRevision) return false
                applyJobsPage(page, replace = false)
                lastOffset = offset
                pages++
                val after = _state.value.jobs.size
                _state.update {
                    val total = maxOf(it.jobsTotal, it.jobs.size, advertised)
                    it.copy(batch = it.batch?.copy(done = it.jobs.size, total = total))
                }
                if (page.jobs.isEmpty() || after <= before) {
                    stoppedEarly = true
                    break
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            _state.update {
                it.copy(info = "Weitere Stellen konnten nicht geladen werden (${error.message?.take(80)}). Es geht mit den bereits geladenen weiter.")
            }
            stoppedEarly = true
        }
        if (_state.value.jobsNextOffset != null && !JobPager.shouldFetch(pages, _state.value.jobs.size, _state.value.jobsNextOffset, lastOffset)) {
            // Cap reached while the server still has pages.
            stoppedEarly = true
        }
        if (stoppedEarly && _state.value.jobsNextOffset != null) {
            _state.update {
                val note = "Es wurden ${_state.value.jobs.size} von ${_state.value.jobsTotal} Stellen geladen (Limit oder Fehler). Es geht mit diesen weiter."
                it.copy(info = it.info ?: note)
            }
        }
        return true
    }

    /** Read-only list request, usable from an already running batch coroutine. */
    private suspend fun requestJobsPage(offset: Int): de.pierelucas.openjobnet.api.JobsPage {
        val session = store.load() ?: error("Nicht angemeldet")
        var token = usableToken(session) ?: error("Sitzung abgelaufen")
        val filters = _state.value.jobFilterSelection
        return try {
            client.jobsPage(token, type = 0, offset = offset, filters = filters)
        } catch (error: de.pierelucas.openjobnet.api.JobnetException) {
            if (error.status != 401) throw error
            when (val refreshed = refreshToken(store.load()?.refreshToken ?: session.refreshToken)) {
                is RefreshResult.Ok -> client.jobsPage(refreshed.token, type = 0, offset = offset, filters = filters)
                is RefreshResult.Rejected -> {
                    expire()
                    error("Sitzung abgelaufen")
                }
                is RefreshResult.Unavailable -> throw de.pierelucas.openjobnet.api.JobnetException("Keine Verbindung. Die Anmeldung bleibt gespeichert.")
            }
        }
    }

    private suspend fun runGenerateFor(candidates: List<de.pierelucas.openjobnet.api.JobModel>, skipped: Int, channel: DeliveryChannel) {
        _state.update {
            it.copy(
                batch = BatchState(mode = BatchMode.Generate, channel = channel, total = candidates.size, skipped = skipped),
                error = null,
            )
        }
        var done = 0
        var created = 0
        var failed = 0
        var held = 0
        var stoppedByLlm = false
        for (job in candidates) {
            currentCoroutineContext().ensureActive()
            val base = newDraft(job, DraftKind.Application)
            val draft = if (channel == DeliveryChannel.Post) {
                val address = suggestedAddress(base.job.description, base.job.company) ?: base.postal.address
                base.copy(postal = base.postal.copy(enabled = true, address = address))
            } else base
            addDraft(draft)
            when (generateFor(draft.id, resolveStyle(draft.job), "", quiet = true)) {
                GenOutcome.Ok -> created++
                GenOutcome.TemplateAfterLlmFailure -> {
                    created++
                    held++
                    stoppedByLlm = true
                }
                GenOutcome.Failed -> failed++
            }
            done++
            _state.update {
                it.copy(batch = it.batch?.copy(done = done, sent = created, failed = failed, held = held))
            }
            if (stoppedByLlm) break
        }
        val rest = candidates.size - done
        val summary = buildString {
            append(if (created == 1) "1 ${channel.label}-Entwurf erstellt" else "$created ${channel.label}-Entwürfe erstellt")
            if (failed > 0) append(", $failed Fehler")
            if (held > 0) {
                append(". LLM nicht erreichbar: der letzte Entwurf enthält nur den Vorlagentext und ist nicht ")
                append("für den Sammelversand freigegeben. $rest weitere Stellen wurden nicht bearbeitet")
            }
            append(". Nichts wurde gesendet.")
        }
        _state.update {
            it.copy(
                batch = it.batch?.copy(running = false, summary = summary),
                info = summary,
            )
        }
    }

    /**
     * Batch send of the selected drafts with a gap between the mails and a maximum per run.
     * In test mode the same loop runs (selection, waiting, progress, abort) but nothing is sent.
     */
    fun sendSelected(ids: Set<String>) {
        if (batchJob?.isActive == true || _state.value.busy) return
        val gap = settings.sendGapSeconds
        val plan = BatchPlanner.plan(ids, _state.value.drafts, settings.sendMaxPerRun)
        if (plan.toSend.isEmpty()) {
            _state.update { it.copy(info = "Nichts zu senden: Die Auswahl enthält keinen versandfähigen Entwurf.") }
            return
        }
        val simulated = demoActive
        if (!simulated) {
            if (!smtpConfig().configured) {
                _state.update { it.copy(error = "SMTP ist nicht konfiguriert (Einstellungen)") }
                return
            }
            if (settings.profile().name.isBlank()) {
                _state.update { it.copy(error = "Profilname fehlt (Einstellungen)") }
                return
            }
        }
        _state.update {
            it.copy(
                batch = BatchState(
                    mode = BatchMode.Send,
                    total = plan.toSend.size,
                    skipped = plan.skippedTotal,
                    deferred = plan.deferred,
                    simulated = simulated,
                ),
                error = null,
                info = null,
            )
        }
        batchJob = viewModelScope.launch {
            val limiter = SendLimiter(gap * 1000L)
            var done = 0
            var sent = 0
            var failed = 0
            var skipped = plan.skippedTotal
            try {
                for (planned in plan.toSend) {
                    currentCoroutineContext().ensureActive()
                    limiter.awaitTurn { remaining ->
                        val seconds = ((remaining + 999) / 1000).toInt()
                        _state.update { it.copy(batch = it.batch?.copy(waitSeconds = seconds)) }
                    }
                    currentCoroutineContext().ensureActive()
                    _state.update { it.copy(batch = it.batch?.copy(waitSeconds = 0)) }
                    // State may have changed while waiting (sent by hand, deleted, edited).
                    val current = _state.value.drafts.firstOrNull { it.id == planned.id }
                    if (current == null || !BatchPlanner.isSendable(current) ||
                        BatchPlanner.blockedByPostalOrder(current, _state.value.drafts)) {
                        skipped++
                    } else if (simulated) {
                        sent++
                        limiter.markAttempt()
                    } else {
                        val ok = doSend(current.id, quiet = true, allowTemplateText = false)
                        limiter.markAttempt()
                        if (ok) sent++ else failed++
                    }
                    done++
                    _state.update {
                        it.copy(batch = it.batch?.copy(done = done, sent = sent, failed = failed, skipped = skipped))
                    }
                }
                finishSend(plan.deferred, done, sent, failed, skipped, simulated, cancelled = false)
            } catch (cancel: CancellationException) {
                finishSend(plan.deferred, done, sent, failed, skipped, simulated, cancelled = true)
                throw cancel
            } finally {
                batchJob = null
            }
        }
    }

    private fun finishSend(
        deferred: Int,
        done: Int,
        sent: Int,
        failed: Int,
        skipped: Int,
        simulated: Boolean,
        cancelled: Boolean,
    ) {
        val total = _state.value.batch?.total ?: done
        val summary = buildString {
            append(if (cancelled) "Abgebrochen nach $done von $total. " else "")
            append(if (simulated) "Testmodus: $sent würden gesendet, nichts wurde gesendet" else "$sent gesendet")
            if (failed > 0) append(", $failed Fehler")
            if (skipped > 0) append(", $skipped übersprungen")
            if (deferred > 0) append(". $deferred weitere bleiben Entwurf (Höchstzahl pro Durchgang)")
            if (cancelled && total > done) append(". ${total - done} nicht mehr bearbeitet, bleiben Entwurf")
        }
        _state.update {
            it.copy(
                batch = it.batch?.copy(running = false, cancelled = cancelled, waitSeconds = 0, summary = summary),
                info = summary,
            )
        }
    }

    fun cancelBatch() {
        // The coroutine writes the summary. A mail that is already on its way still finishes
        // and is marked as sent (NonCancellable in doSend).
        batchJob?.cancel()
    }

    fun clearBatch() {
        if (_state.value.batch?.running == true) return
        _state.update { it.copy(batch = null) }
    }

    // ---- Export ----

    fun export(ids: Set<String>, uri: Uri, zip: Boolean) {
        val contacts = applicationContacts()
        val drafts = _state.value.drafts.filter { it.id in ids }.map(contacts::draft)
        if (drafts.isEmpty()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            runCatching {
                withContext(Dispatchers.IO) {
                    val resolver = getApplication<Application>().contentResolver
                    resolver.openOutputStream(uri)?.use { out ->
                        if (drafts.size == 1 && !zip) {
                            out.write(
                                ExportService.pdfBytes(
                                    contacts.profile,
                                    drafts.first(),
                                    settings.pdfStyle(),
                                    attachmentNames(drafts.first().attachmentIds),
                                    letterAssets(),
                                ),
                            )
                        } else {
                            ExportService.writeZip(out, drafts, contacts.profile, settings.pdfStyle(), letterAssets()) {
                                attachmentNames(it.attachmentIds)
                            }
                        }
                    } ?: error("Ziel nicht beschreibbar")
                }
            }.onSuccess {
                _state.update { it.copy(busy = false, info = "Export gespeichert") }
            }.onFailure { fail(it) }
        }
    }

    // ---- Preview ----

    private fun attachmentNames(ids: List<String>): List<String> =
        ids.distinct().mapNotNull { attachmentId ->
            when (attachmentId) {
                JOBNET_CV_ID -> "Lebenslauf.pdf"
                else -> _state.value.documents.firstOrNull { it.id == attachmentId }?.name
            }
        }

    fun previewJobnetCv() {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            runCatching {
                val resume = ensureResume()
                withContext(Dispatchers.IO) {
                    val dir = File(getApplication<Application>().cacheDir, "exports").apply { mkdirs() }
                    val file = File(dir, "jobnet-cv.pdf")
                    val contacts = applicationContacts()
                    file.outputStream().use { ResumePdf.render(contacts.profile, contacts.resume(resume), it) }
                    file
                }
            }.onSuccess { file ->
                _state.update { it.copy(busy = false) }
                navigate(Route.PdfPreview(file.absolutePath, "Lebenslauf"))
            }.onFailure { fail(it) }
        }
    }

    fun preparePreview(id: String) {
        viewModelScope.launch {
            val stored = _state.value.drafts.firstOrNull { it.id == id } ?: return@launch
            val editor = _state.value.editor?.takeIf { it.draftId == id }
            val draft = if (editor == null) stored else stored.copy(
                recipient = editor.recipient,
                subject = editor.subject,
                letterText = editor.letterText,
                mailText = editor.mailText,
                attachmentIds = editor.attachmentIds,
            )
            val contacts = applicationContacts()
            val attachmentNames = attachmentNames(draft.attachmentIds)
            runCatching {
                withContext(Dispatchers.IO) {
                    val dir = File(getApplication<Application>().cacheDir, "exports").apply { mkdirs() }
                    val file = File(dir, "preview-${draft.id}.pdf")
                    val temp = File(dir, "preview-${draft.id}.pdf.tmp")
                    temp.outputStream().use {
                        DinLetter.render(
                            contacts.profile,
                            contacts.draft(draft),
                            settings.pdfStyle(),
                            it,
                            attachmentNames,
                            letterAssets(),
                        )
                    }
                    if (!temp.renameTo(file)) {
                        temp.copyTo(file, overwrite = true)
                        temp.delete()
                    }
                    file
                }
            }.onSuccess { file ->
                _state.update { value ->
                    if (value.editor?.draftId == id) {
                        value.copy(editor = value.editor.copy(previewPath = file.absolutePath))
                    } else {
                        value
                    }
                }
            }.onFailure { fail(it) }
        }
    }

    // ---- Settings ----

    fun saveProfile(
        name: String,
        street: String,
        zip: String,
        city: String,
        phone: String,
        email: String,
        profileText: String,
        availability: String,
        salary: String,
    ) {
        settings.fullName = name
        settings.street = street
        settings.zip = zip
        settings.city = city
        settings.phone = phone
        settings.email = email
        settings.profileText = profileText
        settings.availability = availability
        settings.salary = salary
        _state.update { it.copy(profile = settings.profile(), info = "Profil gespeichert") }
    }

    fun saveLlm(baseUrl: String, model: String, apiKey: String) {
        LlmProviders.validateBaseUrl(baseUrl)?.let { problem ->
            _state.update { it.copy(error = "LLM nicht gespeichert: $problem") }
            return
        }
        val previousBaseUrl = settings.llmBaseUrl
        settings.llmBaseUrl = baseUrl
        settings.llmModel = model
        settings.llmProvider = LlmProviders.byBaseUrl(baseUrl)?.id ?: "custom"
        if (apiKey.isNotBlank() && settings.llmBaseUrl.isNotBlank()) {
            secrets.saveLlmApiKey(settings.llmBaseUrl, apiKey)
        }
        _state.update {
            it.copy(
                llmConfigured = llmConfig().configured,
                llmBaseUrl = settings.llmBaseUrl,
                llmModel = settings.llmModel,
                llmKeySaved = secrets.llmApiKey(settings.llmBaseUrl).isNotBlank(),
                llmProvider = settings.llmProvider,
                llmModels = if (previousBaseUrl == settings.llmBaseUrl) it.llmModels else emptyList(),
                llmModelsLive = if (previousBaseUrl == settings.llmBaseUrl) it.llmModelsLive else null,
                info = "LLM gespeichert",
            )
        }
        if (_state.value.llmModels.isEmpty()) fetchLlmModels(quiet = true)
    }

    fun setLanguage(lang: String) {
        settings.language = lang
        _state.update { it.copy(language = lang, info = "Sprache: ${if (lang == "de") "Deutsch" else "English"}") }
    }

    fun setNotificationSound(enabled: Boolean) {
        settings.notificationSound = enabled
        _state.update { it.copy(notificationSound = enabled) }
    }

    fun setNotificationVibration(enabled: Boolean) {
        settings.notificationVibration = enabled
        _state.update { it.copy(notificationVibration = enabled) }
    }

    fun saveSendLimits(gapText: String, maxText: String) {
        val problem = SendLimits.validate(gapText, maxText)
        if (problem != null) {
            _state.update { it.copy(error = "Sammelversand nicht gespeichert. $problem") }
            return
        }
        settings.sendGapSeconds = gapText.trim().toInt()
        settings.sendMaxPerRun = maxText.trim().toInt()
        _state.update {
            it.copy(
                sendGapSeconds = settings.sendGapSeconds,
                sendMaxPerRun = settings.sendMaxPerRun,
                error = null,
                info = "Sammelversand gespeichert: ${settings.sendGapSeconds} s Abstand, " +
                    "höchstens ${settings.sendMaxPerRun} pro Durchgang",
            )
        }
    }

    fun saveSmtp(
        host: String,
        port: Int,
        security: SmtpSecurity,
        user: String,
        password: String,
        fromName: String,
        fromEmail: String,
    ) {
        settings.smtpHost = host
        settings.smtpPort = port
        settings.smtpSecurity = security
        settings.smtpUser = user
        if (password.isNotBlank()) secrets.smtpPassword = password
        settings.smtpFromName = fromName
        settings.smtpFromEmail = fromEmail
        _state.update {
            it.copy(
                smtpConfigured = smtpConfig().configured,
                smtpHost = settings.smtpHost,
                smtpPort = settings.smtpPort,
                smtpSecurity = settings.smtpSecurity,
                smtpUser = settings.smtpUser,
                smtpFromName = settings.smtpFromName,
                smtpFromEmail = settings.smtpFromEmail,
                info = "SMTP gespeichert",
            )
        }
    }

    fun testSmtp() {
        if (demoActive) {
            _state.update { it.copy(info = "Demo-Modus: kein Mailversand") }
            return
        }
        val config = smtpConfig()
        if (!config.configured) {
            _state.update { it.copy(error = "SMTP ist nicht vollständig konfiguriert") }
            return
        }
        val target = settings.smtpFromEmail.ifBlank { settings.email }
        if (target.isBlank()) {
            _state.update { it.copy(error = "Keine Testadresse (Absender-E-Mail) gesetzt") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            runCatching {
                smtp.send(config, target, "OpenJobnet Test", "SMTP funktioniert.")
            }.onSuccess {
                _state.update { it.copy(busy = false, info = "Testmail an $target gesendet") }
            }.onFailure { fail(it) }
        }
    }

    fun setTheme(mode: ThemeMode) {
        settings.themeMode = mode
        _state.update { it.copy(themeMode = mode) }
    }

    fun setAccent(accent: Accent) {
        settings.accent = accent
        _state.update { it.copy(accent = accent) }
    }

    /** null = automatic: variant by job type, otherwise Standard. */
    fun setDefaultStyle(style: WritingStyle?) {
        settings.defaultStyle = style
        _state.update { it.copy(defaultStyle = style) }
    }

    private fun resolveStyle(job: JobSnapshot): WritingStyle =
        settings.defaultStyle ?: LetterTemplates.autoStyle(job)

    fun setLetterTemplate(template: LetterTemplate) {
        settings.letterTemplate = template
        _state.update { it.copy(letterTemplate = template) }
    }

    fun setLetterAccent(accent: LetterAccent) {
        settings.letterAccent = accent
        _state.update { it.copy(letterAccent = accent) }
    }

    fun setLetterFont(font: LetterFont) {
        settings.letterFont = font
        _state.update { it.copy(letterFont = font) }
    }

    /** Photo ("Bewerbungsfoto") and signature images from the local documents, if any. Call off the main thread. */
    private fun letterAssets(): LetterAssets {
        val documents = _state.value.documents
        fun image(kind: DocKind): ByteArray? = documents
            .lastOrNull { it.category == DocCategory.Other && it.kind == kind && it.mime.startsWith("image/") }
            ?.let { documentStore.bytesFor(it) }
        return LetterAssets(
            photo = LetterAssets.decode(image(DocKind.Foto)),
            signature = LetterAssets.decode(image(DocKind.Unterschrift), maxEdge = 700),
        )
    }

    /** Preview of the chosen PDF layout with the chosen text variant and demo data (the profile fills in). */
    fun previewLetterLayout() {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            runCatching {
                withContext(Dispatchers.IO) {
                    val current = settings.profile()
                    val sampleProfile = ApplicationContacts(current.copy(
                        name = current.name.ifBlank { "Max Mustermann" },
                        street = current.street.ifBlank { "Musterstraße 12" },
                        zip = current.zip.ifBlank { "32423" },
                        city = current.city.ifBlank { "Minden" },
                        phone = current.phone.ifBlank { "0571 123456" },
                        email = current.email.ifBlank { "max@example.de" },
                        profileText = current.profileText.ifBlank {
                            "Ich habe drei Jahre in einer Großküche gearbeitet und kenne Hygiene- und Zeitabläufe."
                        },
                    ), contactPrivacy).profile
                    val variant = settings.defaultStyle ?: WritingStyle.Standard
                    val sampleJob = LetterTemplates.sampleJob(variant)
                    val draft = CoverDraft(
                        id = "template-preview",
                        job = sampleJob,
                        recipient = "bewerbung@example.de",
                        subject = LetterTemplates.subject(sampleJob),
                        letterText = LetterTemplates.letter(variant, sampleProfile, sampleJob),
                    )
                    val dir = File(getApplication<Application>().cacheDir, "exports").apply { mkdirs() }
                    val file = File(dir, "template-preview.pdf")
                    file.outputStream().use {
                        DinLetter.render(
                            sampleProfile,
                            draft,
                            settings.pdfStyle(),
                            it,
                            listOf("Lebenslauf.pdf", "Zeugnis.pdf"),
                            letterAssets(),
                        )
                    }
                    file
                }
            }.onSuccess { file ->
                _state.update { it.copy(busy = false) }
                navigate(Route.TemplatePreview(file.absolutePath))
            }.onFailure { fail(it) }
        }
    }

    // ---- Internal ----

    /** Result of one letter generation. */
    private enum class GenOutcome {
        /** Nothing was generated (error, draft gone). */
        Failed,

        /** LLM text, or the template because no LLM is configured at all (chosen by the user). */
        Ok,

        /** An LLM is configured but failed: the draft holds the template text and is not sent. */
        TemplateAfterLlmFailure,
    }

    private suspend fun generateFor(
        id: String,
        style: WritingStyle,
        instruction: String,
        quiet: Boolean = false,
    ): GenOutcome {
        val draft = _state.value.drafts.firstOrNull { it.id == id } ?: return GenOutcome.Failed
        val result = runCatching {
            val contacts = applicationContacts()
            generator.generate(llmConfig(), contacts.profile, draft.job, style, contacts.text(instruction))
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            if (!quiet) _state.update { it.copy(error = error.message ?: "Erzeugung fehlgeschlagen") }
            return GenOutcome.Failed
        }
        val contacts = applicationContacts()
        mutateDraft(id) {
            it.copy(
                letterText = contacts.text(result.letter),
                mailText = contacts.text(result.mail),
                style = style.name,
                subject = it.subject.ifBlank { LetterTemplates.subject(it.job) },
                updatedAt = System.currentTimeMillis(),
                error = null,
                templateFallback = result.llmFailed,
                usedLlm = result.usedLlm,
            )
        }
        val message = if (result.llmFailed) {
            "${result.warning ?: "LLM nicht erreichbar."} Die Bewerbung wurde NICHT gesendet und liegt als " +
                "Entwurf bereit. Bitte Text prüfen oder später neu erzeugen."
        } else {
            result.warning
        }
        _state.update { value ->
            val updated = value.drafts.firstOrNull { it.id == id }
            val withEditor = if (value.editor?.draftId == id && updated != null) {
                value.copy(
                    editor = value.editor.copy(
                        subject = updated.subject,
                        recipient = updated.recipient,
                        letterText = updated.letterText,
                        mailText = updated.mailText,
                        style = style,
                        generating = false,
                        previewPath = null,
                    ),
                )
            } else {
                value
            }
            when {
                quiet -> withEditor
                result.llmFailed -> withEditor.copy(error = message)
                else -> withEditor.copy(info = message ?: withEditor.info)
            }
        }
        return if (result.llmFailed) GenOutcome.TemplateAfterLlmFailure else GenOutcome.Ok
    }

    /** Loads the Jobnet resume once when it is selected as an attachment. */
    private suspend fun ensureResume(): JsonObject? {
        _state.value.resume?.let { return it }
        val session = store.load() ?: return null
        val token = runCatching { usableToken(session) }.getOrNull() ?: return null
        val resume = runCatching { client.editor(token, _state.value.language) }.getOrNull() ?: return null
        _state.update { it.copy(resume = resume) }
        return resume
    }

    /** Ids whose mail is going out right now. Main thread only. A second send of the same id is refused. */
    private val sendingIds = mutableSetOf<String>()

    private suspend fun doSend(id: String, quiet: Boolean, allowTemplateText: Boolean = true): Boolean {
        if (!sendingIds.add(id)) return false
        try {
            return doSendOnce(id, quiet, allowTemplateText)
        } finally {
            sendingIds.remove(id)
        }
    }

    private suspend fun doSendOnce(id: String, quiet: Boolean, allowTemplateText: Boolean): Boolean {
        var draft = _state.value.drafts.firstOrNull { it.id == id }
            ?: return false
        // A sent application is read-only. Never send it a second time.
        if (draft.isSent || draft.postal.enabled || draft.postal.locked) return false
        if (draft.templateFallback && !allowTemplateText) {
            if (!quiet) {
                _state.update {
                    it.copy(error = "Der Text ist eine Vorlage nach einem LLM-Ausfall. Nicht gesendet, bitte prüfen.")
                }
            }
            return false
        }
        if (demoActive) {
            _state.update { it.copy(info = "Demo-Modus: kein Mailversand, Entwurf bleibt offen") }
            return false
        }
        if (settings.profile().name.isBlank()) {
            markFailed(id, "Profilname fehlt")
            _state.update { it.copy(error = "Profilname fehlt (Einstellungen)") }
            return false
        }
        if (draft.letterText.isBlank()) {
            val outcome = generateFor(
                id,
                WritingStyle.parse(draft.style),
                "",
                quiet = quiet,
            )
            if (outcome == GenOutcome.Failed) return false
            draft = _state.value.drafts.firstOrNull { it.id == id } ?: return false
            if (draft.postal.enabled || draft.postal.locked) return false
            // Generated just now and the LLM failed: keep it as a draft, send nothing.
            if (draft.templateFallback && !allowTemplateText) return false
        }
        if (draft.recipient.isBlank() || !draft.recipient.contains('@')) {
            _state.update { it.copy(error = "Kein gültiger Empfänger") }
            markFailed(id, "Kein gültiger Empfänger")
            return false
        }
        val config = smtpConfig()
        if (!config.configured) {
            markFailed(id, "SMTP ist nicht konfiguriert")
            _state.update { it.copy(error = "SMTP ist nicht konfiguriert (Einstellungen)") }
            return false
        }
        val contacts = applicationContacts()
        val profile = contacts.profile
        draft = contacts.draft(draft)
        // Once the mail is on its way, a cancel must not stop before the draft is marked.
        // Otherwise a sent mail would stay "open" and could go out a second time.
        return withContext(NonCancellable) { runCatching {
            val selected = draft.attachmentIds.distinct()
            val documentsById = _state.value.documents.associateBy { it.id }
            val ordered = selected.sortedBy { attachmentId ->
                when {
                    attachmentId == JOBNET_CV_ID -> 0
                    documentsById[attachmentId]?.category == DocCategory.OwnCv -> 1
                    else -> 2
                }
            }
            val extras = mutableListOf<Triple<String, String, ByteArray>>()
            ordered.forEach { attachmentId ->
                if (attachmentId == JOBNET_CV_ID) {
                    extras += Triple(
                        "Lebenslauf.pdf",
                        "application/pdf",
                        ExportService.resumePdfBytes(profile, contacts.resume(ensureResume())),
                    )
                } else {
                    val document = documentsById[attachmentId] ?: return@forEach
                    val bytes = documentStore.bytesFor(document) ?: return@forEach
                    extras += Triple(document.name, document.mime, bytes)
                }
            }
            val letterPdf = ExportService.pdfBytes(
                profile,
                draft,
                settings.pdfStyle(),
                extras.map { it.first },
                letterAssets(),
            )
            val attachments = mutableListOf(
                MailAttachment(ExportService.fileName(draft, "pdf"), "application/pdf", letterPdf),
            )
            extras.forEach { attachments += MailAttachment(it.first, it.second, it.third) }
            check(contacts.privacy == contactPrivacy) { "Kontaktdaten geändert. Bitte Versand erneut prüfen." }
            smtp.send(
                config,
                draft.recipient,
                draft.subject.ifBlank { "Bewerbung als ${draft.job.title}" },
                draft.mailText.ifBlank { draft.letterText },
                attachments,
            )
        }.fold(
            onSuccess = {
                mutateDraft(id) {
                    it.copy(subject = draft.subject, letterText = draft.letterText, mailText = draft.mailText,
                        status = DraftStatus.Sent, sentAt = System.currentTimeMillis(), error = null)
                }
                if (!quiet) _state.update { it.copy(info = "Bewerbung gesendet") }
                true
            },
            onFailure = { error ->
                val message = error.message ?: "Versand fehlgeschlagen"
                markFailed(id, message)
                if (!quiet) _state.update { it.copy(error = message) }
                false
            },
        ) }
    }

    private suspend fun markFailed(id: String, message: String) {
        mutateDraft(id) { it.copy(status = DraftStatus.Failed, error = message) }
    }

    private suspend fun addDraft(draft: CoverDraft) {
        draftMutex.withLock {
            val next = _state.value.drafts + draft
            _state.update { it.copy(drafts = next) }
            draftStore.save(next)
        }
    }

    private suspend fun removeDraft(id: String) {
        draftMutex.withLock {
            val next = _state.value.drafts.filterNot { it.id == id }
            _state.update { it.copy(drafts = next) }
            draftStore.save(next)
        }
    }

    private suspend fun mutateDraft(id: String, transform: (CoverDraft) -> CoverDraft) {
        draftMutex.withLock {
            val next = _state.value.drafts.map { if (it.id == id) transform(it) else it }
            _state.update { it.copy(drafts = next) }
            draftStore.save(next)
        }
    }

    private fun llmConfig(): LlmConfig {
        val baseUrl = settings.llmBaseUrl
        return LlmConfig(
            baseUrl = baseUrl,
            model = settings.llmModel,
            apiKey = secrets.llmApiKey(baseUrl),
            enabled = settings.llmEnabled,
        )
    }

    private fun smtpConfig(): SmtpConfig = SmtpConfig(
        host = settings.smtpHost,
        port = settings.smtpPort,
        security = settings.smtpSecurity,
        user = settings.smtpUser,
        password = secrets.smtpPassword,
        fromName = settings.smtpFromName,
        fromEmail = settings.smtpFromEmail,
    )

    /** Reload after a successful write. Any failure keeps the old data instead of retrying the write. */
    private suspend fun <T> reloadQuietly(block: suspend () -> T): T? = try {
        block()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Exception) {
        null
    }

    /** Rows without a server id (negative) must never reach a write endpoint. */
    private fun requireServerId(id: Int): Boolean {
        if (id > 0) return true
        _state.update { it.copy(error = "Eintrag ohne Jobnet-Id, Aktion nicht möglich") }
        return false
    }

    private fun fail(error: Throwable) {
        _state.update {
            it.copy(busy = false, error = error.message ?: "Anfrage fehlgeschlagen")
        }
    }

    private fun withSession(block: suspend (String) -> Unit) {
        viewModelScope.launch {
            if (demoActive) {
                _state.update { it.copy(busy = false, info = "Demo-Modus: keine Jobnet-Verbindung") }
                return@launch
            }
            _state.update { it.copy(busy = true, error = null) }
            val session = store.load()
            if (session == null) {
                _state.update {
                    if (demoMode) {
                        it.copy(busy = false, info = "Demo-Modus: keine Jobnet-Verbindung")
                    } else {
                        it.copy(busy = false, auth = AuthState.SignedOut)
                    }
                }
                return@launch
            }
            try {
                var token = usableToken(session)
                if (token == null) {
                    expire()
                    return@launch
                }
                try {
                    block(token)
                } catch (error: JobnetException) {
                    if (error.status != 401) throw error
                    val refresh = store.load()?.refreshToken ?: session.refreshToken
                    when (val refreshed = refreshToken(refresh)) {
                        is RefreshResult.Ok -> block(refreshed.token)
                        is RefreshResult.Rejected -> {
                            expire()
                            return@launch
                        }
                        is RefreshResult.Unavailable -> throw JobnetException("Keine Verbindung. Die Anmeldung bleibt gespeichert.")
                    }
                }
                _state.update { it.copy(busy = false) }
            } catch (error: JobnetException) {
                _state.update {
                    it.copy(
                        busy = false,
                        error = error.message ?: "Anfrage fehlgeschlagen",
                    )
                }
            } catch (cancel: CancellationException) {
                // Leaving the screen or clearing the ViewModel is not an error to show.
                _state.update { it.copy(busy = false) }
                throw cancel
            } catch (error: Exception) {
                _state.update { it.copy(busy = false, error = error.message ?: "Anfrage fehlgeschlagen") }
            }
        }
    }

    private suspend fun restoreSession(session: Session) {
        if (!session.isExpired()) {
            loadJobs()
            return
        }
        when (refreshToken(session.refreshToken)) {
            is RefreshResult.Ok -> loadJobs()
            is RefreshResult.Rejected -> expire()
            is RefreshResult.Unavailable -> _state.update {
                it.copy(busy = false, auth = AuthState.SignedIn, info = "Offline. Die Anmeldung bleibt gespeichert.")
            }
        }
    }

    /** Null only when the server rejected the refresh token. Network errors keep the old access token. */
    private suspend fun usableToken(session: Session): String? {
        if (!session.isExpired()) return session.accessToken
        return when (val refreshed = refreshToken(session.refreshToken)) {
            is RefreshResult.Ok -> refreshed.token
            is RefreshResult.Rejected -> null
            is RefreshResult.Unavailable -> session.accessToken
        }
    }

    private suspend fun refreshToken(refresh: String): RefreshResult = refreshMutex.withLock {
        // Concurrent loads can reach the refresh at once. If another call already
        // rotated the tokens, reuse its result instead of spending the old token.
        val stored = store.load() ?: return@withLock RefreshResult.Rejected
        if (stored.refreshToken != refresh) return@withLock RefreshResult.Ok(stored.accessToken)
        try {
            val refreshed = client.refresh(refresh)
            val access = refreshed.accessToken
            if (access.isNullOrBlank()) return@withLock RefreshResult.Rejected
            store.updateFromRefresh(access, refreshed.refreshToken ?: refresh, refreshed.expiresIn ?: 0L)
            _state.update { it.copy(auth = AuthState.SignedIn) }
            RefreshResult.Ok(access)
        } catch (error: JobnetException) {
            refreshOutcome(error.status)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            RefreshResult.Unavailable
        }
    }

    /**
     * A client error means the refresh token is dead (400, 401, 403, 404, 422 …).
     * Before, only 401/403 counted, so a 400 kept a dead session forever and every
     * screen failed with "Keine Verbindung". Timeouts, rate limits and 5xx stay retryable.
     */
    private fun refreshOutcome(status: Int?): RefreshResult = when {
        status == null -> RefreshResult.Unavailable
        status == 408 || status == 429 -> RefreshResult.Unavailable
        status in 400..499 -> RefreshResult.Rejected
        else -> RefreshResult.Unavailable
    }

    private fun expire() {
        searchDetail?.cancel()
        jobSearch.reset()
        jobsRevision++
        batchJob?.cancel()
        closeChat()
        jobAdToken = null
        store.clear()
        _state.update { sessionState(AuthState.Expired) }
    }
}
