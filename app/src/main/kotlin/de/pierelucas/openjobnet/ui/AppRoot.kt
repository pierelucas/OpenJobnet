package de.pierelucas.openjobnet.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.pierelucas.openjobnet.AppViewModel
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
    val state by vm.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.error, state.info) {
        val message = state.error ?: state.info ?: return@LaunchedEffect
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

        val route = state.route
        val topLevel = route == Route.Jobs || route == Route.Applications ||
            route == Route.Notepad || route == Route.Messages || route == Route.More
        val showBottomBar = topLevel
        val showBack = route != Route.Jobs
        val appliedIds = state.applications.filter { it.isSent }.map { it.job.id }.toSet()

        BackHandler(enabled = showBack) { vm.back() }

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
                        Text(routeTitle(route), fontWeight = FontWeight.SemiBold)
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
                            icon = { Icon(Icons.Default.Home, contentDescription = null) },
                            label = { Text("Jobs", fontSize = 10.sp, maxLines = 1) },
                        )
                        NavigationBarItem(
                            selected = route == Route.Applications,
                            onClick = { vm.selectTab(Route.Applications) },
                            icon = { Icon(Icons.Default.Send, contentDescription = null) },
                            label = { Text("Bewerbungen", fontSize = 10.sp, maxLines = 1) },
                        )
                        NavigationBarItem(
                            selected = route == Route.Notepad,
                            onClick = { vm.selectTab(Route.Notepad) },
                            icon = { Icon(Icons.Default.Edit, contentDescription = null) },
                            label = { Text("Notizen", fontSize = 10.sp, maxLines = 1) },
                        )
                        NavigationBarItem(
                            selected = route == Route.Messages,
                            onClick = { vm.selectTab(Route.Messages) },
                            icon = { Icon(Icons.Default.Email, contentDescription = null) },
                            label = {
                                val unread = state.counts?.messagesUnread ?: 0
                                Text(
                                    if (unread > 0) "Nachrichten ($unread)" else "Nachrichten",
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                )
                            },
                        )
                        NavigationBarItem(
                            selected = route == Route.More,
                            onClick = { vm.selectTab(Route.More) },
                            icon = { Icon(Icons.Default.MoreHoriz, contentDescription = null) },
                            label = { Text("Mehr", fontSize = 10.sp, maxLines = 1) },
                        )
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding),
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
                        total = batch.total,
                        done = batch.done,
                        sent = batch.sent,
                        failed = batch.failed,
                        skipped = batch.skipped,
                        running = batch.running,
                        onCancel = vm::cancelBatch,
                        onClose = vm::clearBatch,
                    )
                }
                if (state.busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Column(Modifier.weight(1f)) {
                    when (route) {
                        Route.Jobs -> JobsScreen(
                            jobs = state.visibleJobs,
                            query = state.jobQuery,
                            filters = state.jobFilters,
                            busy = state.busy,
                            error = state.error,
                            onQuery = vm::setQuery,
                            onRefresh = vm::loadJobs,
                            onOpen = { vm.navigate(Route.JobDetail(it)) },
                            onApplyFilters = vm::applyJobFilters,
                            onClearFilters = vm::clearJobFilters,
                            total = state.jobsTotal,
                            hasMore = state.jobsNextOffset != null,
                            onLoadMore = vm::loadMoreJobs,
                            appliedIds = appliedIds,
                            onDismiss = vm::dismissMessage,
                        )
                        is Route.JobDetail -> JobDetailScreen(
                            job = route.job,
                            busy = state.busy,
                            error = state.error,
                            applied = route.job.id in appliedIds,
                            onSeen = { vm.markSeen(route.job) },
                            onApply = { vm.startFromJob(route.job, DraftKind.Application, true) },
                            onDraft = { vm.startFromJob(route.job, DraftKind.Application, false) },
                            onLetter = { vm.startFromJob(route.job, DraftKind.Letter, false) },
                            onOpenAd = { route.job.adUrl?.let(vm::openJobAd) },
                            onAddToNotepad = { vm.addToNotepad(route.job) },
                            onDismiss = vm::dismissMessage,
                        )
                        is Route.JobAd -> WebContentScreen(
                            url = route.url,
                            headers = vm.jobAdHeaders(route.url),
                        )
                        Route.Applications -> ApplicationsScreen(
                            applications = state.applications,
                            letters = state.letters,
                            jobs = state.jobs,
                            busy = state.busy,
                            batchRunning = state.batch?.running == true,
                            error = state.error,
                            onOpen = { vm.navigate(Route.DraftDetail(it.id)) },
                            onDelete = vm::deleteDrafts,
                            onExport = { ids, uri, zip -> vm.export(ids, uri, zip) },
                            onApplyAll = vm::applyToAll,
                            onRefresh = vm::loadJobs,
                            onDismiss = vm::dismissMessage,
                        )
                        is Route.DraftDetail -> {
                            val draft = state.drafts.firstOrNull { it.id == route.id }
                            val editor = state.editor?.takeIf { it.draftId == route.id }
                            if (draft != null && editor != null) {
                                DraftEditorScreen(
                                    draft = draft,
                                    editor = editor,
                                    documents = state.documents,
                                    busy = state.busy,
                                    error = state.error,
                                    profileReady = state.profile.name.isNotBlank(),
                                    smtpReady = state.smtpConfigured,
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
                            themeMode = state.themeMode,
                            accent = state.accent,
                            letterTemplate = state.letterTemplate,
                            profile = state.profile,
                            llmConfigured = state.llmConfigured,
                            smtpConfigured = state.smtpConfigured,
                            initialLlmBaseUrl = state.llmBaseUrl,
                            initialLlmModel = state.llmModel,
                            initialLlmProvider = state.llmProvider,
                            llmModels = state.llmModels,
                            llmModelsLive = state.llmModelsLive,
                            llmModelsLoading = state.llmModelsLoading,
                            language = state.language,
                            notificationSound = state.notificationSound,
                            notificationVibration = state.notificationVibration,
                            initialSmtpHost = state.smtpHost,
                            initialSmtpPort = state.smtpPort,
                            initialSmtpSecurity = state.smtpSecurity,
                            initialSmtpUser = state.smtpUser,
                            initialSmtpFromName = state.smtpFromName,
                            initialSmtpFromEmail = state.smtpFromEmail,
                            onTheme = vm::setTheme,
                            onAccent = vm::setAccent,
                            onTemplate = vm::setLetterTemplate,
                            onPreviewTemplate = vm::previewTemplate,
                            onProfile = vm::saveProfile,
                            onLlm = vm::saveLlm,
                            onLlmProvider = vm::selectLlmProvider,
                            onFetchModels = { quiet -> vm.fetchLlmModels(quiet = quiet) },
                            onLanguage = vm::setLanguage,
                            onSound = vm::setNotificationSound,
                            onVibration = vm::setNotificationVibration,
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
    total: Int,
    done: Int,
    sent: Int,
    failed: Int,
    skipped: Int,
    running: Boolean,
    onCancel: () -> Unit,
    onClose: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (running) "Sammellauf: $done / $total" else "Sammellauf beendet: $done / $total",
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "$sent gesendet · $failed Fehler · $skipped übersprungen",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LinearProgressIndicator(
                    progress = { if (total == 0) 0f else done.toFloat() / total },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                )
            }
            if (running) {
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onCancel) { Text("Abbrechen") }
            } else {
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onClose) { Text("Schließen") }
            }
        }
    }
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
    Route.Questionnaire -> "Fragebogen"
    Route.Privacy -> "Datenschutz und Impressum"
    Route.Settings -> "Einstellungen"
}
