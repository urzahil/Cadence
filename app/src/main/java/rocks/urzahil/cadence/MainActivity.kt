package rocks.urzahil.cadence

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import rocks.urzahil.cadence.ui.CadenceApp
import rocks.urzahil.cadence.ui.MainViewModel
import rocks.urzahil.cadence.ui.theme.CadenceTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        val container = (application as CadenceApplication).container
        MainViewModel.factory(
            repository = container.repository,
            playbackController = container.playbackController,
            dailyRefreshScheduler = container.dailyRefreshScheduler
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Default styles follow the system light/dark setting, matching CadenceTheme.
        enableEdgeToEdge()

        setContent {
            CadenceTheme {
                CadenceApp(viewModel = viewModel)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Refresh feeds and gPodder when the app returns to the foreground (throttled in the ViewModel).
        viewModel.onAppForegrounded()
    }
}
