package de.pierelucas.openjobnet.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.WorkOutline
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import de.pierelucas.openjobnet.api.JobSource
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import de.pierelucas.openjobnet.AppViewModel
import de.pierelucas.openjobnet.BatchMode
import de.pierelucas.openjobnet.BatchState
import de.pierelucas.openjobnet.AuthState
import de.pierelucas.openjobnet.Route
import de.pierelucas.openjobnet.local.DocCategory
import de.pierelucas.openjobnet.local.DocKind
import de.pierelucas.openjobnet.local.DraftKind
import de.pierelucas.openjobnet.local.JOBNET_CV_ID
import de.pierelucas.openjobnet.ui.theme.OpenJobnetTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(vm: AppViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val search by vm.searchResults.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    // A batch send only runs while the app is open, so the screen stays on meanwhile.
    val view = androidx.compose.ui.platform.LocalView.current
    val batchSending = state.batch?.running == true
    androidx.compose.runtime.DisposableEffect(batchSending) {
        view.keepScreenOn = batchSending
        onDispose { view.keepScreenOn = false }
    }

    LaunchedEffect(state.auth, state.route, state.error, state.info) {
        if (state.auth != AuthState.SignedIn) return@LaunchedEffect
        val message = state.error.takeUnless { state.route == Route.Jobs || state.route is Route.JobDetail || state.route == Route.ProfessionProfile }
            ?: state.info ?: return@LaunchedEffect
        snackbar.showSnackbar(message)
        vm.dismissMessage()
    }

    OpenJobnetTheme(themeMode = state.themeMode, accent = state.accent) {
        if (state.auth != AuthState.SignedIn) {
            LoginScreen(
                busy = state.busy,
                error = state.error,
                info = state.info,
                expired = state.auth == AuthState.Expired,
                onLogin = vm::login,
                onRecover = vm::recoverPassword,
                onDismiss = vm::dismissMessage,
            )
            return@OpenJobnetTheme
        }

        val jobsListState = rememberLazyListState()
        val searchListState = rememberLazyListState()
        var applicationTab by rememberSaveable { androidx.compose.runtime.mutableStateOf(ApplicationTab.Email) }
        var jobsTab by rememberSaveable { mutableIntStateOf(0) }
        LaunchedEffect(jobsTab, state.route) {
            if (jobsTab == 1 && state.route == Route.Jobs) vm.startJobSearch()
        }
        val route = state.route
        val topLevel = route == Route.Jobs || route == Route.Applications ||
            route == Route.Notepad || route == Route.Messages || route == Route.More
        val showBottomBar = topLevel
        val showBack = !topLevel
        val handlesBack = route != Route.Jobs
        val applied = state.applications.filter { it.isSent }.groupBy { it.job.source }
        val appliedIds = applied[JobSource.Jobagent].orEmpty().map { it.job.id }.toSet()

        BackHandler(enabled = handlesBack) { vm.back() }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                    navigationIcon = {
                        if (showBack) {
                            IconButton(onClick = vm::back) {
                                Icon(Icons.Default.ArrowBack, contentDescription = "Zurück")
                            }
                        }
                    },
                    title = {
                        Text(
                            if (route == Route.Settings) SettingsPages.title(state.settingsPage) else routeTitle(route),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    actions = {
                        if (route != Route.Settings) {
                            IconButton(onClick = { vm.navigate(Route.Settings) }) {
                                Icon(Icons.Default.Settings, contentDescription = "Einstellungen")
                            }
                        }
                    },
                )
            },
            bottomBar = {
                if (showBottomBar) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        NavigationBarItem(
                            selected = route == Route.Jobs,
                            onClick = { vm.selectTab(Route.Jobs) },
                            icon = { Icon(Icons.Default.WorkOutline, contentDescription = null) },
                            label = { BottomTabLabel("Jobs") },
                        )
                        NavigationBarItem(
                            selected = route == Route.Applications,
                            onClick = { vm.selectTab(Route.Applications) },
                            icon = { Icon(Icons.Default.Send, contentDescription = null) },
                            label = { BottomTabLabel("Bewerbungen") },
                        )
                        NavigationBarItem(
                            selected = route == Route.Notepad,
                            onClick = { vm.selectTab(Route.Notepad) },
                            icon = { Icon(Icons.Default.Edit, contentDescription = null) },
                            label = { BottomTabLabel("Notizen") },
                        )
                        NavigationBarItem(
                            selected = route == Route.Messages,
                            onClick = { vm.selectTab(Route.Messages) },
                            icon = {
                                val unread = state.counts?.messagesUnread ?: 0
                                BadgedBox(badge = {
                                    if (unread > 0) Badge { Text(if (unread > 99) "99+" else unread.toString()) }
                                }) { Icon(Icons.Default.Email, contentDescription = null) }
                            },
                            label = { BottomTabLabel("Postfach") },
                        )
                        NavigationBarItem(
                            selected = route == Route.More,
                            onClick = { vm.selectTab(Route.More) },
                            icon = { Icon(Icons.Default.MoreHoriz, contentDescription = null) },
                            label = { BottomTabLabel("Mehr") },
                        )
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding(),
            ) {
                if (state.demo) {
                    Text(
                        "Demo",
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                state.batch?.let { batch ->
                    BatchBanner(
                        batch = batch,
                        onCancel = vm::cancelBatch,
                        onClose = vm::clearBatch,
                    )
                }
                if (state.busy || (route == Route.Jobs && jobsTab == 1 && search.busy)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Column(Modifier.weight(1f)) {
                    when (route) {
                        Route.Jobs -> {
                            PrimaryTabRow(selectedTabIndex = jobsTab) {
                                Tab(selected = jobsTab == 0, onClick = { jobsTab = 0 }, text = { Text("Für mich") })
                                Tab(selected = jobsTab == 1, onClick = { jobsTab = 1 }, text = { Text("Jobsuche") })
                            }
                            androidx.compose.runtime.key(jobsTab) {
                                if (jobsTab == 0) JobsScreen(
                                    jobs = state.visibleJobs,
                                    query = state.jobQuery,
                                    filters = state.jobFilters,
                                    busy = state.busy || state.batch?.let { it.running && it.mode == BatchMode.LoadJobs } == true,
                                    error = state.error,
                                    onQuery = vm::setQuery,
                                    onRefresh = vm::loadJobs,
                                    onOpen = { vm.navigate(Route.JobDetail(it)) },
                                    onApplyFilters = vm::applyJobFilters,
                                    onClearFilters = vm::clearJobFilters,
                                    total = state.jobsTotal,
                                    loadedCount = state.jobs.size,
                                    listState = jobsListState,
                                    hasMore = state.jobsNextOffset != null,
                                    onLoadMore = vm::loadMoreJobs,
                                    appliedIds = appliedIds,
                                    selectedFilters = state.jobFilterSelection.ifEmpty { state.jobFilters?.selected.orEmpty() },
                                    onDismiss = vm::dismissMessage,
                                ) else JobsScreen(
                                    jobs = search.jobs,
                                    query = search.query,
                                    filters = search.options,
                                    busy = search.busy || !search.started,
                                    error = search.error,
                                    onQuery = vm::searchJobs,
                                    onRefresh = vm::refreshJobSearch,
                                    onOpen = vm::openSearchJob,
                                    onApplyFilters = vm::setSearchFilters,
                                    onClearFilters = { vm.setSearchFilters(emptyMap()) },
                                    total = search.count,
                                    listState = searchListState,
                                    hasMore = search.nextPage != null,
                                    onLoadMore = vm::loadMoreSearchJobs,
                                    appliedIds = applied[JobSource.Jobnews].orEmpty().map { it.job.id }.toSet(),
                                    selectedFilters = search.filters,
                                    onDismiss = vm::dismissSearchError,
                                    onLookupLocation = vm::searchJobLocations,
                                )
                            }
                        }
                        is Route.JobDetail -> JobDetailScreen(
                            job = route.job,
                            busy = state.busy,
                            error = state.error,
                            applied = applied[route.job.source].orEmpty().any { it.job.id == route.job.id },
                            llmConfigured = state.llmEnabled && state.llmConfigured,
                            hideEmail = vm.contactPrivacy.hideEmail,
                            smtpCleartext = state.smtpSecurity == de.pierelucas.openjobnet.session.SmtpSecurity.None,
                            onSeen = { vm.markSeen(route.job) },
                            onApply = { vm.startFromJob(route.job, DraftKind.Application, true) },
                            onPostal = { vm.startFromJob(route.job, DraftKind.Application, false, byPost = true) },
                            onDraft = { vm.startFromJob(route.job, DraftKind.Application, false) },
                            onLetter = { vm.startFromJob(route.job, DraftKind.Letter, false) },
                            onOpenAd = { vm.openJobAd(route.job) },
                            onAddToNotepad = { vm.addToNotepad(route.job) },
                            onDismiss = vm::dismissMessage,
                            onRemoveBookmark = if (route.job.source == JobSource.Jobnews) {
                                { vm.removeJobnewsBookmark(route.job) }
                            } else null,
                            onRetryDetail = if (route.job.source == JobSource.Jobnews && route.job.raw == null) {
                                { vm.openSearchJob(route.job) }
                            } else null,
                        )
                        is Route.JobAd -> WebContentScreen(
                            url = route.url,
                            headers = vm.jobAdHeaders(route.url),
                        )
                        Route.Applications -> ApplicationsScreen(
                            tab = applicationTab,
                            onTab = { applicationTab = it },
                            applications = state.applications,
                            letters = state.letters,
                            jobs = state.jobs,
                            busy = state.busy,
                            jobsTotal = state.jobsTotal,
                            hasMore = state.jobsNextOffset != null,
                            batchRunning = state.batch?.running == true,
                            sendGapSeconds = state.sendGapSeconds,
                            sendMaxPerRun = state.sendMaxPerRun,
                            testMode = state.demo,
                            llmConfigured = state.llmEnabled && state.llmConfigured,
                            hideEmail = vm.contactPrivacy.hideEmail,
                            smtpCleartext = state.smtpSecurity == de.pierelucas.openjobnet.session.SmtpSecurity.None,
                            error = state.error,
                            onOpen = { vm.navigate(Route.DraftDetail(it.id)) },
                            onDelete = vm::deleteDrafts,
                            onExport = { ids, uri, zip -> vm.export(ids, uri, zip) },
                            onGenerateAll = vm::generateForAll,
                            onSend = vm::sendSelected,
                            onRefresh = vm::loadJobs,
                            onDismiss = vm::dismissMessage,
                        )
                        is Route.DraftDetail -> {
                            val draft = state.drafts.firstOrNull { it.id == route.id }
                            val editor = state.editor?.takeIf { it.draftId == route.id }
                            if (draft != null && editor != null) {
                                DraftEditorScreen(
                                    vm = vm, profile = state.profile,
                                    draft = draft,
                                    editor = editor,
                                    documents = state.documents,
                                    busy = state.busy,
                                    error = state.error,
                                    profileReady = state.profile.name.isNotBlank(),
                                    smtpReady = state.smtpConfigured,
                                    llmConfigured = state.llmEnabled && state.llmConfigured,
                                    smtpCleartext = state.smtpSecurity == de.pierelucas.openjobnet.session.SmtpSecurity.None,
                                    onRecipient = vm::editRecipient,
                                    onSubject = vm::editSubject,
                                    onLetter = vm::editLetter,
                                    onMail = vm::editMail,
                                    onStyle = vm::editStyle,
                                    onInstruction = vm::editInstruction,
                                    onSave = { vm.saveEditor(true) },
                                    onRegenerate = vm::regenerate,
                                    onSend = { vm.sendDraft(route.id) },
                                    onPreview = { vm.navigate(Route.Preview(route.id)) },
                                    onDelete = { vm.deleteDraft(route.id) },
                                    onDismiss = vm::dismissMessage,
                                    onClearDraftError = { vm.clearDraftError(route.id) },
                                    onAutosave = { vm.saveEditor() },
                                    onToggleAttachment = vm::toggleDraftAttachment,
                                )
                            } else {
                                EmptyState(Icons.Default.Email, "Entwurf lädt", "Bitte einen Moment.")
                            }
                        }
                        is Route.Preview -> PreviewScreen(
                            path = state.editor?.previewPath,
                            error = state.error,
                            onDismiss = vm::dismissMessage,
                        )
                        is Route.TemplatePreview -> PreviewScreen(
                            path = route.path,
                            error = state.error,
                            onDismiss = vm::dismissMessage,
                        )
                        is Route.PdfPreview -> PreviewScreen(
                            path = route.path,
                            error = state.error,
                            onDismiss = vm::dismissMessage,
                        )
                        Route.Documents -> DocumentsScreen(
                            documents = state.documents,
                            jobnetCvIncluded = JOBNET_CV_ID in state.defaultAttachmentIds,
                            busy = state.busy,
                            error = state.error,
                            onResume = { vm.navigate(Route.Resume) },
                            onPreviewCv = vm::previewJobnetCv,
                            onImportCv = { uri -> vm.importDocument(uri, DocCategory.OwnCv, DocKind.Sonstiges) },
                            onImportOther = { uri, kind -> vm.importDocument(uri, DocCategory.Other, kind) },
                            onDelete = vm::deleteDocument,
                            onToggleIncluded = vm::setDocumentIncluded,
                            onToggleJobnetCv = vm::setJobnetCvIncluded,
                            onUpload = vm::uploadDocumentToJobnet,
                            onShare = { id -> vm.documentFile(id) },
                            onDismiss = vm::dismissMessage,
                        )
                        Route.Account -> AccountScreen(
                            account = state.account,
                            busy = state.busy,
                            error = state.error,
                            draftCount = state.applications.size,
                            sentCount = state.applications.count { it.isSent },
                            onRefresh = vm::loadAccount,
                            onLogout = vm::logout,
                            onDismiss = vm::dismissMessage,
                        )
                        Route.More -> MoreScreen(
                            account = state.account,
                            counts = state.counts,
                            busy = state.busy,
                            demo = state.demo,
                            draftCount = state.applications.size,
                            documentCount = state.documents.size,
                            onResume = { vm.navigate(Route.Resume) },
                            onProfessionProfile = { vm.navigate(Route.ProfessionProfile) },
                            onQuestionnaire = { vm.navigate(Route.Questionnaire) },
                            onDocuments = { vm.navigate(Route.Documents) },
                            onChat = { vm.navigate(Route.Chat) },
                            onAccount = { vm.navigate(Route.Account) },
                            onLegal = { vm.navigate(Route.Privacy) },
                            onRefresh = vm::loadCounts,
                            onChangePassword = vm::changePassword,
                            onDeleteAccount = vm::deleteAccount,
                            onLogout = vm::logout,
                        )
                        Route.ProfessionProfile -> {
                            ProfessionProfileScreen(
                                profile = state.professionDraft,
                                dirty = state.professionDirty,
                                busy = state.busy || state.batch?.running == true,
                                error = state.error,
                                onChange = vm::editProfessionProfile,
                                onSave = vm::saveProfessionProfile,
                                onRefresh = vm::loadProfessionProfile,
                                onDismissError = vm::dismissMessage,
                                findProfessions = vm::findProfessions,
                                findLocations = vm::findProfileLocations,
                            )
                            if (state.discardProfessionChanges) {
                                androidx.compose.material3.AlertDialog(
                                    onDismissRequest = { vm.closeProfessionDiscard(false) },
                                    title = { Text("Änderungen verwerfen?") },
                                    text = { Text("Deine Änderungen am Berufsprofil sind noch nicht gespeichert.") },
                                    confirmButton = { androidx.compose.material3.TextButton(onClick = { vm.closeProfessionDiscard(true) }) { Text("Verwerfen") } },
                                    dismissButton = { androidx.compose.material3.TextButton(onClick = { vm.closeProfessionDiscard(false) }) { Text("Weiter bearbeiten") } },
                                )
                            }
                        }
                        Route.Resume -> ResumeScreen(
                            resume = state.resume,
                            busy = state.busy,
                            error = state.error,
                            onRefresh = vm::loadResume,
                            onSave = { vm.saveResume(it) },
                            onDismiss = vm::dismissMessage,
                        )
                        Route.Questionnaire -> QuestionnaireScreen(
                            questionnaire = state.questionnaire,
                            answers = state.questionnaireAnswers,
                            texts = state.questionnaireText,
                            busy = state.busy,
                            error = state.error,
                            onRefresh = vm::loadQuestionnaire,
                            onToggle = vm::toggleQuestionAnswer,
                            onText = vm::setQuestionText,
                            onSubmit = vm::submitQuestionnaire,
                            onDismiss = vm::dismissMessage,
                        )
                        Route.Privacy -> PrivacyScreen(
                            text = state.privacyText,
                            imprint = vm.imprintText(),
                            error = state.error,
                            title = "Datenschutz",
                            onDismiss = vm::dismissMessage,
                        )
                        Route.Notepad -> NotepadScreen(
                            rows = state.notepad,
                            statuses = state.notepadStatuses,
                            selectedStatus = state.notepadFilter,
                            busy = state.busy,
                            error = state.error,
                            onRefresh = vm::loadNotepad,
                            onStatus = vm::setNotepadFilter,
                            onOpen = { vm.navigate(Route.NotepadDetail(it.id)) },
                            onDismiss = vm::dismissMessage,
                            localJobs = if (state.notepadFilter == 0) vm.jobnewsBookmarks() else emptyList(),
                            onOpenLocalJob = vm::openSearchJob,
                        )
                        is Route.NotepadDetail -> NotepadDetailScreen(
                            row = state.notepadDetail,
                            documentation = state.notepadDocumentation,
                            statuses = state.notepadStatuses,
                            busy = state.busy,
                            error = state.error,
                            onStatus = { vm.setNoteStatus(route.id, it) },
                            onArchive = { vm.archiveNotepad(route.id) },
                            onDelete = { vm.deleteNote(route.id) },
                            onOpenJob = vm::openNotedJob,
                            onDismiss = vm::dismissMessage,
                        )
                        Route.Messages -> MessagesScreen(
                            rows = state.messages,
                            type = state.messageType,
                            busy = state.busy,
                            error = state.error,
                            onRefresh = vm::loadMessages,
                            onType = vm::setMessageType,
                            onOpen = { vm.navigate(Route.MessageDetail(it.id)) },
                            onCompose = { vm.navigate(Route.MessageCompose()) },
                            onDismiss = vm::dismissMessage,
                        )
                        is Route.MessageCompose -> ComposeMessageScreen(
                            busy = state.busy,
                            error = state.error,
                            initialSubject = state.composeSubject,
                            initialBody = state.composeBody,
                            initialEmail = state.composeEmail,
                            editingDraft = route.draftId != null,
                            onSend = { subject, body, type, email ->
                                vm.composeMessage(subject, body, type, email)
                            },
                            onSaveDraft = vm::saveMessageDraft,
                            onDismiss = vm::dismissMessage,
                        )
                        is Route.MessageDetail -> MessageDetailScreen(
                            row = state.messageDetail,
                            type = state.messageType,
                            error = state.error,
                            onDelete = { vm.deleteMessage(route.id) },
                            onEdit = if (state.messageType == 2) {
                                { vm.navigate(Route.MessageCompose(route.id)) }
                            } else {
                                null
                            },
                            onDismiss = vm::dismissMessage,
                        )
                        Route.Chat -> ChatListScreen(
                            contacts = state.chatContacts,
                            connected = state.chatConnected,
                            busy = state.busy,
                            error = state.error,
                            onRefresh = vm::refreshChat,
                            onOpen = { vm.navigate(Route.ChatThread(it.id)) },
                            onDismiss = vm::dismissMessage,
                        )
                        is Route.ChatThread -> ChatThreadScreen(
                            contact = state.chatContacts.firstOrNull { it.id == route.id },
                            lines = state.chatLines.filter { it.belongsTo(route.id) },
                            selfId = state.chatSelfId,
                            error = state.error,
                            onSend = vm::sendChat,
                            onCall = vm::startCall,
                            onOpenLink = vm::openJobAd,
                            onLoadImage = { url -> vm.loadChatImage(url) },
                            onDismiss = vm::dismissMessage,
                        )
                        is Route.Call -> CallScreen(
                            name = route.name,
                            photo = route.photo,
                            link = route.link,
                            onAccept = vm::acceptCall,
                            onDecline = vm::declineCall,
                        )
                        Route.Settings -> SettingsScreen(
                            vm = vm,
                            themeMode = state.themeMode,
                            accent = state.accent,
                            letterTemplate = state.letterTemplate,
                            letterAccent = state.letterAccent,
                            letterFont = state.letterFont,
                            settingsPage = state.settingsPage,
                            defaultStyle = state.defaultStyle,
                            profile = state.profile,
                            llmConfigured = state.llmConfigured,
                            smtpConfigured = state.smtpConfigured,
                            llmEnabled = state.llmEnabled,
                            llmKeySaved = state.llmKeySaved,
                            initialLlmBaseUrl = state.llmBaseUrl,
                            initialLlmModel = state.llmModel,
                            initialLlmProvider = state.llmProvider,
                            llmModels = state.llmModels,
                            llmModelsLive = state.llmModelsLive,
                            llmModelsLoading = state.llmModelsLoading,
                            language = state.language,
                            notificationSound = state.notificationSound,
                            notificationVibration = state.notificationVibration,
                            initialSendGapSeconds = state.sendGapSeconds,
                            initialSendMaxPerRun = state.sendMaxPerRun,
                            initialSmtpHost = state.smtpHost,
                            initialSmtpPort = state.smtpPort,
                            initialSmtpSecurity = state.smtpSecurity,
                            initialSmtpUser = state.smtpUser,
                            initialSmtpFromName = state.smtpFromName,
                            initialSmtpFromEmail = state.smtpFromEmail,
                            onTheme = vm::setTheme,
                            onAccent = vm::setAccent,
                            onTemplate = vm::setLetterTemplate,
                            onPreviewTemplate = vm::previewLetterLayout,
                            onLetterAccent = vm::setLetterAccent,
                            onLetterFont = vm::setLetterFont,
                            onSettingsPage = vm::openSettingsPage,
                            onDefaultStyle = vm::setDefaultStyle,
                            onProfile = vm::saveProfile,
                            onLlmEnabled = vm::setLlmEnabled,
                            onLlm = vm::saveLlm,
                            onLlmProvider = vm::selectLlmProvider,
                            onFetchModels = { quiet -> vm.fetchLlmModels(quiet = quiet) },
                            onLanguage = vm::setLanguage,
                            onSound = vm::setNotificationSound,
                            onVibration = vm::setNotificationVibration,
                            onSendLimits = vm::saveSendLimits,
                            onSmtp = vm::saveSmtp,
                            onTestSmtp = vm::testSmtp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BatchBanner(
    batch: BatchState,
    onCancel: () -> Unit,
    onClose: () -> Unit,
) {
    val generating = batch.mode == BatchMode.Generate
    val draftLabel = batch.channel?.let { "${it.label}-Entwürfe" } ?: "Entwürfe"
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val title = when {
                    batch.mode == BatchMode.LoadJobs && batch.running -> "Lade Stellen: ${batch.done} / ${batch.total}"
                    batch.mode == BatchMode.LoadJobs && batch.cancelled -> "Laden abgebrochen: ${batch.done} / ${batch.total}"
                    batch.mode == BatchMode.LoadJobs -> "Laden beendet: ${batch.done} / ${batch.total}"
                    generating && batch.running -> "$draftLabel: ${batch.done} / ${batch.total}"
                    generating && batch.cancelled -> "$draftLabel abgebrochen: ${batch.done} / ${batch.total}"
                    generating -> "$draftLabel · ${batch.sent} erstellt"
                    batch.running && batch.simulated -> "Testlauf Sammelversand: ${batch.done} / ${batch.total}"
                    batch.running -> "Sammelversand: ${batch.done} / ${batch.total}"
                    batch.cancelled -> "Sammelversand abgebrochen: ${batch.done} / ${batch.total}"
                    else -> "Sammelversand beendet: ${batch.done} / ${batch.total}"
                }
                Text(
                    title,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyMedium,
                )
                val detail = when {
                    batch.mode == BatchMode.LoadJobs -> "Nur lesende Anfragen, mit kurzer Pause zwischen den Seiten"
                    generating -> buildList {
                        if (batch.failed > 0) add("${batch.failed} Fehler")
                        if (batch.held > 0) add("${batch.held} nur Vorlagentext")
                        if (batch.skipped > 0) add("${batch.skipped} übersprungen")
                        add("Kein Versand")
                    }.joinToString(" · ")
                    else -> (if (batch.simulated) "${batch.sent} simuliert" else "${batch.sent} gesendet") +
                        " · ${batch.failed} Fehler · ${batch.skipped} übersprungen" +
                        if (batch.deferred > 0) " · ${batch.deferred} bleiben Entwurf" else ""
                }
                Text(
                    detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (batch.running && batch.mode == BatchMode.Send) {
                    Text(
                        if (batch.waitSeconds > 0) "Nächste Mail in ${batch.waitSeconds} s" else "Sendet …",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LinearProgressIndicator(
                    progress = { if (batch.total == 0) 0f else batch.done.toFloat() / batch.total },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                )
            }
            Spacer(Modifier.width(8.dp))
            if (batch.running) {
                TextButton(onClick = onCancel) { Text("Abbrechen") }
            } else {
                TextButton(onClick = onClose) { Text("Schließen") }
            }
        }
    }
}

@Composable
private fun BottomTabLabel(label: String) {
    Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun routeTitle(route: Route): String = when (route) {
    Route.Jobs -> "OpenJobnet"
    is Route.JobDetail -> "Stelle"
    is Route.JobAd -> "Stellenanzeige"
    Route.Applications -> "Bewerbungen"
    is Route.DraftDetail -> "Entwurf"
    is Route.Preview -> "PDF-Vorschau"
    is Route.TemplatePreview -> "Vorlagen-Vorschau"
    is Route.PdfPreview -> route.title
    Route.Documents -> "Dokumente"
    Route.Notepad -> "Notizblock"
    is Route.NotepadDetail -> "Notiz"
    Route.Messages -> "Nachrichten"
    is Route.MessageDetail -> "Nachricht"
    is Route.MessageCompose -> if (route.draftId == null) "Neue Nachricht" else "Entwurf"
    Route.Chat -> "Berater-Chat"
    is Route.ChatThread -> "Chat"
    is Route.Call -> "Videoanruf"
    Route.Account -> "Konto"
    Route.More -> "Mehr"
    Route.Resume -> "Profil und Lebenslauf"
    Route.ProfessionProfile -> "Berufsprofil"
    Route.Questionnaire -> "Fragebogen"
    Route.Privacy -> "Datenschutz und Impressum"
    Route.Settings -> "Einstellungen"
}
