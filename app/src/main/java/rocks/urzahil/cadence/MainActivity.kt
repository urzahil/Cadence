package rocks.urzahil.cadence

import android.app.SearchManager
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import rocks.urzahil.cadence.playback.MediaLibraryTree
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
        // Not on recreation (rotation): the request was handled when the activity first got it.
        if (savedInstanceState == null) playFromSearch(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        playFromSearch(intent)
    }

    /**
     * A voice request such as "play <show> on Cadence": plays what Android Auto's voice search
     * would (see [MediaLibraryTree.search]). Nothing happens when nothing matches.
     */
    private fun playFromSearch(intent: Intent?) {
        if (intent?.action != MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return
        val query = intent.getStringExtra(SearchManager.QUERY)
        val container = (application as CadenceApplication).container
        lifecycleScope.launch {
            val guid = MediaLibraryTree(applicationContext, container.repository).search(query) ?: return@launch
            val episode = container.repository.getEpisodeWithPodcast(guid) ?: return@launch
            container.playbackController.playEpisode(episode)
        }
    }

    override fun onStart() {
        super.onStart()
        // Refresh feeds and gPodder when the app returns to the foreground (throttled in the ViewModel).
        viewModel.onAppForegrounded()
    }
}
