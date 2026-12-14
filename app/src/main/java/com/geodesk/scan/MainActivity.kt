package com.geodesk.scan

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.geodesk.scan.ui.AppNav
import com.geodesk.scan.ui.common.LocalRepository
import com.geodesk.scan.ui.share.ShareImportViewModel
import com.geodesk.scan.ui.theme.ScanTheme

class MainActivity : ComponentActivity() {
    private lateinit var shareVm: ShareImportViewModel
    /** Home-screen shortcut waiting to be handled by the UI: "scan" or "import". */
    private val shortcut = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repo = (application as ScanApp).repository
        shareVm = ViewModelProvider(
            this,
            viewModelFactory { initializer { ShareImportViewModel(repo) } },
        )[ShareImportViewModel::class.java]
        // Only on a fresh start: after rotation the import is already running in the ViewModel.
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            ScanTheme {
                CompositionLocalProvider(LocalRepository provides repo) {
                    AppNav(shareVm, shortcut.value) { shortcut.value = null }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            ACTION_SCAN -> { shortcut.value = "scan"; return }
            ACTION_IMPORT -> { shortcut.value = "import"; return }
        }
        val uris = when (intent?.action) {
            Intent.ACTION_SEND ->
                listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            else -> emptyList()
        }
        shareVm.import(uris)
    }

    companion object {
        const val ACTION_SCAN = "com.geodesk.scan.action.SCAN"
        const val ACTION_IMPORT = "com.geodesk.scan.action.IMPORT"
    }
}
