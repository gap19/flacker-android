package io.github.gap19.flacker

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import io.github.gap19.flacker.ui.FlackerRoot

class MainActivity : ComponentActivity() {
    companion object {
        const val OPEN_NOW = "open_now"
    }

    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Only handle launch intents once; rotation or theme changes recreate with the same intent.
        if (savedInstanceState == null) handle(intent)
        setContent { FlackerRoot(model) }
        holdFirstFrame()
    }

    private fun holdFirstFrame() {
        val started = android.os.SystemClock.uptimeMillis()
        val content = findViewById<android.view.View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val ready = !model.loading.value || android.os.SystemClock.uptimeMillis() - started > 800
                if (ready) content.viewTreeObserver.removeOnPreDrawListener(this)
                return ready
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(OPEN_NOW, false)) {
            model.open(Screen.Now, CoverOrigin.MINI_PLAYER)
            intent.removeExtra(OPEN_NOW)
            setIntent(intent)
            return
        }
        if (intent.action == Intent.ACTION_VIEW) {
            intent.data?.let { uri ->
                model.openExternalUri(uri)
                setIntent(Intent(Intent.ACTION_MAIN))
            }
        }
    }
}
