package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.RahmaStoriesScreen
import com.example.ui.StoriesViewModel
import com.example.ui.theme.RahmaStoriesTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    private data class IncomingShareEvent(
        val id: Long,
        val payload: String,
    )

    private val incomingShareFlow = MutableStateFlow<IncomingShareEvent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        if (savedInstanceState == null) {
            dispatchIncomingIntent(intent)
        }

        setContent {
            RahmaStoriesTheme(darkTheme = true) {
                val storiesViewModel: StoriesViewModel = viewModel()
                val pendingShare by incomingShareFlow.collectAsState()

                LaunchedEffect(pendingShare?.id) {
                    val event = pendingShare ?: return@LaunchedEffect
                    incomingShareFlow.value = null
                    storiesViewModel.handleIncomingSharedInput(event.payload)
                }

                RahmaStoriesScreen(viewModel = storiesViewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dispatchIncomingIntent(intent)
    }

    private fun dispatchIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val extractedText = when (intent.action) {
            Intent.ACTION_SEND -> {
                val body = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
                val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
                when {
                    body.isNotBlank() -> body
                    subject.isNotBlank() -> subject
                    else -> null
                }
            }

            Intent.ACTION_VIEW -> {
                intent.dataString?.trim()?.takeIf { it.isNotBlank() }
            }

            else -> null
        }

        if (!extractedText.isNullOrBlank()) {
            incomingShareFlow.value = IncomingShareEvent(
                id = System.nanoTime(),
                payload = extractedText,
            )
            // Clear action so a subsequent recreation won't replay the same share intent
            intent.action = Intent.ACTION_MAIN
        }
    }
}
