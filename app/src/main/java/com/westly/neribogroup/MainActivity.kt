package com.westly.neribogroup

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.sp
import com.westly.neribogroup.data.CrashLog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewmodel.compose.viewModel
import com.westly.neribogroup.feature.common.BiometricGate
import com.westly.neribogroup.feature.common.BiometricGateNotice
import com.westly.neribogroup.feature.common.LocalBiometricGate
import com.westly.neribogroup.feature.common.LocalNavMemory
import com.westly.neribogroup.feature.common.LocalNavScope
import com.westly.neribogroup.feature.appdetail.AppDashboardScreen
import com.westly.neribogroup.cloud.CloudMode
import com.westly.neribogroup.feature.cloud.Stage2LoadingScreen
import com.westly.neribogroup.feature.cloud.AiCard
import com.westly.neribogroup.feature.cloud.AiCardState
import com.westly.neribogroup.feature.cloud.CloudCard
import com.westly.neribogroup.feature.cloud.CloudCardState
import com.westly.neribogroup.feature.cloud.ConflictDialog
import com.westly.neribogroup.feature.cloud.cloudDotFor
import com.westly.neribogroup.feature.cloud.LoginScreen
import com.westly.neribogroup.data.HOSTING_APP_ID
import com.westly.neribogroup.data.SOFTWARE_APP_ID
import com.westly.neribogroup.data.dayKey
import com.westly.neribogroup.feature.group.AppsScreen
import com.westly.neribogroup.feature.group.CaseDetailScreen
import com.westly.neribogroup.feature.group.CasesScreen
import com.westly.neribogroup.feature.group.CompanyCostsScreen
import com.westly.neribogroup.feature.group.GroupDashboardScreen
import com.westly.neribogroup.data.Channel
import com.westly.neribogroup.data.PromoEngine
import com.westly.neribogroup.feature.group.ChannelBalanceScreen
import com.westly.neribogroup.feature.group.DeploySitesScreen
import com.westly.neribogroup.feature.group.DocumentsScreen
import com.westly.neribogroup.feature.group.CompanyStorageScreen
import com.westly.neribogroup.feature.group.EquipmentScreen
import com.westly.neribogroup.feature.group.PlayBalanceScreen
import com.westly.neribogroup.feature.group.RenewalsScreen
import com.westly.neribogroup.feature.dell.DellOfficeScreen
import com.westly.neribogroup.feature.dell.DellShortcut
import com.westly.neribogroup.feature.dell.OpayWindowContent
import com.westly.neribogroup.feature.dell.dellShortcuts
import com.westly.neribogroup.feature.hosting.HostingScreen
import com.westly.neribogroup.feature.promo.AmbassadorsScreen
import com.westly.neribogroup.feature.promo.OutreachScreen
import com.westly.neribogroup.feature.promo.PromoStudioScreen
import com.westly.neribogroup.feature.group.SettingsScreen
import com.westly.neribogroup.feature.group.SocialsScreen
import com.westly.neribogroup.feature.group.StaffListScreen
import com.westly.neribogroup.feature.storageroom.RoomActions
import com.westly.neribogroup.feature.storageroom.RoomCloudInfo
import com.westly.neribogroup.feature.storageroom.StorageRoomScreen
import com.westly.neribogroup.feature.software.SoftwareClientsScreen
import com.westly.neribogroup.feature.software.SoftwareOfferScreen
import com.westly.neribogroup.feature.software.SoftwareProjectScreen
import com.westly.neribogroup.feature.staff.StaffDetailScreen
import com.westly.neribogroup.notify.ReminderNotifier
import com.westly.neribogroup.notify.ReminderScheduler
import com.westly.neribogroup.ui.theme.NeriboTheme

/** The Dell icon that opens OPay (NCO only). */
private const val OPAY_KEY = "opay"

// FragmentActivity (a ComponentActivity underneath) is what Android's BiometricPrompt needs.
class MainActivity : FragmentActivity() {
    // The same ViewModel that setContent gets below (both belong to this activity).
    private val cloudVm: AppViewModel by viewModels()

    // The one gate for sensitive actions: fingerprint or screen lock, open for 5 minutes after a success.
    private val gate: BiometricGate by lazy { BiometricGate(this) { cloudVm.logVerified(it) } }

    // Android 13 and newer ask the owner before an app may show notifications.
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onResume() {
        super.onResume()
        cloudVm.onAppResumed()
        // Check the reminders (payments, renewals, storage, servers) every time the app is opened.
        val app = applicationContext
        Thread {
            runCatching {
                // Wait until the company is loaded, then use it from memory (no second read of the whole file at start-up).
                var waited = 0
                while (!cloudVm.ledgerReady && waited < 120) {
                    Thread.sleep(500)
                    waited++
                }
                Thread.sleep(3000)
                ReminderNotifier.run(app, if (cloudVm.ledgerReady) cloudVm.ledger else null)
            }
        }.start()
    }

