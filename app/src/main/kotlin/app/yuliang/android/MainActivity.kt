package app.yuliang.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import app.yuliang.android.ui.YuliangViewModel
import app.yuliang.android.ui.navigation.YuliangRootApp

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_OPEN_CAPTURE_QUEUE = "extra_open_capture_queue"
        const val EXTRA_CAPTURE_PENDING_ID = "extra_capture_pending_id"
        const val EXTRA_OPEN_PLANNING_BILLS = "extra_open_planning_bills"
    }

    private val viewModel: YuliangViewModel by viewModels {
        val app = application as YuliangApp
        YuliangViewModel.Factory(
            ledgerRepository = app.ledgerRepository,
            planningRepository = app.planningRepository,
            backupRepository = app.backupRepository,
            importRepository = app.importRepository,
            captureRepository = app.captureRepository,
            capturePreferences = app.capturePreferences,
            themePreferences = app.themePreferences,
            reminderPreferences = app.reminderPreferences,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleShareIntent(intent)
        handleCaptureIntent(intent)
        handleReminderIntent(intent)
        enableEdgeToEdge()
        setContent {
            YuliangRootApp(viewModel = viewModel)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
        handleCaptureIntent(intent)
        handleReminderIntent(intent)
    }

    private fun handleReminderIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(EXTRA_OPEN_PLANNING_BILLS, false)) {
            viewModel.onPlanningBillsEntryRequested()
            intent.removeExtra(EXTRA_OPEN_PLANNING_BILLS)
        }
    }

    private fun handleCaptureIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(EXTRA_OPEN_CAPTURE_QUEUE, false)) {
            val pendingId = intent.getLongExtra(EXTRA_CAPTURE_PENDING_ID, -1L).takeIf { it > 0L }
            viewModel.onCaptureQueueEntryRequested(pendingId)
            intent.removeExtra(EXTRA_OPEN_CAPTURE_QUEUE)
            intent.removeExtra(EXTRA_CAPTURE_PENDING_ID)
        }
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null) return
        val path = intent.getStringExtra(ShareImportActivity.EXTRA_SHARED_IMPORT_PATH)
        val error = intent.getStringExtra(ShareImportActivity.EXTRA_SHARED_IMPORT_ERROR)
        if (!path.isNullOrBlank() || !error.isNullOrBlank()) {
            viewModel.onSharedImportReceived(path = path, error = error)
            intent.removeExtra(ShareImportActivity.EXTRA_SHARED_IMPORT_PATH)
            intent.removeExtra(ShareImportActivity.EXTRA_SHARED_IMPORT_ERROR)
        }
    }
}
