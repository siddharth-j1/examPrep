package com.examprep.app.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.examprep.app.container
import com.examprep.app.ui.common.LocalOpenExams
import com.examprep.app.ui.common.LocalQuestionNav
import com.examprep.app.ui.common.QuestionNav
import com.examprep.app.ui.library.EditQuestionScreen
import com.examprep.app.ui.pdf.PdfViewerScreen
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import com.examprep.app.ui.exams.ExamSetupScreen
import com.examprep.app.ui.exams.ExamsScreen
import com.examprep.app.ui.exams.FirstRunSetup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.examprep.app.ui.library.FolderScreen
import com.examprep.app.ui.library.LibraryScreen
import com.examprep.app.ui.library.ReviewScreen
import com.examprep.app.ui.practice.PracticeScreen
import com.examprep.app.ui.reports.ReportsScreen
import com.examprep.app.ui.search.SearchScreen
import com.examprep.app.ui.test.ResultsScreen
import com.examprep.app.ui.test.TestRunnerScreen
import com.examprep.app.ui.test.TestSetupScreen

private enum class Tab(val route: String, val label: String, val icon: ImageVector) {
    PRACTICE("practice", "Practice", Icons.Filled.Home),
    TEST("test", "Test", Icons.Filled.PlayArrow),
    SEARCH("search", "Search", Icons.Filled.Search),
    REPORTS("reports", "Reports", Icons.Filled.DateRange),
    LIBRARY("library", "Library", Icons.AutoMirrored.Filled.List),
}

private fun tabFor(route: String?): Tab? = when {
    route == null -> null
    route.startsWith("practice") -> Tab.PRACTICE
    route.startsWith("test") || route.startsWith("run/") -> Tab.TEST
    route.startsWith("search") -> Tab.SEARCH
    route.startsWith("reports") || route.startsWith("results/") -> Tab.REPORTS
    route.startsWith("exam") -> null
    else -> Tab.LIBRARY
}

@Composable
fun ExamPrepAppUi() {
    // No exams yet (fresh install, or the last exam was deleted): first-launch setup instead of the app.
    val repo = LocalContext.current.container.repository
    val exams by repo.exams.collectAsStateWithLifecycle()
    when {
        exams == null -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
            CircularProgressIndicator() // first launch creates the database: can take a few seconds
        }
        exams!!.isEmpty() -> FirstRunSetup()
        else -> MainApp()
    }
}

