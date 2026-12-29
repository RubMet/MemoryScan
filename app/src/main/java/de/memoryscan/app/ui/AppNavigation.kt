package de.memoryscan.app.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import de.memoryscan.app.data.PhotoType
import de.memoryscan.app.ui.camera.CameraScreen
import de.memoryscan.app.ui.editor.EditorScreen
import de.memoryscan.app.ui.editor.EditorSource
import de.memoryscan.app.ui.gallery.GalleryScreen
import de.memoryscan.app.ui.home.HomeScreen
import de.memoryscan.app.ui.settings.SettingsScreen

private const val SAVED = "saved"

@Composable
fun AppNavigation() {
    val nav = rememberNavController()
    // Schnelles Doppeltippen soll keinen Bildschirm zu viel schließen.
    val back: () -> Unit = remember(nav) { { if (nav.previousBackStackEntry != null) nav.popBackStack() } }

    NavHost(nav, startDestination = "home") {
        composable("home") {
            HomeScreen(
                onSingleScan = { nav.open("camera/false") },
                onMassScan = { nav.open("camera/true") },
                onSettings = { nav.open("settings") },
                onGallery = { nav.open("gallery") },
            )
        }
        composable(
            "camera/{mass}",
            arguments = listOf(navArgument("mass") { type = NavType.BoolType }),
        ) { entry ->
            val saved by entry.savedStateHandle.getStateFlow(SAVED, false).collectAsStateWithLifecycle()
            CameraScreen(
                massScan = entry.arguments?.getBoolean("mass") == true,
                justSaved = saved,
                onSavedShown = { entry.savedStateHandle[SAVED] = false },
                onBack = back,
                onCaptured = { file, type -> nav.open("editor?file=${Uri.encode(file.path)}&type=${type.name}") },
            )
        }
        composable(
            "editor?file={file}&scan={scan}&image={image}&type={type}",
            arguments = listOf("file", "scan", "image", "type").map {
                navArgument(it) {
                    type = NavType.StringType
                    nullable = true
                }
            },
        ) { entry ->
            val args = entry.arguments
            EditorScreen(
                source = EditorSource(
                    file = args?.getString("file"),
                    scanId = args?.getString("scan")?.toLongOrNull(),
                    imageUri = args?.getString("image"),
                ),
                photoType = args?.getString("type")?.let(PhotoType::valueOf),
                onClose = back,
                onSaved = {
                    nav.previousBackStackEntry?.savedStateHandle?.set(SAVED, true)
                    back()
                },
            )
        }
        composable("gallery") {
            GalleryScreen(
                onBack = back,
                onReview = { scanId -> nav.open("editor?scan=$scanId") },
                onEdit = { uri -> nav.open("editor?image=${Uri.encode(uri.toString())}") },
            )
        }
        composable("settings") { SettingsScreen(onBack = back) }
    }
}

private fun NavHostController.open(route: String) = navigate(route) { launchSingleTop = true }
