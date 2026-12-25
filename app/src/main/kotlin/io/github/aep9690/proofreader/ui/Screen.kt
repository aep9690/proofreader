package io.github.aep9690.proofreader.ui

import androidx.compose.runtime.saveable.Saver

/** A screen of the app. All but [Scan] cover the scan page, which keeps running underneath. */
internal sealed interface Screen {
    /** Where back goes, however the screen was reached; null at the bottom. */
    val parent: Screen?

    data object Scan : Screen {
        override val parent = null
    }

    data object Settings : Screen {
        override val parent = Scan
    }

    data object Todo : Screen {
        override val parent = Settings
    }

    data class Test(
        val experiment: Experiment,
    ) : Screen {
        override val parent get() = Todo
    }

    /** How many times back leads to the scan page. */
    val depth: Int get() = generateSequence(parent) { it.parent }.count()

    companion object {
        /** Remembers the open screen when Android recreates the activity. */
        val Saver: Saver<Screen, String> =
            Saver(
                save = { id(it) },
                restore = { saved -> all().find { id(it) == saved } },
            )

        internal fun all(): List<Screen> = listOf(Scan, Settings, Todo) + Experiment.entries.map(::Test)

        internal fun id(screen: Screen): String =
            when (screen) {
                Scan -> "scan"
                Settings -> "settings"
                Todo -> "todo"
                is Test -> screen.experiment.id
            }
    }
}
