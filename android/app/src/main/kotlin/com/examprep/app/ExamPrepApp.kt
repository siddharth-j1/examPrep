package com.examprep.app

import android.app.Application
import android.content.Context
import com.examprep.app.data.AppDatabase
import com.examprep.app.data.ExamRepository
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class ExamPrepApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(applicationContext)
        container = AppContainer(this)
    }
}

/** Manual dependency wiring; small enough not to need a DI framework. */
class AppContainer(app: Application) {
    private val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.e("ExamPrep", "Background task failed", e) },
    )
    val db: AppDatabase = AppDatabase.build(app)
    val repository = ExamRepository(app, db, appScope)

    /** Debug builds only: a screen to open on launch ("review/2", "edit/40", "pdf/2?page=8"). */
    val debugRoute = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
}

val Context.container: AppContainer
    get() = (applicationContext as ExamPrepApp).container