    override fun onPause() {
        cloudVm.onAppPaused()
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // If the app ever stops, the reason is saved and shown the next time it opens.
        CrashLog.install(this)
        enableEdgeToEdge()
        // The app uses its own theme, so the window behind the first frame follows the saved choice.
        val dark = getSharedPreferences("neribo_settings", MODE_PRIVATE).getBoolean("theme_dark", true)
        window.setBackgroundDrawable(
            android.graphics.drawable.ColorDrawable(if (dark) 0xFF101414.toInt() else 0xFFF6F8F7.toInt())
        )
        // Ask once for permission to show reminders, and set the hourly check.
        val settings = getSharedPreferences("neribo_settings", MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 &&
            !settings.getBoolean("asked_notifications", false) &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            settings.edit().putBoolean("asked_notifications", true).apply()
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        ReminderScheduler.schedule(this)
        setContent {
            val vm: AppViewModel = viewModel()
            NeriboTheme(darkTheme = vm.darkTheme, fontStep = vm.fontStep) {
                CompositionLocalProvider(LocalBiometricGate provides gate) {
                    // Never show (or save) an empty company: wait until the real one has been read.
                    if (vm.ledgerReady) {
                        NeriboRoot(vm)
                    } else {
                        LoadingCompany(vm.stage2BootText)
                    }
                    BiometricGateNotice(gate)
                    CrashNotice()
                }
            }
        }
    }
}

/** The start-up screen shown while ledger.json is read in the background. NCO shows the Dell boot picture. */
@Composable
private fun LoadingCompany(message: String = "") {
    if (BuildConfig.CEO_ONLY) {
        androidx.compose.foundation.layout.Column(
            modifier = androidx.compose.ui.Modifier
                .fillMaxSize()
                .background(androidx.compose.ui.graphics.Color.Black),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
        ) {
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(R.drawable.dell_logo),
                contentDescription = null,
                modifier = androidx.compose.ui.Modifier.size(96.dp)
            )
            androidx.compose.foundation.layout.Spacer(modifier = androidx.compose.ui.Modifier.height(22.dp))
            androidx.compose.material3.CircularProgressIndicator(
                color = androidx.compose.ui.graphics.Color.White,
                modifier = androidx.compose.ui.Modifier.size(24.dp),
                strokeWidth = 2.dp
            )
            androidx.compose.foundation.layout.Spacer(modifier = androidx.compose.ui.Modifier.height(10.dp))
            androidx.compose.material3.Text(
                text = if (message.isBlank()) "Starting Windows…" else message,
                color = androidx.compose.ui.graphics.Color.White,
                fontSize = 13.sp
            )
        }
        return
    }
    androidx.compose.material3.Surface(
        modifier = androidx.compose.ui.Modifier.fillMaxSize(),
        color = androidx.compose.material3.MaterialTheme.colorScheme.background
    ) {
        androidx.compose.foundation.layout.Box(
            modifier = androidx.compose.ui.Modifier.fillMaxSize(),
            contentAlignment = androidx.compose.ui.Alignment.Center
        ) {
            androidx.compose.foundation.layout.Column(
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
            ) {
                androidx.compose.material3.CircularProgressIndicator()
                androidx.compose.material3.Text(
                    text = if (message.isBlank()) "Loading your company…" else message,
                    modifier = androidx.compose.ui.Modifier.padding(top = 16.dp),
                    color = androidx.compose.material3.MaterialTheme.colorScheme.onBackground
                )
            }
        }
    }
}

/** After a crash: shows the saved error once, so it can be copied and sent for fixing. */
@Composable
private fun CrashNotice() {
    val context = LocalContext.current
    var text by remember { mutableStateOf<String?>(null) }
    // The saved error or freeze is read in the background, so opening the app is never slowed down.
    LaunchedEffect(Unit) {
        text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            CrashLog.read(context) ?: CrashLog.readFreeze(context)
        }
    }
    val shown = text ?: return
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { },
        title = { androidx.compose.material3.Text("The app stopped last time (copy this and send it)") },
        text = {
            androidx.compose.foundation.layout.Column(
                modifier = androidx.compose.ui.Modifier
                    .height(320.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                androidx.compose.material3.Text(text = shown, fontSize = 11.sp)
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("crash", shown))
                Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
            }) { androidx.compose.material3.Text("Copy") }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = {
                CrashLog.clear(context)
                text = null
            }) { androidx.compose.material3.Text("Close") }
        }
    )
}

