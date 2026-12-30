package app.grocerylist.local

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Written on paper. Both are readable on it: 13:1 and 5:1. */
internal val paperInk = Color(0xFF2B2723)
internal val paperMuted = Color(0xFF6A6055)

/** A sheet with round corners, and the bottom right one folded over. */
private class Sheet(private val corner: Dp, private val curl: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val fold = curl.toPx()
        val whole = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(corner.toPx()))) }
        val gone = Path().apply {
            moveTo(size.width, size.height - fold)
            lineTo(size.width, size.height)
            lineTo(size.width - fold, size.height)
            close()
        }
        Outline.Generic(Path().apply { op(whole, gone, PathOperation.Difference) })
    }
}

/** The paper that a shopping list is written on: warm, a little crumpled, folded once. */
@Composable
internal fun Paper(modifier: Modifier = Modifier, corner: Dp = 12.dp, curl: Dp = 18.dp, content: @Composable BoxScope.() -> Unit) {
    val grain = ImageBitmap.imageResource(R.drawable.paper)
    val brush = remember(grain) { ShaderBrush(ImageShader(grain, TileMode.Mirror, TileMode.Mirror)) }
    val sheet = remember(corner, curl) { Sheet(corner, curl) }
    Box(modifier.shadow(8.dp, sheet, clip = false).clip(sheet).drawBehind {
        drawRect(brush)
        crease()
        foldedCorner(curl.toPx())
    }, content = content)
}

private fun DrawScope.crease() {
    val shade = Color(0xFF5A4628)
    val y = size.height / 2
    drawRect(Brush.verticalGradient(listOf(shade.copy(alpha = 0f), shade.copy(alpha = .12f)), y - 7.dp.toPx(), y), Offset(0f, y - 7.dp.toPx()), Size(size.width, 7.dp.toPx()))
    drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = .7f), Color.White.copy(alpha = 0f)), y, y + 9.dp.toPx()), Offset(0f, y), Size(size.width, 9.dp.toPx()))
}

private fun DrawScope.foldedCorner(fold: Float) {
    val at = Offset(size.width - fold, size.height - fold)
    val round = fold * .4f
    val flap = Path().apply {
        moveTo(at.x + round, at.y)
        lineTo(size.width, at.y)
        lineTo(at.x, size.height)
        lineTo(at.x, at.y + round)
        quadraticTo(at.x, at.y, at.x + round, at.y)
        close()
    }
    drawPath(flap, Brush.linearGradient(listOf(Color(0x59503C14), Color(0x00503C14)), at - Offset(fold * .15f, fold * .15f), at + Offset(fold * .3f, fold * .3f)))
    drawPath(flap, Brush.linearGradient(listOf(Color(0xFFFFFBF1), Color(0xFFD6C9B0)), at, Offset(size.width - fold / 2, size.height - fold / 2)))
}

/** The printed line between the parts of a receipt. */
internal fun Modifier.perforated() = drawBehind {
    drawLine(paperMuted, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
}
