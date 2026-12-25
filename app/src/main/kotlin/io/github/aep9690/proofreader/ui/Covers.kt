package io.github.aep9690.proofreader.ui

import android.annotation.SuppressLint
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import io.github.aep9690.proofreader.CoreStatus

/**
 * The screens that cover the scan page. A deeper one slides in from the right over the one before,
 * and back slides it out again. Compose skips the movement if animations are off in Android's settings.
 */
@SuppressLint("MemberExtensionConflict") // the member it conflicts with is internal to Compose
@Composable
internal fun Covers(
    screen: Screen,
    todo: TodoState,
    core: CoreStatus,
    onShow: (Screen) -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = screen,
        modifier = modifier.fillMaxSize(),
        transitionSpec = {
            val forward = targetState.depth > initialState.depth
            ContentTransform(
                targetContentEnter = if (forward) slideInHorizontally { it } else EnterTransition.None,
                initialContentExit =
                    if (forward) ExitTransition.KeepUntilTransitionsFinished else slideOutHorizontally { it },
                targetContentZIndex = targetState.depth.toFloat(),
                sizeTransform = null,
            )
        },
        label = "screen",
    ) { shown ->
        // From the screen drawn here, not the current one: a second tap while it leaves does nothing.
        val onBack = { shown.parent?.let(onShow) ?: Unit }
        when (shown) {
            Screen.Scan -> Unit
            Screen.Settings -> SettingsScreen(todo, core, onBack, onTodo = { onShow(Screen.Todo) })
            Screen.Todo -> TodoScreen(todo, onBack, onOpen = { onShow(Screen.Test(it)) })
            is Screen.Test -> TestScreen(todo, shown.experiment, onBack, onStart = { onShow(Screen.Scan) })
        }
    }
}

/** A full screen with a header, opaque to touches as well as to the eye. */
@Composable
internal fun Cover(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxSize()
            .background(Black)
            .pointerInput(Unit) { detectTapGestures {} }
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        BackHeader(title, onBack)
        content()
    }
}
