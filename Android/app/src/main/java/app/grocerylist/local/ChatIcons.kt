package app.grocerylist.local

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Chat piece colors (dark only).
internal val surfaceRaised = Color(0xFF2A2A2A)
internal val ownReactionBg = Color(0xFF4A4A4A)
internal val ownReactionEdge = Color(0xFFCFCAD2)
internal val iconBright = Color(0xFFE8E4EA)
internal val iconMuted = Color(0xFFB0B0B0)

private fun parse(d: String) = PathParser().parsePathString(d).toPath()

private val pathSent = parse("M1.25 6.5 L4.5 9.75 L10.75 2.5")
private val pathSeenA = parse("M1.25 6.5 L4.5 9.75 L10.75 2.5")
private val pathSeenB = parse("M6.25 6.5 L9.5 9.75 L15.75 2.5")
private val pathWaitingHand = parse("M6 3.5 V6.25 L7.75 7.25")

private val pathReply = parse("M9.5 7 4.5 12l5 5M4.5 12H14a5.5 5.5 0 0 1 5.5 5.5V19")
private val pathCopy = parse("M9 9h9.5a1 1 0 0 1 1 1v9.5a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V10a1 1 0 0 1 1-1zM16 5.5v-1a1 1 0 0 0-1-1H4.5a1 1 0 0 0-1 1V15a1 1 0 0 0 1 1h.5")
private val pathEdit = parse("M4.5 19.5l.8-3.9L16.2 4.700a1.600 1.600 0 0 1 2.300 0l.8.8a1.600 1.600 0 0 1 0 2.300L8.400 18.700z M14 7l3 3")
private val pathDelete = parse("M4.500 6.500h15M9.500 6.500v-2h5v2M6.500 6.500l.8 13h9.400l.8-13")
private val pathPaper = parse("M6 3.500h12a1 1 0 0 1 1 1V15l-5.500 5.500H6a1 1 0 0 1-1-1v-15a1 1 0 0 1 1-1zM13.500 20.500V15H19M8.500 8h7M8.500 11.500h4")
private val pathUndo = parse("M8.500 5 4.500 9l4 4M4.500 9H14a5 5 0 0 1 0 10h-4")
private val pathClose = parse("M6.500 6.500l11 11M17.500 6.500l-11 11")
private val pathDown = parse("M6.500 9.500l5.500 5.500 5.500-5.500")
private val pathSend = parse("M12 19V5.500M6 11.500l6-6 6 6")

@Composable
private fun VectorIcon(
    gridW: Float,
    gridH: Float,
    width: Dp,
    height: Dp,
    color: Color,
    strokeWidth: Float = 2f,
    modifier: Modifier = Modifier,
    drawPaths: androidx.compose.ui.graphics.drawscope.DrawScope.(Stroke) -> Unit
) {
    Canvas(modifier.size(width, height)) {
        val sx = size.width / gridW
        val sy = size.height / gridH
        scale(sx, sy, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPaths(Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** 12x12 sp single tick (#B0B0B0) for sent messages. Scales with text size. */
@Composable
internal fun TickSentIcon(modifier: Modifier = Modifier, size: TextUnit = 12.sp, color: Color = iconMuted) {
    val d = with(LocalDensity.current) { size.toDp() }
    VectorIcon(12f, 12f, d, d, color, strokeWidth = 1.5f, modifier = modifier) { stroke ->
        drawPath(pathSent, color, style = stroke)
    }
}

/** 17x12 sp two crossing ticks (#E8E4EA) for seen messages. Scales with text size. */
@Composable
internal fun TickSeenIcon(modifier: Modifier = Modifier, height: TextUnit = 12.sp, color: Color = iconBright) {
    val h = with(LocalDensity.current) { height.toDp() }
    val w = h * (17f / 12f)
    VectorIcon(17f, 12f, w, h, color, strokeWidth = 1.5f, modifier = modifier) { stroke ->
        drawPath(pathSeenA, color, style = stroke)
        drawPath(pathSeenB, color, style = stroke)
    }
}

/** 12x12 sp clock (#B0B0B0) for waiting-to-send messages. Scales with text size. */
@Composable
internal fun WaitingIcon(modifier: Modifier = Modifier, size: TextUnit = 12.sp, color: Color = iconMuted) {
    val d = with(LocalDensity.current) { size.toDp() }
    VectorIcon(12f, 12f, d, d, color, strokeWidth = 1.25f, modifier = modifier) { stroke ->
        drawCircle(color, radius = 4.75f, center = androidx.compose.ui.geometry.Offset(6f, 6f), style = stroke)
        drawPath(pathWaitingHand, color, style = stroke)
    }
}

/** 12x12 sp tick used on the edit-save coral button. */
@Composable
internal fun SaveTickIcon(modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color = Color.Black) {
    VectorIcon(12f, 12f, size, size, color, strokeWidth = 1.5f, modifier = modifier) { stroke ->
        drawPath(pathSent, color, style = stroke)
    }
}

@Composable
internal fun ReplyIcon(modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color = iconBright) =
    VectorIcon(24f, 24f, size, size, color, modifier = modifier) { drawPath(pathReply, color, style = it) }

@Composable
internal fun CopyIcon(modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color = iconBright) =
    VectorIcon(24f, 24f, size, size, color, modifier = modifier) { drawPath(pathCopy, color, style = it) }

@Composable
internal fun EditIcon(modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color = iconBright) =
    VectorIcon(24f, 24f, size, size, color, modifier = modifier) { drawPath(pathEdit, color, style = it) }

@Composable
internal fun DeleteIcon(modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color = iconBright) =
    VectorIcon(24f, 24f, size, size, color, modifier = modifier) { drawPath(pathDelete, color, style = it) }

@Composable
internal fun PaperListIcon(modifier: Modifier = Modifier, size: Dp = 14.dp, color: Color = notice) =
    VectorIcon(24f, 24f, size, size, color, modifier = modifier) { drawPath(pathPaper, color, style = it) }

@Composable
internal fun UndoIcon(modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color = iconBright) =
    VectorIcon(24f, 24f, size, size, color, modifier = modifier) { drawPath(pathUndo, color, style = it) }

@Composable
internal fun CloseIcon(modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color = iconBright) =
    VectorIcon(24f, 24f, size, size, color, modifier = modifier) { drawPath(pathClose, color, style = it) }

@Composable
internal fun DownIcon(modifier: Modifier = Modifier, size: Dp = 22.dp, color: Color = iconBright) =
    VectorIcon(24f, 24f, size, size, color, modifier = modifier) { drawPath(pathDown, color, style = it) }

@Composable
internal fun SendIcon(modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color = Color.Black) =
    VectorIcon(24f, 24f, size, size, color, modifier = modifier) { drawPath(pathSend, color, style = it) }
