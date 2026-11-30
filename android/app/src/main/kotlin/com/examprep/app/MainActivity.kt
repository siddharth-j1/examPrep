package com.examprep.app

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.examprep.app.ui.ExamPrepAppUi
import com.examprep.app.ui.theme.ExamPrepTheme
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleDebugImport(intent)
        setContent {
            ExamPrepTheme {
                ExamPrepAppUi()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleDebugImport(intent)
    }

    /**
     * Debug builds only: lets the developer import a PDF from the laptop without the system file
     * picker (which ignores injected taps on some phones):
     *   adb push x.pdf /sdcard/Android/data/com.examprep.app/files/
     *   adb shell am start -n com.examprep.app/.MainActivity --es debug_import x.pdf --es folder "PYQ 2026"
     * Only files inside the app's own external files folder are accepted.
     * Re-read an imported PDF (by its name in the app) with the current parser:
     *   adb shell am start -S -n com.examprep.app/.MainActivity --es debug_reread "NEETPG-2024.pdf"
     */
    private fun handleDebugImport(intent: Intent?) {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        intent?.getStringExtra("debug_reread")?.let { container.repository.debugReread(it); return }
        // Open a screen directly, for checking the UI without tapping through it:
        //   adb shell am start -S -n com.examprep.app/.MainActivity --es debug_route "review/2"
        intent?.getStringExtra("debug_route")?.let { container.debugRoute.value = it; return }
        val name = intent?.getStringExtra("debug_import") ?: return
        val dir = getExternalFilesDir(null) ?: return
        val file = File(dir, File(name).name)
        if (file.isFile) container.repository.debugImport(file, intent.getStringExtra("folder") ?: "Debug")
    }
}