@Composable
private fun NeriboRoot(vm: AppViewModel) {
    val context = LocalContext.current
    val gate = LocalBiometricGate.current

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            // The ledger is never changed in place, so this snapshot is safe to write from a background thread.
            val snapshot = vm.ledger
            val appContext = context.applicationContext
            Thread {
                val ok = runCatching {
                    val stream = appContext.contentResolver.openOutputStream(uri)
                        ?: error("Could not open the file")
                    stream.use {
                        it.write(com.westly.neribogroup.data.LedgerStorage.toJson(snapshot).toByteArray(Charsets.UTF_8))
                    }
                }.isSuccess
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    Toast.makeText(
                        appContext,
                        if (ok) "Backup saved. Photos are not inside the backup file; they are kept in the cloud." else "Backup failed",
                        if (ok) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
                    ).show()
                }
            }.start()
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            // The file is read on a background thread; the owner is verified before anything is replaced.
            val appContext = context.applicationContext
            Thread {
                val text = runCatching {
                    appContext.contentResolver.openInputStream(uri)?.use {
                        it.readBytes().toString(Charsets.UTF_8)
                    }
                }.getOrNull()
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    // Replacing everything on the phone: the owner is verified right before it happens.
                    gate.verify(
                        title = "Import backup file?",
                        subtitle = "This replaces everything on this phone with the backup file."
                    ) {
                        val toCloud = vm.importCopiesToCloud()
                        vm.importJsonAsync(text) { ok ->
                            if (ok) vm.logVerified("Backup file imported")
                            Toast.makeText(
                                context,
                                if (ok && toCloud) {
                                    "Backup restored. Imported data will be copied to the cloud"
                                } else if (ok) {
                                    "Backup restored"
                                } else {
                                    "That file is not a valid backup"
                                },
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }.start()
        }
    }

    // Phase 4B: one toast when Claude rolled an app.
    val aiNotice = vm.aiNotice
    if (aiNotice.isNotEmpty()) {
        LaunchedEffect(aiNotice) {
            Toast.makeText(context, aiNotice, Toast.LENGTH_LONG).show()
            vm.consumeAiNotice()
        }
    }

    // Staff photos: one toast when adding photos did not go fully as asked.
    val photoNotice = vm.photoNotice
    if (photoNotice.isNotEmpty()) {
        LaunchedEffect(photoNotice) {
            Toast.makeText(context, photoNotice, Toast.LENGTH_LONG).show()
            vm.consumePhotoNotice()
        }
    }

    // The conflict question: one at a time, never closes without a choice, never chooses by itself.
    val waitingConflict = vm.cloudConflicts.firstOrNull()
    if (waitingConflict != null && !vm.cloudSyncing && !vm.cloudWorking) {
        ConflictDialog(
            name = waitingConflict.friendlyName,
            onKeepPhone = { vm.resolveConflictKeepPhone(waitingConflict.key) },
            onUseCloud = { vm.resolveConflictUseCloud(waitingConflict.key) }
        )
    }

    val onExport: () -> Unit = { if (!vm.exportBlockedInStage2()) exportLauncher.launch("neribo-group-backup.json") }
    val onImport: () -> Unit = { importLauncher.launch(arrayOf("*/*")) }

    if (vm.dellOpen) {
        // The CEO office: the same app, with the same screens and the same data, inside a Dell screen.
        // One icon for every card, every social platform and every app. Apps come from the ledger, so a new app has its icon at once.
        // NCO (the CEO-only app) has no Storage room icon on its desktop.
        // NCO also has an OPay icon (right after Neribo Group) that opens the demo OPay app inside the Dell.
        val shortcuts = remember(vm.ledger) {
            val all = dellShortcuts(vm.ledger) { id -> vm.appIconFile(id) }
                .filter { !(BuildConfig.CEO_ONLY && it.key == "sec:" + Section.STORAGE_ROOM.name) }
            if (BuildConfig.CEO_ONLY) {
                all.take(1) + DellShortcut(OPAY_KEY, "OPay", R.drawable.dell_ic_opay) + all.drop(1)
            } else {
                all
            }
        }
        // True while the OPay window is the open one. OPay has its own screens, so the Dell must not treat it as
        // "back at the start" (that would close it at once).
        val opayOpen = remember { mutableStateOf(false) }
        val windowAtRoot = !opayOpen.value && vm.openSection == null && vm.openAppId == null && vm.openStaffId == null &&
            vm.openCaseId == null && vm.openOfferId == null && vm.openProjectId == null &&
            !vm.showSettings && !vm.showLogin
        DellOfficeScreen(
            shortcuts = shortcuts,
            iconTick = vm.assetPhotoTick,
            windowAtRoot = windowAtRoot,
            onLaunch = { item ->
                opayOpen.value = item.key == OPAY_KEY
                openDellShortcut(vm, item)
            },
            onWindowClosed = {
                opayOpen.value = false
                clearDellWindow(vm)
            },
            onExit = {
                if (BuildConfig.CEO_ONLY) {
                    // NCO has no phone dashboard behind the Dell, so leaving the office closes the app.
                    (context as? android.app.Activity)?.finish()
                } else {
                    vm.dellOpen = false
                    clearDellWindow(vm)
                }
            }
        ) {
            if (opayOpen.value) {
                OpayWindowContent()
            } else {
                NeriboScreens(vm, onExport, onImport, inDell = true)
            }
        }
    } else {
        NeriboScreens(vm, onExport, onImport, inDell = false)
    }
}

