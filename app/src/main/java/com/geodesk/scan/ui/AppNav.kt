package com.geodesk.scan.ui

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.launch
import com.geodesk.scan.ui.annotate.AnnotateScreen
import com.geodesk.scan.ui.camera.CameraScreen
import com.geodesk.scan.ui.common.BusyDialog
import com.geodesk.scan.ui.document.DocumentScreen
import com.geodesk.scan.ui.edit.PageEditScreen
import com.geodesk.scan.ui.library.LibraryScreen
import com.geodesk.scan.ui.ocr.OcrScreen
import com.geodesk.scan.ui.settings.SettingsScreen
import com.geodesk.scan.ui.share.ShareImportViewModel
import com.geodesk.scan.ui.tools.PdfToolsScreen
import com.geodesk.scan.ui.trash.TrashScreen
import com.geodesk.scan.ui.viewer.PageViewerScreen

@Composable
fun AppNav(shareVm: ShareImportViewModel, shortcut: String? = null, onShortcutHandled: () -> Unit = {}) {
    val nav = rememberNavController()
    val back: () -> Unit = { nav.popBackStack() }
    val openDocument: (Long) -> Unit = { id -> nav.navigate("document/$id") { popUpTo("library") } }

    ShareImportEffects(shareVm, onOpenDocument = openDocument)

    // Home-screen shortcuts: open the camera, or the gallery picker from the library.
    var openGallery by remember { mutableStateOf(false) }
    LaunchedEffect(shortcut) {
        when (shortcut) {
            "scan" -> { nav.popBackStack("library", inclusive = false); nav.navigate("camera/-1?folder=-1") }
            "import" -> { nav.popBackStack("library", inclusive = false); openGallery = true }
        }
        if (shortcut != null) onShortcutHandled()
    }
    NavHost(navController = nav, startDestination = "library") {
        composable("library") {
            LibraryScreen(
                onOpenDocument = { nav.navigate("document/$it") },
                onOpenEditor = { docId, pageId ->
                    nav.navigate("document/$docId")
                    nav.navigate("edit/$pageId")
                },
                onOpenCamera = { folderId -> nav.navigate("camera/-1?folder=${folderId ?: -1}") },
                onOpenTools = { nav.navigate("tools") },
                onOpenTrash = { nav.navigate("trash") },
                onOpenSettings = { nav.navigate("settings") },
                openGallery = openGallery,
                onGalleryOpened = { openGallery = false },
            )
        }
        composable(
            "document/{docId}",
            arguments = listOf(navArgument("docId") { type = NavType.LongType }),
        ) { entry ->
            val docId = entry.arguments!!.getLong("docId")
            DocumentScreen(
                docId = docId,
                onBack = back,
                onEditPage = { nav.navigate("edit/$it") },
                onViewPage = { nav.navigate("view/$docId/$it") },
                onAnnotatePage = { nav.navigate("annotate/$it") },
                onOpenDocument = openDocument,
                onOpenCamera = { nav.navigate("camera/$docId") },
                onOcr = { nav.navigate("ocr/$docId") },
            )
        }
        composable(
            "camera/{docId}?folder={folder}",
            arguments = listOf(
                navArgument("docId") { type = NavType.LongType },
                navArgument("folder") { type = NavType.LongType; defaultValue = -1L },
            ),
        ) { entry ->
            val docId = entry.arguments!!.getLong("docId")
            val folder = entry.arguments!!.getLong("folder").takeIf { it >= 0 }
            CameraScreen(
                docId = docId.takeIf { it >= 0 },
                folderId = folder,
                onBack = back,
                onFinishedNew = { newDocId, singlePageId ->
                    nav.navigate("document/$newDocId") { popUpTo("library") }
                    if (singlePageId != null) nav.navigate("edit/$singlePageId")
                },
            )
        }
        composable(
            "view/{docId}/{pageId}",
            arguments = listOf(
                navArgument("docId") { type = NavType.LongType },
                navArgument("pageId") { type = NavType.LongType },
            ),
        ) { entry ->
            PageViewerScreen(
                docId = entry.arguments!!.getLong("docId"),
                startPageId = entry.arguments!!.getLong("pageId"),
                onBack = back,
                onEdit = { nav.navigate("edit/$it") },
                onAnnotate = { nav.navigate("annotate/$it") },
            )
        }
        composable(
            "edit/{pageId}",
            arguments = listOf(navArgument("pageId") { type = NavType.LongType }),
        ) { entry ->
            val pageId = entry.arguments!!.getLong("pageId")
            PageEditScreen(
                pageId = pageId,
                onBack = back,
                onAnnotate = { nav.navigate("annotate/$pageId") { popUpTo("edit/$pageId") { inclusive = true } } },
            )
        }
        composable(
            "annotate/{pageId}",
            arguments = listOf(navArgument("pageId") { type = NavType.LongType }),
        ) { entry ->
            AnnotateScreen(pageId = entry.arguments!!.getLong("pageId"), onBack = back)
        }
        composable(
            "ocr/{docId}",
            arguments = listOf(navArgument("docId") { type = NavType.LongType }),
        ) { entry ->
            OcrScreen(docId = entry.arguments!!.getLong("docId"), onBack = back)
        }
        composable("tools") { PdfToolsScreen(onBack = back) }
        composable("trash") { TrashScreen(onBack = back) }
        composable("settings") { SettingsScreen(onBack = back) }
    }
}

/** Shows import progress/errors and opens the imported document. */
@Composable
private fun ShareImportEffects(vm: ShareImportViewModel, onOpenDocument: (Long) -> Unit) {
    val context = LocalContext.current
    val open by rememberUpdatedState(onOpenDocument)
    LaunchedEffect(vm) {
        launch {
            vm.errors.collect { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
        }
        vm.openDocument.collect {
            open(it)
            vm.consumed()
        }
    }
    BusyDialog(vm.busy)
}
