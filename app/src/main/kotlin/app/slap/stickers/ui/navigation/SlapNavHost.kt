package app.slap.stickers.ui.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.slap.stickers.model.PackType
import app.slap.stickers.ui.detail.PackDetailScreen
import app.slap.stickers.ui.detail.PackDetailViewModel
import app.slap.stickers.ui.share.ShareImportSheet
import app.slap.stickers.ui.share.ShareImportViewModel
import app.slap.stickers.ui.studio.AnimatedStudioScreen
import app.slap.stickers.ui.studio.AnimatedStudioViewModel
import app.slap.stickers.ui.studio.StaticStudioScreen
import app.slap.stickers.ui.studio.StaticStudioViewModel
import app.slap.stickers.ui.vault.PackVaultScreen
import app.slap.stickers.ui.vault.PackVaultViewModel

object SlapRoutes {
    const val VAULT = "vault"
    const val PACK_DETAIL = "pack/{packId}"
    const val STATIC_STUDIO = "studio/static/{packId}?stickerId={stickerId}&initialMediaPath={initialMediaPath}"
    const val ANIMATED_STUDIO = "studio/animated/{packId}?stickerId={stickerId}&initialMediaPath={initialMediaPath}"

    fun packDetail(packId: String) = "pack/$packId"

    fun studio(
        packId: String,
        type: PackType,
        stickerId: String? = null,
        initialMediaPath: String? = null
    ): String {
        val base = if (type == PackType.ANIMATED) "studio/animated/$packId" else "studio/static/$packId"
        val queryParts = buildList {
            if (!stickerId.isNullOrBlank()) {
                add("stickerId=$stickerId")
            }
            if (!initialMediaPath.isNullOrBlank()) {
                add("initialMediaPath=${Uri.encode(initialMediaPath)}")
            }
        }
        return if (queryParts.isNotEmpty()) "$base?${queryParts.joinToString("&")}" else base
    }
}

@Composable
fun SlapNavHost(
    shareImportViewModel: ShareImportViewModel? = null
) {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = SlapRoutes.VAULT
    ) {
        composable(SlapRoutes.VAULT) {
            val vm: PackVaultViewModel = viewModel()
            PackVaultScreen(
                viewModel = vm,
                onOpenPack = { packId ->
                    navController.navigate(SlapRoutes.packDetail(packId))
                }
            )
        }

        composable(
            route = SlapRoutes.PACK_DETAIL,
            arguments = listOf(navArgument("packId") { type = NavType.StringType })
        ) { entry ->
            val packId = entry.arguments?.getString("packId").orEmpty()
            val vm: PackDetailViewModel = viewModel()
            PackDetailScreen(
                packId = packId,
                viewModel = vm,
                onBack = { navController.navigateUp() },
                onAddSticker = { packType ->
                    navController.navigate(SlapRoutes.studio(packId, packType))
                },
                onEditSticker = { packType, stickerId ->
                    navController.navigate(SlapRoutes.studio(packId, packType, stickerId))
                }
            )
        }

        composable(
            route = SlapRoutes.STATIC_STUDIO,
            arguments = listOf(
                navArgument("packId") { type = NavType.StringType },
                navArgument("stickerId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("initialMediaPath") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { entry ->
            val packId = entry.arguments?.getString("packId").orEmpty()
            val stickerId = entry.arguments?.getString("stickerId")
            val initialMediaPath = entry.arguments?.getString("initialMediaPath")
            val vm: StaticStudioViewModel = viewModel()
            StaticStudioScreen(
                packId = packId,
                stickerId = stickerId,
                viewModel = vm,
                onBack = { navController.navigateUp() },
                onSaved = { navController.navigateUp() },
                initialMediaPath = initialMediaPath
            )
        }

        composable(
            route = SlapRoutes.ANIMATED_STUDIO,
            arguments = listOf(
                navArgument("packId") { type = NavType.StringType },
                navArgument("stickerId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("initialMediaPath") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { entry ->
            val packId = entry.arguments?.getString("packId").orEmpty()
            val stickerId = entry.arguments?.getString("stickerId")
            val initialMediaPath = entry.arguments?.getString("initialMediaPath")
            val vm: AnimatedStudioViewModel = viewModel()
            AnimatedStudioScreen(
                packId = packId,
                stickerId = stickerId,
                viewModel = vm,
                onBack = { navController.navigateUp() },
                onSaved = { navController.navigateUp() },
                initialMediaPath = initialMediaPath
            )
        }
    }

    if (shareImportViewModel != null) {
        ShareImportSheet(
            viewModel = shareImportViewModel,
            onOpenInStudio = { packId, type, cachedFilePath ->
                navController.navigate(SlapRoutes.packDetail(packId)) {
                    popUpTo(SlapRoutes.VAULT) { inclusive = false }
                    launchSingleTop = true
                }
                navController.navigate(
                    SlapRoutes.studio(
                        packId = packId,
                        type = type,
                        initialMediaPath = cachedFilePath
                    )
                )
            },
            onQuickAdded = { packId ->
                navController.navigate(SlapRoutes.packDetail(packId)) {
                    popUpTo(SlapRoutes.VAULT) { inclusive = false }
                    launchSingleTop = true
                }
            }
        )
    }
}