/** Forgets everything a CEO office window had open, so the next window (or the phone itself) starts clean. */
private fun clearDellWindow(vm: AppViewModel) {
    vm.openSection = null
    vm.openAppId = null
    vm.openStaffId = null
    vm.openCaseId = null
    vm.openOfferId = null
    vm.openProjectId = null
    vm.showSettings = false
    vm.socialOnlyId = null
}

/** Gets the app ready for one desktop icon: the right section, app or social account is opened inside the window. */
private fun openDellShortcut(vm: AppViewModel, item: DellShortcut) {
    clearDellWindow(vm)
    vm.casesStartTab = 0
    val key = item.key
    if (key.startsWith("sec:")) {
        val section = runCatching { Section.valueOf(key.removePrefix("sec:")) }.getOrNull()
        if (section != null) vm.openSection = section
    } else if (key.startsWith("app:")) {
        vm.openAppId = key.removePrefix("app:")
    } else if (key.startsWith("social:")) {
        vm.socialOnlyId = key.removePrefix("social:")
        vm.openSection = Section.SOCIALS
    }
}

/** Every screen of the app. It is shown on the phone itself and, the same way, inside the Dell screen. */
@Composable
private fun NeriboScreens(vm: AppViewModel, onExport: () -> Unit, onImport: () -> Unit, inDell: Boolean) {
    val context = LocalContext.current
    val openDell: (() -> Unit)? = if (inDell) null else ({ vm.dellOpen = true })
    val openApp = vm.openAppId?.let { id -> vm.ledger.apps.firstOrNull { it.id == id } }
    // Stage 2: when the app runs on the saved copy, the users of the app that is opened are loaded now (one app at a time).
    LaunchedEffect(vm.openAppId) {
        vm.openAppId?.let { vm.ensureAppLoaded(it) }
    }
    val openStaff = vm.openStaffId?.let { id -> vm.ledger.staff.firstOrNull { it.id == id } }
    val openCase = vm.openCaseId?.let { id -> vm.ledger.cases.firstOrNull { it.id == id } }
    val openOffer = vm.openOfferId?.let { id -> vm.ledger.software.offers.firstOrNull { it.id == id } }
    val openProject = vm.openProjectId?.let { id -> vm.ledger.software.projects.firstOrNull { it.id == id } }

    // Where the person is, as one name. Each screen files its scroll place, search text and tab under
    // the name of the place it belongs to, so going into a deeper screen and coming back finds them again.
    val scope = when {
        openCase != null -> "case:${openCase.id}"
        vm.showLogin -> "login"
        vm.showSettings && vm.openSection == null && openApp == null && openStaff == null -> "settings"
        openOffer != null -> "offer:${openOffer.id}"
        openProject != null -> "project:${openProject.id}"
        openApp != null -> "app:${openApp.id}"
        openStaff != null -> "staff:${openStaff.id}"
        else -> "sec:${vm.openSection?.name ?: "home"}"
    }
    // Every place still open behind the one on show. A place that is closed is forgotten, so opening
    // it again later starts at the top; the ones behind keep their place for when the person returns.
    val live = buildSet {
        add("sec:home")
        vm.openSection?.let { add("sec:${it.name}") }
        openApp?.let { add("app:${it.id}") }
        openStaff?.let { add("staff:${it.id}") }
        openCase?.let { add("case:${it.id}") }
        openOffer?.let { add("offer:${it.id}") }
        openProject?.let { add("project:${it.id}") }
        if (vm.showSettings) add("settings")
        if (vm.showLogin) add("login")
    }
    val navMemory = vm.navMemory
    LaunchedEffect(live) { navMemory.retainOnly(live) }

    CompositionLocalProvider(LocalNavMemory provides navMemory, LocalNavScope provides scope) {
    if (openCase != null) {
        CaseDetailScreen(
            ledger = vm.ledger,
            case = openCase,
            onBack = { vm.openCaseId = null },
            onClock = { vm.updateCasesClock(it) },
            onMarkPaid = { vm.markCasePaid(openCase.id) },
            onAddNote = { vm.addCaseNote(openCase.id, it) },
            onOpenApp = { id ->
                vm.openCaseId = null
                vm.openAppId = id
            }
        )
    } else if (vm.showLogin) {
        LoginScreen(
            initialUrl = vm.cloudSavedUrl(),
            initialAnonKey = vm.cloudSavedAnonKey(),
            initialEmail = vm.cloudEmail,
            linkedUrl = vm.cloudLinkedUrl(),
            signedIn = vm.cloudSignedIn,
            working = vm.cloudWorking,
            errorMessage = vm.loginMessage,
            linkStep = vm.linkStep,
            linkIsDownload = vm.linkIsDownload,
            linkMessage = vm.linkMessage,
            linkOk = vm.linkOk,
            dialog = vm.linkDialog,
            onSignIn = { url, key, email, password, reset -> vm.startSignIn(url, key, email, password, reset) },
            onTryAgain = { vm.retryLink() },
            onBack = { vm.closeLogin() },
            onUseCloud = { vm.useCloudData() },
            onKeepPhone = { vm.keepPhoneData() },
            onAskReplace = { vm.askReplaceCloud() },
            onBackToChoice = { vm.backToCaseCChoice() },
            onConfirmReplace = { vm.confirmReplaceCloud() }
        )
    } else if (vm.showSettings && vm.openSection == null && openApp == null && openStaff == null) {
        SettingsScreen(
            darkTheme = vm.darkTheme,
            fontStep = vm.fontStep,
            onBack = { vm.showSettings = false },
            onDarkTheme = { vm.updateDarkTheme(it) },
            onFontStep = { vm.updateFontStep(it) },
            cloud = {
                CloudCard(
                    state = CloudCardState(
                        mode = vm.cloudMode,
                        signedIn = vm.cloudSignedIn,
                        initialized = vm.cloudInitialized,
                        working = vm.cloudWorking,
                        email = vm.cloudEmail,
                        lastSyncMillis = vm.cloudLastSyncMillis,
                        problem = vm.cloudProblem,
                        deviceId = vm.cloudDeviceId(),
                        warning = vm.cloudWarning,
                        selfCheckRunning = vm.selfCheckRunning,
                        syncing = vm.cloudSyncing,
                        syncMessage = vm.cloudSyncMessage,
                        status = vm.cloudStatus,
                        pendingChanges = vm.cloudPendingChanges,
                        unsyncedDocs = vm.cloudUnsyncedDocs,
                        backupBusy = vm.cloudBackupBusy,
                        backupMessage = vm.cloudBackupMessage,
                        mediaMessage = vm.mediaMessage
                    ),
                    selfCheckLines = vm.selfCheckLines,
                    onConnect = { vm.openLogin() },
                    onTryAgain = { vm.retryLink() },
                    onSignOut = { vm.signOutCloud() },
                    onSelfCheck = { vm.runSelfCheck() },
                    onCloseSelfCheck = { vm.closeSelfCheck() },
                    onSyncNow = { vm.syncNowAction() },
                    onBackUp = { vm.backUpNowAction() },
                    history = vm.cloudHistory,
                    onOpenHistory = { vm.openCloudHistory() },
                    onPickHistoryDoc = { vm.pickHistoryDoc(it) },
                    onHistoryBack = { vm.backToHistoryList() },
                    onHistoryClose = { vm.closeCloudHistory() },
                    onRestoreVersion = { vm.restoreHistoryVersion(it) }
                )
            },
            ai = {
                AiCard(
                    state = AiCardState(
                        cloudReady = vm.cloudMode == CloudMode.ON && vm.cloudSignedIn && vm.cloudInitialized,
                        aiMode = vm.aiMode,
                        running = vm.aiRunning,
                        message = vm.aiMessage,
                        waiting = vm.aiWaiting,
                        answered = vm.aiAnswered,
                        appliedToday = vm.aiAppliedToday(),
                        settings = vm.aiSettings,
                        settingsBusy = vm.aiSettingsBusy,
                        settingsMessage = vm.aiSettingsMessage,
                        casesWaiting = vm.aiCasesWaiting
                    ),
                    onToggle = { vm.updateAiMode(it) },
                    onCheck = { vm.runAiJobs() },
                    onReloadSettings = { vm.loadAiSettings() },
                    onSaveSettings = { vm.saveAiSettings(it) },
                    onWriteCasesBuiltIn = { vm.writeCasesBuiltIn() }
                )
            }
        )
    } else if (openOffer != null) {
        SoftwareOfferScreen(
            ledger = vm.ledger,
            offer = openOffer,
            onBack = { vm.openOfferId = null },
            onClock = { vm.updateSoftwareClock(it) },
            onAccept = { vm.acceptSoftwareOffer(openOffer.id) },
            onDecline = { vm.declineSoftwareOffer(openOffer.id) },
            onOpenProject = { projectId ->
                vm.openOfferId = null
                vm.openProjectId = projectId
            }
        )
    } else if (openProject != null) {
        SoftwareProjectScreen(
            ledger = vm.ledger,
            project = openProject,
            onBack = { vm.openProjectId = null },
            onClock = { vm.updateSoftwareClock(it) },
            onStage = { vm.changeProjectStage(openProject.id, it) },
            onAddExpense = { title, amount -> vm.addProjectExpense(openProject.id, title, amount) }
        )
    } else if (openApp != null && openApp.id == SOFTWARE_APP_ID) {
        SoftwareClientsScreen(
            ledger = vm.ledger,
            ratesLoading = vm.ratesLoading,
            ratesMessage = vm.ratesMessage,
            onBack = { vm.openAppId = null },
            onClock = { vm.updateSoftwareClock(it) },
            onRoll = { vm.rollSoftware() },
            onOpenOffer = { vm.openOfferId = it },
            onOpenProject = { vm.openProjectId = it },
            onConvert = { cents, rate, requestId -> vm.convertUsdToNaira(cents, rate, requestId) },
            onRefreshRates = { vm.refreshRates() },
            onSaveRate = { code, value -> vm.saveRate(code, value) },
            onUseLiveRate = { vm.useLiveRate(it) },
            aiOn = vm.aiActive,
            aiStateFor = { n -> vm.aiRollStateForSoftware(n) },
            aiChecking = vm.aiRunning,
            onAiCheck = { vm.runAiJobs() },
            softwareAttempts = vm.softwareAttemptsToday(System.currentTimeMillis())
        )
    } else if (openApp != null && openApp.id == HOSTING_APP_ID) {
        HostingScreen(
            ledger = vm.ledger,
            onBack = { vm.openAppId = null },
            onClock = { vm.updateHostingClock(it) },
            onAdd = { customer, paidNow -> vm.addHostingCustomer(customer, paidNow) },
            onEdit = { vm.updateHostingCustomer(it) },
            onRenew = { vm.renewHostingCustomer(it) },
            onDelete = { vm.deleteHostingCustomer(it) }
        )
    } else if (openApp != null && !openApp.usersLoaded) {
        Stage2LoadingScreen(
            appName = openApp.name,
            failed = vm.stage2LoadFailed == openApp.id,
            onRetry = { vm.ensureAppLoaded(openApp.id) },
            onBack = { vm.openAppId = null }
        )
    } else if (openApp != null) {
        AppDashboardScreen(
            app = openApp,
            onBack = { vm.openAppId = null },
            onSave = { vm.saveApp(it) },
            onDelete = { vm.deleteApp(openApp.id) },
            onRoll = { vm.rollApp(openApp.id) },
            onWithdraw = { vm.withdrawApp(openApp.id) },
            onStartCampaign = { size, startIn, lasts ->
                vm.startCampaign(openApp.id, size, startIn, lasts)
            },
            onStopCampaign = { vm.stopCampaign(openApp.id) },
            onStartAdvert = { name, type, channel, platforms, startIn, lasts ->
                vm.startAdvert(openApp.id, name, type, channel, platforms, startIn, lasts)
            },
            onStopAdvert = { advertId -> vm.stopAdvert(openApp.id, advertId) },
            chargedToCompany = vm.ledger.company.expenses.filter { it.appId == openApp.id },
            onEnableLive = { play, apple, website -> vm.enableLive(openApp.id, play, apple, website) },
            onSetChannels = { play, apple, website -> vm.setChannels(openApp.id, play, apple, website) },
            onSetDeploy = { vm.setDeployTracking(openApp.id, it) },
            onSetStorage = { free, pro, premium, site, verified ->
                vm.setStorageOffer(openApp.id, free, pro, premium, site, verified)
            },
            onAddCompanyExpense = { title, amount -> vm.addAppExpense(openApp.id, title, amount) },
            onAddIncome = { title, amount -> vm.addAppIncome(openApp.id, title, amount) },
            onRenewalIncome = { userId, amount -> vm.recordRenewalIncome(openApp.id, userId, amount) },
            onWithdrawChannel = { channel -> vm.withdrawChannelApp(openApp.id, channel) },
            aiOn = vm.aiActive,
            aiStateFor = { n -> vm.aiRollStateFor(openApp, n) },
            aiChecking = vm.aiRunning,
            onAiCheck = { vm.runAiJobs() },
            onAiRollBuiltIn = { vm.aiRollBuiltIn(openApp.id) },
            extraAdvertPlatforms = vm.extraAdvertPlatformNames(),
            advertPresets = PromoEngine.advertPresets(vm.ledger)
        )
    } else if (openStaff != null) {
        StaffDetailScreen(
            staff = openStaff,
            onBack = { vm.openStaffId = null },
            onSave = { vm.saveStaff(it) },
            onPay = { vm.payStaff(openStaff.id) },
            onDelete = { vm.deleteStaff(openStaff.id) },
            photoFile = { vm.staffImageFile(openStaff.id, it.id) },
            mediaTick = vm.mediaTick,
            photoBusy = vm.photoBusy,
            waitingPhotoIds = vm.pendingPhotoIds,
            onAddPhotos = { vm.addStaffPhotos(openStaff.id, it) },
            onDeletePhoto = { vm.removeStaffPhoto(openStaff.id, it) }
        )
    } else {
        when (vm.openSection) {
            Section.APPS -> AppsScreen(
                ledger = vm.ledger,
                onBack = { vm.openSection = null },
                onOpenApp = { vm.openAppId = it },
                onSave = { vm.saveLedger(it) },
                iconFileFor = { id -> vm.appIconFile(id) },
                iconTick = vm.assetPhotoTick,
                onPickIcon = { id, uri, done -> vm.saveAppIcon(id, uri, done) },
                onDeleteIcon = { id -> vm.deleteAppIcon(id) }
            )
            Section.RENEWALS -> RenewalsScreen(
                ledger = vm.ledger,
                onBack = { vm.openSection = null },
                onRenew = { vm.renew(it) },
                onSave = { vm.saveLedger(it) }
            )
            Section.STAFF -> StaffListScreen(
                ledger = vm.ledger,
                onBack = { vm.openSection = null },
                onOpenStaff = { vm.openStaffId = it },
                onPayAllStaff = { vm.payAllStaff() },
                onSave = { vm.saveLedger(it) }
            )
            Section.COSTS -> CompanyCostsScreen(
                ledger = vm.ledger,
                onBack = { vm.openSection = null },
                onSave = { vm.saveLedger(it) }
            )
            Section.PLAY -> PlayBalanceScreen(
                ledger = vm.ledger,
                onBack = { vm.openSection = null },
                onWithdrawApp = { vm.withdrawApp(it) },
                onWithdrawAll = { vm.withdrawAll() }
            )
            Section.CASES -> CasesScreen(
                ledger = vm.ledger,
                initialTab = vm.casesStartTab,
                onBack = { vm.openSection = null },
                onClock = { vm.updateCasesClock(it) },
                onOpenCase = { vm.openCaseId = it }
            )
            Section.USD -> SoftwareClientsScreen(
                ledger = vm.ledger,
                ratesLoading = vm.ratesLoading,
                ratesMessage = vm.ratesMessage,
                onBack = { vm.openSection = null },
                onClock = { vm.updateSoftwareClock(it) },
                onRoll = { vm.rollSoftware() },
                onOpenOffer = { vm.openOfferId = it },
                onOpenProject = { vm.openProjectId = it },
                onConvert = { cents, rate, requestId -> vm.convertUsdToNaira(cents, rate, requestId) },
                onRefreshRates = { vm.refreshRates() },
                onSaveRate = { code, value -> vm.saveRate(code, value) },
                onUseLiveRate = { vm.useLiveRate(it) },
                usdOnly = true
            )
            Section.APPLE -> ChannelBalanceScreen(
                ledger = vm.ledger,
                channel = Channel.APPLE,
                onBack = { vm.openSection = null },
                onWithdrawApp = { vm.withdrawChannelApp(it, Channel.APPLE) },
                onWithdrawAll = { vm.withdrawChannelAll(Channel.APPLE) }
            )
            Section.PAYSTACK -> ChannelBalanceScreen(
                ledger = vm.ledger,
                channel = Channel.WEBSITE,
                onBack = { vm.openSection = null },
                onWithdrawApp = { vm.withdrawChannelApp(it, Channel.WEBSITE) },
                onWithdrawAll = { vm.withdrawChannelAll(Channel.WEBSITE) }
            )
            Section.DOCS -> DocumentsScreen(
                ledger = vm.ledger,
                photoFile = { vm.assetPhotoFile("doc", it) },
                photoTick = vm.assetPhotoTick,
                onBack = { vm.openSection = null },
                onSave = { vm.saveAssets(it) },
                onPickPhoto = { id, uri, done -> vm.saveAssetPhoto("doc", id, uri, done) },
                onDeletePhoto = { vm.deleteAssetPhoto("doc", it) }
            )
            Section.TOOLS -> EquipmentScreen(
                ledger = vm.ledger,
                photoFile = { id, index -> vm.toolPhotoFile(id, index) },
                photoTick = vm.assetPhotoTick,
                onBack = { vm.openSection = null },
                onSave = { vm.saveAssets(it) },
                onPickPhoto = { id, index, uri, done -> vm.saveToolPhoto(id, index, uri, done) },
                onRemovePhoto = { id, index, count -> vm.removeToolPhoto(id, index, count) },
                onDeletePhotos = { vm.deleteToolPhotos(it) }
            )
            Section.DEPLOY -> DeploySitesScreen(
                ledger = vm.ledger,
                onBack = { vm.openSection = null }
            )
            Section.STORAGE -> CompanyStorageScreen(
                ledger = vm.ledger,
                message = vm.storageMessage,
                onBack = { vm.openSection = null },
                onSetTotal = { mb, confirmed -> vm.setCompanyStorageTotal(mb, confirmed) },
                onSetShare = { id, mb, confirmed -> vm.setAppStorageShare(id, mb, confirmed) },
                onClearMessage = { vm.clearStorageMessage() }
            )
            Section.STORAGE_ROOM -> StorageRoomScreen(
                quiet = inDell,
                ledger = vm.ledger,
                cloud = RoomCloudInfo(
                    on = vm.cloudMode == CloudMode.ON && vm.cloudSignedIn,
                    syncing = vm.cloudSyncing,
                    problem = vm.cloudLastError
                ),
                cloudFeed = vm.storageRoomCloud,
                actions = RoomActions(
                    setTotal = { mb, confirmed -> vm.setCompanyStorageTotal(mb, confirmed) },
                    setShare = { id, mb, confirmed -> vm.setAppStorageShare(id, mb, confirmed) },
                    setOffer = { id, free, pro, premium, verified ->
                        val site = vm.ledger.apps.firstOrNull { it.id == id }?.storageSiteMb ?: 0L
                        vm.setStorageOffer(id, free, pro, premium, site, verified)
                    },
                    setUsers = { id, free, pro, premium -> vm.setManualPlanUsers(id, free, pro, premium) }
                ),
                onCreatePin = { vm.setStoragePin(it) },
                onPullFromCloud = { vm.syncNowAction() },
                onConnectCloud = { vm.openLogin() },
                onBack = {
                    if (BuildConfig.ROOM_ONLY) {
                        // The Storage Room app has no dashboard behind the room, so leaving closes the app.
                        (context as? android.app.Activity)?.finish()
                    } else {
                        vm.openSection = null
                    }
                }
            )
            Section.OUTREACH -> OutreachScreen(
                ledger = vm.ledger,
                aiOn = vm.aiActive,
                aiChecking = vm.aiRunning,
                onCheck = { vm.runAiJobs() },
                onSend = { name, email, subject, body -> vm.sendOutreach(name, email, subject, body) },
                onReply = { id, body -> vm.replyOutreach(id, body) },
                onDelete = { vm.deleteOutreach(it) },
                onRetry = { vm.retryOutreach(it) },
                onBack = { vm.openSection = null }
            )
            Section.AMBASSADORS -> AmbassadorsScreen(
                ledger = vm.ledger,
                platformNames = vm.promoPlatformNames(),
                onBack = { vm.openSection = null },
                onSave = { id, name, platforms, note -> vm.saveAmbassador(id, name, platforms, note) },
                onDelete = { vm.deleteAmbassador(it) }
            )
            Section.PROMO -> PromoStudioScreen(
                ledger = vm.ledger,
                aiOn = vm.aiActive,
                aiChecking = vm.aiRunning,
                onCheck = { vm.runAiJobs() },
                onAdd = { title, brief, length, source, ambassadorId, appIds, channels, startIn ->
                    vm.addPromoVideo(title, brief, length, source, ambassadorId, appIds, channels, startIn)
                },
                onShot = { vm.markPromoShot(it) },
                onGoLive = { vm.goLivePromo(it) },
                onDelete = { vm.deletePromoVideo(it) },
                onRetryScript = { vm.retryPromoScript(it) },
                onBack = { vm.openSection = null }
            )
            Section.SOCIALS -> SocialsScreen(
                ledger = vm.ledger,
                onBack = { vm.openSection = null },
                rollInfoFor = { n -> vm.socialsRollInfo(n) },
                todayKeyFor = { n -> dayKey(vm.socialsNow(n)) },
                aiOn = vm.aiActive,
                aiChecking = vm.aiRunning,
                onAiCheck = { vm.runAiJobs() },
                onAddAccount = { name, handle, display -> vm.addSocialAccount(name, handle, display) },
                deleteBlockFor = { id, n -> vm.socialDeleteBlock(id, n) },
                onDeleteAccount = { id -> vm.deleteSocialAccount(id) },
                onSaveEdits = { vm.saveSocialEdits(it) },
                aiStateFor = { n -> vm.aiRollStateForSocials(n) },
                claudeMessage = vm.aiSocialsMessage,
                fileFor = { id -> vm.socialPhotoFile(id) },
                mediaTick = vm.mediaTick,
                photoBusy = vm.photoBusy,
                waitingPhotoIds = vm.pendingSocialPhotoIds,
                onSetPhoto = { id, uri -> vm.setSocialPhoto(id, uri) },
                onRemovePhoto = { id -> vm.removeSocialPhoto(id) },
                onlyAccountId = vm.socialOnlyId
            )
            null -> GroupDashboardScreen(
                ledger = vm.ledger,
                onOpenSection = {
                    vm.casesStartTab = 0
                    vm.openSection = it
                },
                onOpenLegal = {
                    vm.casesStartTab = 3
                    vm.openSection = Section.CASES
                },
                onOpenCase = { vm.openCaseId = it },
                onClock = { vm.updateCasesClock(it) },
                onOpenSettings = { vm.showSettings = true },
                cloudDot = cloudDotFor(
                    vm.cloudMode,
                    vm.cloudSignedIn,
                    vm.cloudInitialized,
                    vm.cloudStatus,
                    maxOf(vm.cloudPendingChanges, vm.cloudUnsyncedDocs)
                ),
                onOpenApp = { vm.openAppId = it },
                onOpenStaff = { vm.openStaffId = it },
                onSave = { vm.saveLedger(it) },
                onExport = onExport,
                onImport = onImport,
                onOpenDell = openDell
            )
        }
    }
    }
}
