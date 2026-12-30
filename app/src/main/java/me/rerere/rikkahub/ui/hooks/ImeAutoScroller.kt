package me.rerere.rikkahub.ui.hooks

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity

@Composable
fun ImeLazyListAutoScroller(
    lazyListState: LazyListState,
    canFollowTail: () -> Boolean = { true },
) {
    val ime = WindowInsets.ime
    val localDensity = LocalDensity.current
    val followAllowed = androidx.compose.runtime.rememberUpdatedState(canFollowTail)
    LaunchedEffect(lazyListState, localDensity) {
        var previous = ime.getBottom(localDensity)
        var followTail = !lazyListState.canScrollForward
        snapshotFlow { ime.getBottom(localDensity) to lazyListState.canScrollForward }
            .collect { (height, canScrollForward) ->
                if (height == 0) followTail = !canScrollForward
                if (height > previous && followTail && followAllowed.value() && !lazyListState.isScrollInProgress) {
                    val last = lazyListState.layoutInfo.totalItemsCount - 1
                    if (last >= 0) lazyListState.requestScrollToItem(last)
                }
                previous = height
            }
    }
}