@Composable
private fun MainApp() {
    val nav = rememberNavController()
    val container = LocalContext.current.container
    val debugRoute by container.debugRoute.collectAsStateWithLifecycle()
    LaunchedEffect(debugRoute) {
        debugRoute?.let { runCatching { nav.navigate(it) }; container.debugRoute.value = null }
    }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val current = tabFor(route)
    // A running test gets the whole screen.
    val showNav = route?.startsWith("run/") != true
    val wide = LocalConfiguration.current.screenWidthDp >= 600

    fun open(tab: Tab) = nav.navigate(tab.route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    if (wide) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Row(Modifier.fillMaxSize()) {
                if (showNav) {
                    NavigationRail {
                        Tab.entries.forEach { tab ->
                            NavigationRailItem(
                                selected = tab == current,
                                onClick = { open(tab) },
                                icon = { Icon(tab.icon, null) },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }
                Box(Modifier.weight(1f).windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))) {
                    AppNavHost(nav)
                }
            }
        }
    } else {
        Scaffold(
            bottomBar = {
                if (showNav) {
                    NavigationBar {
                        Tab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = tab == current,
                                onClick = { open(tab) },
                                icon = { Icon(tab.icon, null) },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }
            },
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
        ) { padding ->
            Column(Modifier.padding(padding)) { AppNavHost(nav) }
        }
    }
}

@Composable
private fun AppNavHost(nav: NavHostController) {
    val questionNav = remember(nav) {
        QuestionNav(
            edit = { id -> nav.navigate("edit/$id") },
            openPdf = { docId, page -> nav.navigate("pdf/$docId?page=$page") },
        )
    }
    CompositionLocalProvider(
        LocalOpenExams provides { nav.navigate("exams") { launchSingleTop = true } },
        LocalQuestionNav provides questionNav,
    ) {
        AppRoutes(nav)
    }
}

@Composable
private fun AppRoutes(nav: NavHostController) {
    val idArg = listOf(navArgument("id") { type = NavType.LongType })
    fun openTab(route: String) = nav.navigate(route) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
    }
    NavHost(nav, startDestination = Tab.PRACTICE.route) {
        composable(Tab.PRACTICE.route) { PracticeScreen() }
        // "test" or "test?topic=bones" (from Search).
        composable(
            "${Tab.TEST.route}?topic={topic}",
            listOf(navArgument("topic") { type = NavType.StringType; nullable = true; defaultValue = null }),
        ) { e ->
            TestSetupScreen(initialTopic = e.arguments?.getString("topic"), onStart = { id -> nav.navigate("run/$id") })
        }
        composable("run/{id}", idArg) { e ->
            TestRunnerScreen(
                sessionId = e.arguments!!.getLong("id"),
                onFinished = { id -> nav.navigate("results/$id") { popUpTo("run/{id}") { inclusive = true } } },
                onExit = { nav.popBackStack() },
            )
        }
        composable("results/{id}", idArg) { e ->
            ResultsScreen(sessionId = e.arguments!!.getLong("id"), onDone = { nav.popBackStack() })
        }
        composable(Tab.SEARCH.route) {
            SearchScreen(
                onPractise = { openTab(Tab.PRACTICE.route) },
                onTest = { topic -> nav.navigate("${Tab.TEST.route}?topic=${Uri.encode(topic)}") { launchSingleTop = true } },
            )
        }
        composable(Tab.REPORTS.route) { ReportsScreen(onOpenTest = { nav.navigate("results/$it") }) }
        composable(Tab.LIBRARY.route) { LibraryScreen(onOpenFolder = { nav.navigate("folder/$it") }) }
        composable("exams") {
            ExamsScreen(
                onBack = { nav.popBackStack() },
                onAdd = { nav.navigate("exam/new") },
                onEdit = { nav.navigate("exam/edit/$it") },
            )
        }
        composable("exam/new") {
            ExamSetupScreen(editId = null, firstRun = false, onDone = { nav.popBackStack("exams", inclusive = true) }, onCancel = { nav.popBackStack() })
        }
        composable("exam/edit/{id}", idArg) { e ->
            ExamSetupScreen(editId = e.arguments!!.getLong("id"), firstRun = false, onDone = { nav.popBackStack() }, onCancel = { nav.popBackStack() })
        }
        composable("folder/{id}", idArg) { e ->
            FolderScreen(
                folderId = e.arguments!!.getLong("id"),
                onBack = { nav.popBackStack() },
                onReview = { nav.navigate("review/$it") },
                onOpenPdf = { nav.navigate("pdf/$it?page=1") },
            )
        }
        composable("review/{id}", idArg) { e ->
            ReviewScreen(
                docId = e.arguments!!.getLong("id"),
                onBack = { nav.popBackStack() },
                onEdit = { nav.navigate("edit/$it") },
                onOpenPdf = { docId, page -> nav.navigate("pdf/$docId?page=$page") },
            )
        }
        composable("edit/{id}", idArg) { e ->
            EditQuestionScreen(
                questionId = e.arguments!!.getLong("id"),
                onBack = { nav.popBackStack() },
                onOpenPdf = { docId, page -> nav.navigate("pdf/$docId?page=$page") },
            )
        }
        composable(
            "pdf/{id}?page={page}",
            listOf(navArgument("id") { type = NavType.LongType }, navArgument("page") { type = NavType.IntType; defaultValue = 1 }),
        ) { e ->
            PdfViewerScreen(docId = e.arguments!!.getLong("id"), initialPage = e.arguments!!.getInt("page"), onBack = { nav.popBackStack() })
        }
    }
}
