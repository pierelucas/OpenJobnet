package de.pierelucas.openjobnet

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.pierelucas.openjobnet.api.FilterOption
import de.pierelucas.openjobnet.api.formatNoteText
import de.pierelucas.openjobnet.api.JobFilters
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
import de.pierelucas.openjobnet.letter.LlmCatalog
import de.pierelucas.openjobnet.letter.LlmConfig
import de.pierelucas.openjobnet.letter.LlmProviders
import de.pierelucas.openjobnet.letter.ResumePdf
import de.pierelucas.openjobnet.local.CoverDraft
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
import de.pierelucas.openjobnet.mail.MailAttachment
import de.pierelucas.openjobnet.mail.SmtpConfig
import de.pierelucas.openjobnet.mail.SmtpSender
import de.pierelucas.openjobnet.session.Accent
import de.pierelucas.openjobnet.session.ApplicantProfile
import de.pierelucas.openjobnet.session.LetterTemplate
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
    data object Questionnaire : Route
    data object Privacy : Route
    data object Settings : Route
}

data class EditorState(
    val draftId: String,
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

data class BatchState(
    val total: Int,
    val done: Int = 0,
    val sent: Int = 0,
    val failed: Int = 0,
    val skipped: Int = 0,
    val send: Boolean = false,
    val running: Boolean = true,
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
    val profile: ApplicantProfile = ApplicantProfile("", "", "", "", "", "", ""),
    val defaultAttachmentIds: List<String> = emptyList(),
    val llmConfigured: Boolean = false,
    val smtpConfigured: Boolean = false,
    val llmBaseUrl: String = "",
    val llmModel: String = "",
    val llmProvider: String = "openai",
    val llmModels: List<String> = emptyList(),
    val llmModelsLive: Boolean? = null,
    val llmModelsLoading: Boolean = false,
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
    val visibleJobs: List<JobModel>
        get() = if (jobQuery.isBlank()) jobs else jobs.filter { job ->
            listOfNotNull(job.position, job.companyName, job.location, job.workType)
                .any { it.contains(jobQuery, ignoreCase = true) }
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
    private val demoMode = BuildConfig.DEBUG && File(application.filesDir, "demo.flag").exists()

    private val _state = MutableStateFlow(
        UiState(
            demo = demoMode,
            themeMode = settings.themeMode,
            accent = settings.accent,
            letterTemplate = settings.letterTemplate,
            profile = settings.profile(),
            defaultAttachmentIds = settings.defaultAttachmentIds,
            llmConfigured = llmConfig().configured,
            smtpConfigured = smtpConfig().configured,
            llmBaseUrl = settings.llmBaseUrl,
            llmModel = settings.llmModel,
            llmProvider = settings.llmProvider,
            language = settings.language,
            notificationSound = settings.notificationSound,
            notificationVibration = settings.notificationVibration,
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
                _state.update {
                    it.copy(
                        auth = AuthState.SignedIn,
                        jobs = DemoData.jobs(),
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
        _state.update { it.copy(route = route, backStack = emptyList()) }
        loadTab(route)
    }

    fun navigate(route: Route) {
        if (route == _state.value.route) return
        when (route) {
            is Route.DraftDetail -> openDraft(route.id)
            is Route.Preview -> {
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
                if (!demoMode && _state.value.account == null) loadAccount()
            }
            Route.Settings -> push(route)
            Route.Resume -> {
                push(route)
                loadResume()
            }
            Route.Questionnaire -> {
                push(route)
                loadQuestionnaire()
            }
            Route.Privacy -> {
                push(route)
                loadPrivacy()
                if (!demoMode && _state.value.account == null) loadAccount()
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
            Route.Jobs -> if (!demoMode && _state.value.jobs.isEmpty()) loadJobs()
            Route.Applications -> if (!demoMode && _state.value.jobs.isEmpty()) loadJobs()
            Route.More -> if (!demoMode && _state.value.counts == null) loadCounts()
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
        profile = settings.profile(),
        defaultAttachmentIds = settings.defaultAttachmentIds,
        llmConfigured = llmConfig().configured,
        smtpConfigured = smtpConfig().configured,
        llmBaseUrl = settings.llmBaseUrl,
        llmModel = settings.llmModel,
        llmProvider = settings.llmProvider,
        language = settings.language,
        notificationSound = settings.notificationSound,
        notificationVibration = settings.notificationVibration,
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
        if (demoMode && store.load() == null) return
        withSession { token ->
            val page = client.jobsPage(
                token,
                type = 0,
                filters = _state.value.jobFilterSelection,
            )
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
        val offset = _state.value.jobsNextOffset ?: return
        if (demoMode && store.load() == null) return
        withSession { token ->
            val page = client.jobsPage(
                token,
                type = 0,
                offset = offset,
                filters = _state.value.jobFilterSelection,
            )
            _state.update { current ->
                val merged = (current.jobs + page.jobs).distinctBy { it.id }
                current.copy(
                    jobs = merged,
                    jobFilters = page.filters ?: current.jobFilters,
                    jobsTotal = page.count,
                    jobsNextOffset = page.nextOffset,
                )
            }
        }
    }

    fun applyJobFilters(filters: Map<String, String>) {
        _state.update { it.copy(jobFilterSelection = filters) }
        loadJobs()
    }

    fun clearJobFilters() {
        _state.update { it.copy(jobFilterSelection = emptyMap()) }
        loadJobs()
    }

    fun openJob(job: JobModel) = navigate(Route.JobDetail(job))

    fun addToNotepad(job: JobModel) {
        if (demoMode && store.load() == null) {
            _state.update { it.copy(info = "Demo: Stelle würde im Notizblock landen") }
            return
        }
        withSession { token ->
            client.addJobToNotepad(token, job.id)
            _state.update { current ->
                current.copy(
                    jobs = current.jobs.map { if (it.id == job.id) it.copy(inNotepad = true) else it },
                    route = (current.route as? Route.JobDetail)?.let {
                        Route.JobDetail(it.job.copy(inNotepad = true))
                    } ?: current.route,
                    info = "Im Notizblock gespeichert",
                )
            }
        }
    }

    fun loadCounts() {
        if (demoMode && store.load() == null) return
        withSession { token ->
            val counts = client.counts(token)
            _state.update { it.copy(counts = counts) }
        }
    }

    /**
     * Opens a job ad only after the session is usable, and only adds the bearer for
     * Jobnet hosts. Sending it to a third-party ad host would leak the access token.
     */
    fun openJobAd(url: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            val session = store.load()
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
        val token = jobAdToken ?: store.load()?.accessToken ?: return emptyMap()
        return mapOf("Authorization" to "Bearer $token")
    }

    fun markSeen(job: JobModel) {
        if (demoMode && store.load() == null) {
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
        _state.update { current ->
            current.copy(
                jobs = current.jobs.map { if (it.id == job.id) it.copy(seen = true) else it },
                route = if (current.route is Route.JobDetail) {
                    Route.JobDetail(job.copy(seen = true))
                } else {
                    current.route
                },
            )
        }
    }

    fun openNotedJob(jobId: Int) {
        val job = _state.value.jobs.firstOrNull { it.id == jobId }
        if (job == null) {
            _state.update { it.copy(info = "Stelle ist in der geladenen Liste nicht vorhanden") }
            if (!demoMode && _state.value.jobs.isEmpty()) loadJobs()
            return
        }
        navigate(Route.JobDetail(job))
    }

    fun loadNotepad() {
        if (demoMode && store.load() == null) return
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

    fun archiveNotepad(id: Int) = withSession { token ->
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
        if (demoMode && store.load() == null) return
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
            val messages = client.messages(token, _state.value.messageType)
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

    // ---- Resume editor ----

    fun loadResume() {
        if (demoMode && store.load() == null) {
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
            val resume = client.editor(token, _state.value.language)
            _state.update { it.copy(resume = resume, info = info) }
        }
    }

    // ---- Questionnaire ----

    fun loadQuestionnaire() {
        if (demoMode && store.load() == null) {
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
            val pollAfter = client.questionnaire(token, _state.value.language)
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
            val messages = client.messages(token, 2)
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
        if (demoMode && store.load() == null) {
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
                val contact = _state.value.chatContacts.firstOrNull { it.id == thread?.id }
                navigate(Route.Call(event.url, contact?.title.orEmpty(), contact?.photo.orEmpty()))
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
        closeChat()
        super.onCleared()
    }

    // ---- Privacy, password, account ----

    fun loadPrivacy() {
        if (_state.value.privacyText != null) return
        if (demoMode && store.load() == null) {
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

    fun selectLlmProvider(providerId: String) {
        val provider = LlmProviders.byId(providerId) ?: return
        settings.llmProvider = provider.id
        if (provider.baseUrl.isNotBlank()) settings.llmBaseUrl = provider.baseUrl
        _state.update {
            it.copy(
                llmProvider = provider.id,
                llmBaseUrl = settings.llmBaseUrl,
                llmModels = provider.suggestedModels,
                llmModelsLive = false,
                llmConfigured = llmConfig().configured,
            )
        }
        fetchLlmModels(quiet = true)
    }

    fun fetchLlmModels(quiet: Boolean = false) {
        if (_state.value.llmModelsLoading) return
        val baseUrl = _state.value.llmBaseUrl.trim()
        if (baseUrl.isBlank()) {
            _state.update { it.copy(error = "Zuerst eine Base-URL eintragen") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(llmModelsLoading = true) }
            val key = secrets.llmApiKey
            runCatching { withContext(Dispatchers.IO) { llmCatalog.models(baseUrl, key) } }
                .onSuccess { result ->
                    _state.update {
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
                    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Datei nicht lesbar")
                    check(bytes.size <= DocumentStore.MAX_BYTES) { "Datei ist größer als 15 MB" }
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
            title = job.position.orEmpty(),
            company = job.companyName.orEmpty(),
            location = job.location.orEmpty(),
            link = (job.originalUrl ?: job.jobLink).orEmpty(),
            description = JobText.description(job.raw),
        ),
        recipient = if (kind == DraftKind.Application) EmailFinder.best(job.raw).orEmpty() else "",
        subject = if (kind == DraftKind.Application) {
            "Bewerbung als ${job.position ?: "Mitarbeiter"}"
        } else {
            "Anschreiben"
        },
        attachmentIds = settings.defaultAttachmentIds,
    )

    fun startFromJob(job: JobModel, kind: DraftKind, sendNow: Boolean) {
        if (_state.value.busy) return
        val draft = newDraft(job, kind)
        viewModelScope.launch {
            addDraft(draft)
            openDraft(draft.id)
            _state.update { it.copy(busy = true, error = null) }
            generateFor(draft.id, WritingStyle.Standard, "")
            _state.update { it.copy(busy = false) }
            if (sendNow && kind == DraftKind.Application) {
                val current = _state.value.drafts.firstOrNull { it.id == draft.id }
                if (current?.recipient.isNullOrBlank()) {
                    _state.update {
                        it.copy(info = "Kein Empfänger in den Jobnet-Daten. Bitte eintragen und senden.")
                    }
                } else {
                    sendDraft(draft.id)
                }
            }
        }
    }

    fun openDraft(id: String) {
        val draft = _state.value.drafts.firstOrNull { it.id == id } ?: return
        _state.update {
            it.copy(
                backStack = it.backStack + it.route,
                route = Route.DraftDetail(id),
                editor = EditorState(
                    draftId = id,
                    recipient = draft.recipient,
                    subject = draft.subject,
                    letterText = draft.letterText,
                    mailText = draft.mailText,
                    style = runCatching { WritingStyle.valueOf(draft.style) }
                        .getOrDefault(WritingStyle.Standard),
                    attachmentIds = draft.attachmentIds,
                ),
            )
        }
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
            it.copy(
                recipient = editor.recipient.trim(),
                subject = editor.subject.trim(),
                letterText = editor.letterText,
                mailText = editor.mailText,
                style = editor.style.name,
                attachmentIds = editor.attachmentIds,
                updatedAt = System.currentTimeMillis(),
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
            val ok = generateFor(editor.draftId, editor.style, editor.instruction)
            _state.update { it.copy(busy = false) }
            if (ok && sendAfter) sendDraft(editor.draftId)
        }
    }

    fun sendDraft(id: String) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            _state.value.editor?.takeIf { it.draftId == id }?.let { persistEditor(it) }
            val ok = doSend(id, quiet = false)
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

    fun applyToAll(sendNow: Boolean) {
        if (_state.value.busy || batchJob?.isActive == true) return
        val existing = _state.value.drafts
            .filter { it.kind == DraftKind.Application }
            .map { it.job.id }
            .toSet()
        val sent = _state.value.applications
            .filter { it.isSent }
            .map { it.job.id }
            .toSet()
        val all = _state.value.jobs
        val candidates = all.filter { it.id !in existing && it.id !in sent }
            .filter { EmailFinder.best(it.raw) != null }
        val skipped = all.size - candidates.size
        if (candidates.isEmpty()) {
            _state.update {
                it.copy(info = "Keine neuen Jobs mit hinterlegter E-Mail-Adresse.")
            }
            return
        }
        _state.update {
            it.copy(
                batch = BatchState(total = candidates.size, skipped = skipped, send = sendNow),
                error = null,
                info = null,
            )
        }
        batchJob = viewModelScope.launch {
            var done = 0
            var sent = 0
            var failed = 0
            var skip = skipped
            try {
                for (job in candidates) {
                    currentCoroutineContext().ensureActive()
                    val draft = newDraft(job, DraftKind.Application)
                    addDraft(draft)
                    val generated = generateFor(draft.id, WritingStyle.Standard, "")
                    if (generated && sendNow) {
                        if (doSend(draft.id, quiet = true)) sent++ else failed++
                    }
                    done++
                    _state.update {
                        it.copy(batch = it.batch?.copy(done = done, sent = sent, failed = failed, skipped = skip))
                    }
                }
                val tail = if (sendNow) ", $sent gesendet, $failed Fehler" else ""
                _state.update {
                    it.copy(
                        batch = it.batch?.copy(running = false),
                        info = "$done Bewerbungen erstellt$tail, $skip übersprungen",
                    )
                }
            } catch (cancel: CancellationException) {
                _state.update {
                    it.copy(batch = it.batch?.copy(running = false), info = "Abgebrochen nach $done von ${candidates.size}")
                }
                throw cancel
            } finally {
                batchJob = null
            }
        }
    }

    fun cancelBatch() {
        batchJob?.cancel()
        _state.update { it.copy(batch = it.batch?.copy(running = false)) }
    }

    fun clearBatch() {
        if (_state.value.batch?.running == true) return
        _state.update { it.copy(batch = null) }
    }

    // ---- Export ----

    fun export(ids: Set<String>, uri: Uri, zip: Boolean) {
        val drafts = _state.value.drafts.filter { it.id in ids }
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
                                    settings.profile(),
                                    drafts.first(),
                                    settings.letterTemplate,
                                    attachmentNames(drafts.first().attachmentIds),
                                ),
                            )
                        } else {
                            ExportService.writeZip(out, drafts, settings.profile(), settings.letterTemplate)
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
                    file.outputStream().use { ResumePdf.render(settings.profile(), resume, it) }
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
            val attachmentNames = attachmentNames(draft.attachmentIds)
            runCatching {
                withContext(Dispatchers.IO) {
                    val dir = File(getApplication<Application>().cacheDir, "exports").apply { mkdirs() }
                    val file = File(dir, "preview-${draft.id}.pdf")
                    file.outputStream().use {
                        DinLetter.render(
                            settings.profile(),
                            draft,
                            settings.letterTemplate,
                            it,
                            attachmentNames,
                        )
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

    fun saveProfile(name: String, street: String, zip: String, city: String, phone: String, email: String, profileText: String) {
        settings.fullName = name
        settings.street = street
        settings.zip = zip
        settings.city = city
        settings.phone = phone
        settings.email = email
        settings.profileText = profileText
        _state.update { it.copy(profile = settings.profile(), info = "Profil gespeichert") }
    }

    fun saveLlm(baseUrl: String, model: String, apiKey: String) {
        settings.llmBaseUrl = baseUrl
        settings.llmModel = model
        settings.llmProvider = LlmProviders.byBaseUrl(baseUrl)?.id ?: "custom"
        if (apiKey.isNotBlank()) secrets.llmApiKey = apiKey
        _state.update {
            it.copy(
                llmConfigured = llmConfig().configured,
                llmBaseUrl = settings.llmBaseUrl,
                llmModel = settings.llmModel,
                llmProvider = settings.llmProvider,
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

    fun setLetterTemplate(template: LetterTemplate) {
        settings.letterTemplate = template
        _state.update { it.copy(letterTemplate = template) }
    }

    fun previewTemplate(template: LetterTemplate) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            runCatching {
                withContext(Dispatchers.IO) {
                    val current = settings.profile()
                    val sampleProfile = current.copy(
                        name = current.name.ifBlank { "Max Mustermann" },
                        street = current.street.ifBlank { "Musterstraße 12" },
                        zip = current.zip.ifBlank { "32423" },
                        city = current.city.ifBlank { "Minden" },
                        phone = current.phone.ifBlank { "0571 123456" },
                        email = current.email.ifBlank { "max@example.de" },
                    )
                    val draft = CoverDraft(
                        id = "template-preview",
                        job = JobSnapshot(
                            id = 0,
                            title = "Küchenhilfe",
                            company = "Muster GmbH\nPersonalabteilung\n32423 Minden",
                        ),
                        recipient = "bewerbung@example.de",
                        subject = "Bewerbung als Küchenhilfe",
                        letterText = "Sehr geehrte Damen und Herren,\n\n" +
                            "mit großem Interesse habe ich Ihre Ausschreibung als Küchenhilfe gelesen. " +
                            "Meine Erfahrung in der Küche und meine sorgfältige Arbeitsweise passen gut zu Ihrer Stelle.\n\n" +
                            "Für Rückfragen stehe ich Ihnen gerne zur Verfügung.\n\n" +
                            "Mit freundlichen Grüßen",
                    )
                    val dir = File(getApplication<Application>().cacheDir, "exports").apply { mkdirs() }
                    val file = File(dir, "template-${template.name}.pdf")
                    file.outputStream().use {
                        DinLetter.render(
                            sampleProfile,
                            draft,
                            template,
                            it,
                            listOf("Lebenslauf.pdf", "Zeugnis.pdf"),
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

    private suspend fun generateFor(id: String, style: WritingStyle, instruction: String): Boolean {
        val draft = _state.value.drafts.firstOrNull { it.id == id } ?: return false
        val result = runCatching {
            generator.generate(llmConfig(), settings.profile(), draft.job, style, instruction)
        }.getOrElse { error ->
            _state.update { it.copy(error = error.message ?: "Erzeugung fehlgeschlagen") }
            return false
        }
        mutateDraft(id) {
            it.copy(
                letterText = result.letter,
                mailText = result.mail,
                style = style.name,
                subject = it.subject.ifBlank { "Bewerbung als ${it.job.title}" },
                updatedAt = System.currentTimeMillis(),
                error = null,
            )
        }
        _state.update { value ->
            val updated = value.drafts.firstOrNull { it.id == id }
            if (value.editor?.draftId == id && updated != null) {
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
                    info = result.warning ?: value.info,
                )
            } else {
                value.copy(info = result.warning ?: value.info)
            }
        }
        return true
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

    private suspend fun doSend(id: String, quiet: Boolean): Boolean {
        var draft = _state.value.drafts.firstOrNull { it.id == id }
            ?: return false
        val profile = settings.profile()
        if (profile.name.isBlank()) {
            markFailed(id, "Profilname fehlt")
            _state.update { it.copy(error = "Profilname fehlt (Einstellungen)") }
            return false
        }
        if (draft.letterText.isBlank()) {
            if (!generateFor(id, runCatching { WritingStyle.valueOf(draft.style) }
                    .getOrDefault(WritingStyle.Standard), "")
            ) return false
            draft = _state.value.drafts.firstOrNull { it.id == id } ?: return false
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
        return runCatching {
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
                        ExportService.resumePdfBytes(profile, ensureResume()),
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
                settings.letterTemplate,
                extras.map { it.first },
            )
            val attachments = mutableListOf(
                MailAttachment(ExportService.fileName(draft, "pdf"), "application/pdf", letterPdf),
            )
            extras.forEach { attachments += MailAttachment(it.first, it.second, it.third) }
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
                    it.copy(status = DraftStatus.Sent, sentAt = System.currentTimeMillis(), error = null)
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
        )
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

    private fun llmConfig(): LlmConfig = LlmConfig(
        baseUrl = settings.llmBaseUrl,
        model = settings.llmModel,
        apiKey = secrets.llmApiKey,
    )

    private fun smtpConfig(): SmtpConfig = SmtpConfig(
        host = settings.smtpHost,
        port = settings.smtpPort,
        security = settings.smtpSecurity,
        user = settings.smtpUser,
        password = secrets.smtpPassword,
        fromName = settings.smtpFromName,
        fromEmail = settings.smtpFromEmail,
    )

    private fun fail(error: Throwable) {
        _state.update {
            it.copy(busy = false, error = error.message ?: "Anfrage fehlgeschlagen")
        }
    }

    private fun withSession(block: suspend (String) -> Unit) {
        viewModelScope.launch {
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
            if (error.status == 401 || error.status == 403) RefreshResult.Rejected else RefreshResult.Unavailable
        } catch (error: Exception) {
            RefreshResult.Unavailable
        }
    }

    private fun expire() {
        closeChat()
        jobAdToken = null
        store.clear()
        _state.update { sessionState(AuthState.Expired) }
    }
}
