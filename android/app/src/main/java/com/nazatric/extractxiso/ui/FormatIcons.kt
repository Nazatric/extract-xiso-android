package com.nazatric.extractxiso.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.DeployedCode
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.DeployedCode
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import com.nazatric.extractxiso.core.OutputKind

/**
 * Material Symbols (rounded family) for each output target: the filled
 * variant once the tile is selected, the outlined variant otherwise, so a
 * selection reads as an outlined → filled morph rather than a colour swap.
 *
 * Both variants come from `material-icons-extended`, which R8 trims down to
 * exactly these vectors plus the handful of core icons the app uses.
 */
fun formatIcon(kind: OutputKind, selected: Boolean): ImageVector = when (kind) {
    OutputKind.Extract -> if (selected) Icons.Rounded.Unarchive else Icons.Outlined.Unarchive
    OutputKind.Iso -> if (selected) Icons.Rounded.Album else Icons.Outlined.Album
    OutputKind.God -> if (selected) Icons.Rounded.SportsEsports else Icons.Outlined.SportsEsports
    OutputKind.Cci -> if (selected) Icons.Rounded.Compress else Icons.Outlined.Compress
    OutputKind.Cso -> if (selected) Icons.Rounded.Archive else Icons.Outlined.Archive
    OutputKind.Zar -> if (selected) Icons.Rounded.DeployedCode else Icons.Outlined.DeployedCode
}

/**
 * The format tile glyph: outlined → filled crossfade plus a small spring
 * bounce when the tile becomes selected, driven by the expressive motion
 * scheme rather than an instant vector swap.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FormatIcon(kind: OutputKind, selected: Boolean, modifier: Modifier = Modifier) {
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.15f else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "format-icon-scale",
    )
    val enter = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val exit = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    AnimatedContent(
        targetState = selected,
        transitionSpec = { fadeIn(enter) togetherWith fadeOut(exit) },
        label = "format-icon",
    ) { isSelected ->
        Icon(
            imageVector = formatIcon(kind, isSelected),
            contentDescription = null,
            modifier = modifier
                .size(18.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
        )
    }
}
