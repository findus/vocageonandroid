package cc.trsk.vocageforandroid

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import cc.trsk.vocageforandroid.ui.VocaUiState
import cc.trsk.vocageforandroid.ui.VocaViewModel
import cc.trsk.vocageforandroid.ui.theme.VocageandroidTheme
import cc.trsk.vocageforandroid.widget.DueWidget
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class MainActivity : ComponentActivity() {
    private val viewModel: VocaViewModel by viewModels()

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* permission result — notifications will work or not, silently */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        createNotificationChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        viewModel.loadRecentFiles(this)
        lifecycleScope.launch {
            viewModel.recentFiles.collect { files ->
                NotificationScheduler.scheduleAll(this@MainActivity, files)
                // Every list change follows a cache write (read, save, add, remove).
                DueWidget.refresh(this@MainActivity)
            }
        }
        setContent {
            VocageandroidTheme {
                val uiState by viewModel.uiState.collectAsState()
                when (uiState) {
                    is VocaUiState.FileSelection -> FileSelectionScreen(viewModel)
                    is VocaUiState.Learning -> LearningScreen(viewModel)
                    is VocaUiState.Settings -> SettingsScreen(viewModel)
                }
            }
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            NotificationReceiver.CHANNEL_ID,
            "Vocabulary Due",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Notifies when vocabulary words are due for review"
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!isChangingConfigurations) {
            runBlocking {
                viewModel.saveCurrentFile(this@MainActivity)
            }
        }
    }
}
