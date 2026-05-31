package cc.trsk.vocageforandroid

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import cc.trsk.vocageforandroid.ui.VocaUiState
import cc.trsk.vocageforandroid.ui.VocaViewModel
import cc.trsk.vocageforandroid.ui.theme.VocageandroidTheme
import kotlinx.coroutines.runBlocking

class MainActivity : ComponentActivity() {
    private val viewModel: VocaViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        viewModel.loadRecentFiles(this)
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

    override fun onDestroy() {
        super.onDestroy()
        if (!isChangingConfigurations) {
            runBlocking {
                viewModel.saveCurrentFile(this@MainActivity)
            }
        }
    }
}
