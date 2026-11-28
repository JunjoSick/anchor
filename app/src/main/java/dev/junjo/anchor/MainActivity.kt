package dev.junjo.anchor

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.junjo.anchor.ui.AnchorTheme
import dev.junjo.anchor.ui.HomeScreen
import dev.junjo.anchor.ui.NotesScreen
import dev.junjo.anchor.ui.RemindersScreen
import dev.junjo.anchor.ui.ScheduleTab

class MainActivity : ComponentActivity() {
    private var openScheduleSignal by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        setContent { AnchorTheme { App(openScheduleSignal) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** Handles legacy Focus shortcuts and direct Schedule opens (e.g. tapping the date on the Today widget). */
    private fun handle(intent: Intent?) {
        when (intent?.action) {
            ACTION_OPEN_FOCUS -> QuickAddActivity.open(this, QuickAddActivity.Kind.FOCUS)
            ACTION_OPEN_SCHEDULE -> openScheduleSignal++
        }
    }

    companion object {
        const val ACTION_OPEN_FOCUS = "dev.junjo.anchor.OPEN_FOCUS"
        const val ACTION_OPEN_SCHEDULE = "dev.junjo.anchor.OPEN_SCHEDULE"
    }
}

private enum class Screen { HOME, SCHEDULE, NOTES }

/** One screen, To-do, with unified Schedule (Agenda | Routines) and All notes cleanly reachable. */
@Composable
private fun App(openScheduleSignal: Int) {
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    var scheduleTab by rememberSaveable { mutableStateOf(ScheduleTab.AGENDA) }
    var handledSignal by rememberSaveable { mutableStateOf(0) }
    if (openScheduleSignal != handledSignal) {
        handledSignal = openScheduleSignal
        scheduleTab = ScheduleTab.AGENDA
        screen = Screen.SCHEDULE
    }

    BackHandler(enabled = screen != Screen.HOME) { screen = Screen.HOME }
    when (screen) {
        Screen.SCHEDULE -> RemindersScreen(onBack = { screen = Screen.HOME }, initialTab = scheduleTab)
        Screen.NOTES -> NotesScreen(onBack = { screen = Screen.HOME })
        Screen.HOME -> HomeScreen(
            onOpenReminders = { scheduleTab = ScheduleTab.AGENDA; screen = Screen.SCHEDULE },
            onOpenNotes = { screen = Screen.NOTES },
        )
    }
}
