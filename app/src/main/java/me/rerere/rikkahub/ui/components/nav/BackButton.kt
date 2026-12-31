package me.rerere.rikkahub.ui.components.nav

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack

@Composable
fun BackButton(modifier: Modifier = Modifier) {
    val navigator = LocalNavController.current
    SoftwareVisualHost {
        RoundBack(navigator::popBackStack, stringResource(R.string.back), modifier)
    }
}
