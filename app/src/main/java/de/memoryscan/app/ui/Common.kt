package de.memoryscan.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun IconAction(@DrawableRes icon: Int, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(painterResource(icon), contentDescription = description)
    }
}

/** Vier Winkel um eine Fläche, das Erkennungszeichen der App. */
@Composable
fun ScanCorners(color: Color, modifier: Modifier = Modifier, arm: Dp = 18.dp, stroke: Dp = 3.dp) {
    Canvas(modifier) {
        val a = arm.toPx()
        val s = stroke.toPx()
        for (x in listOf(0f, size.width)) for (y in listOf(0f, size.height)) {
            val dx = if (x == 0f) a else -a
            val dy = if (y == 0f) a else -a
            drawLine(color, Offset(x, y), Offset(x + dx, y), s, StrokeCap.Round)
            drawLine(color, Offset(x, y), Offset(x, y + dy), s, StrokeCap.Round)
        }
    }
}
