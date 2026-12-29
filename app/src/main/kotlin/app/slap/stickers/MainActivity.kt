package app.slap.stickers

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.slap.stickers.ui.components.SlapAlertDialog
import app.slap.stickers.ui.navigation.SlapNavHost
import app.slap.stickers.ui.share.ShareImportViewModel
import app.slap.stickers.ui.share.ShareIntentParser
import app.slap.stickers.ui.theme.SlapColors
import app.slap.stickers.ui.theme.SlapTheme
import app.slap.stickers.ui.theme.SlapTypography

class MainActivity : ComponentActivity() {

    private val shareImportViewModel: ShareImportViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            handleIncomingShareIntent(intent)
        }
        setContent {
            SlapTheme {
                SlapNavHost(shareImportViewModel = shareImportViewModel)
                CrashLogDialogHost()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun handleIncomingShareIntent(incoming: Intent?) {
        if (incoming != null && ShareIntentParser.isSupportedShareIntent(incoming)) {
            shareImportViewModel.ingestIntent(incoming)
        }
    }
}

@Composable
private fun CrashLogDialogHost() {
    val context = LocalContext.current
    var crashReport by remember { mutableStateOf(CrashLogStore.readLastCrash(context)) }
    var copied by remember { mutableStateOf(false) }

    val reportText = crashReport ?: return
    SlapAlertDialog(
        onDismissRequest = { /* Keep explicit dismiss so user doesn't lose stacktrace accidentally */ },
        titleContentColor = SlapColors.SignalRed,
        textContentColor = SlapColors.InkPrimary,
        title = {
            Text(
                text = "Last Crash Log",
                style = SlapTypography.titleLarge,
                color = SlapColors.SignalRed
            )
        },
        text = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 340.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(SlapColors.Void)
                    .border(1.dp, SlapColors.Hairline, RoundedCornerShape(10.dp))
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(10.dp)
            ) {
                SelectionContainer {
                    Text(
                        text = reportText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = SlapColors.InkPrimary
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("SLAP Crash Log", reportText))
                    copied = true
                }
            ) {
                Text(
                    text = if (copied) "Copied" else "Copy",
                    style = SlapTypography.labelLarge,
                    color = SlapColors.AcidLime
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    CrashLogStore.clearLastCrash(context)
                    crashReport = null
                }
            ) {
                Text(
                    text = "Dismiss & Clear",
                    style = SlapTypography.labelLarge,
                    color = SlapColors.InkMuted
                )
            }
        }
    )
}
