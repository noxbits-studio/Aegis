package com.aegis.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

enum class AegisIconType {
    REFRESH,
    PLAY,
    KEY,
    SHIELD,
    CLEAN,
    STAR,
    CLOCK,
    GRID,
    DOWNLOAD,
    UPLOAD,
    SPARKLES,
    BAN,
    EYE_OFF,
    TARGET,
    MOON,
    SUN,
    GLOBE,
    CHEVRON_RIGHT,
    RESET,
    INFO,
    HOME,
    SLIDERS,
    ARCHIVE,
    LOCK,
    COFFEE,
    BELL,
}

// Bentuk yang sama dengan ikon launcher (res/drawable/ic_launcher_foreground.xml)
private const val BRAND_PATH =
    "M966,508 C1024,508 1072,540 1100,588 L1431,1179 C1445,1204 1451,1232 1451,1260 " +
        "C1451,1350 1378,1424 1287,1424 C1235,1424 1191,1402 1160,1367 C1105,1303 1038,1267 966,1267 " +
        "C894,1267 827,1303 772,1367 C741,1402 695,1424 645,1424 C554,1424 481,1350 481,1260 " +
        "C481,1232 488,1204 501,1180 L832,588 C860,540 908,508 966,508 Z " +
        "M966,614 C991,614 1009,628 1021,649 L1334,1214 C1342,1229 1345,1243 1345,1260 " +
        "C1345,1292 1319,1319 1287,1319 C1268,1319 1251,1309 1240,1294 L1008,868 " +
        "C999,852 984,844 966,844 C948,844 933,852 924,868 L692,1294 C681,1309 664,1319 645,1319 " +
        "C613,1319 587,1292 587,1260 C587,1243 591,1230 599,1216 L912,649 C924,628 942,614 966,614 Z " +
        "M692,1297 C766,1213 862,1161 966,1161 C1070,1161 1166,1213 1240,1297"

@Composable
fun AegisBrandMark(modifier: Modifier = Modifier) {
    val markPath = remember { PathParser().parsePathString(BRAND_PATH).toPath() }
    Canvas(modifier = modifier) {
        // 1009 = lebar bentuk, 966 = titik tengahnya
        val s = size.width * 0.78f / 1009f
        val cx = size.width / 2f
        val cy = size.height / 2f

        val brandGradient = Brush.linearGradient(
            colors = listOf(
                Color(0xFF00D4FF),
                Color(0xFF2563EB),
                Color(0xFF4F7CFF),
            ),
            start = Offset(600f, 600f),
            end = Offset(1340f, 1400f),
        )

        withTransform({
            translate(cx - 966f * s, cy - 966f * s)
            scale(s, s, pivot = Offset.Zero)
        }) {
            drawPath(
                path = markPath,
                brush = brandGradient,
                style = Stroke(width = 50f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

@Composable
fun LucideIcon(
    type: AegisIconType,
    tint: Color,
    size: Dp = 18.dp,
    strokeWidthDp: Dp = 2.dp,
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val mirrorForRtl = isRtl && type == AegisIconType.CHEVRON_RIGHT

    Canvas(
        modifier = Modifier
            .size(size)
            .graphicsLayer {
                if (mirrorForRtl) scaleX = -1f
            }
    ) {
        val sw = strokeWidthDp.toPx()
        val u = this.size.width / 24f
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (type) {
            AegisIconType.REFRESH -> {
                drawArc(
                    color = tint,
                    startAngle = -45f,
                    sweepAngle = 290f,
                    useCenter = false,
                    topLeft = Offset(3f * u, 3f * u),
                    size = Size(18f * u, 18f * u),
                    style = stroke,
                )
                val arrow = Path().apply {
                    moveTo(21f * u, 3f * u)
                    lineTo(21f * u, 9f * u)
                    lineTo(15f * u, 9f * u)
                }
                drawPath(arrow, tint, style = stroke)
            }

            AegisIconType.PLAY -> {
                val p = Path().apply {
                    moveTo(6f * u, 4f * u)
                    lineTo(19f * u, 12f * u)
                    lineTo(6f * u, 20f * u)
                    close()
                }
                drawPath(p, tint, style = stroke)
            }

            AegisIconType.KEY -> {
                drawCircle(
                    color = tint,
                    radius = 4.5f * u,
                    center = Offset(7.5f * u, 15.5f * u),
                    style = stroke,
                )
                val p = Path().apply {
                    moveTo(10.8f * u, 12.2f * u)
                    lineTo(20f * u, 3f * u)
                    moveTo(17f * u, 6f * u)
                    lineTo(20f * u, 9f * u)
                    moveTo(14.5f * u, 8.5f * u)
                    lineTo(17f * u, 11f * u)
                }
                drawPath(p, tint, style = stroke)
            }

            AegisIconType.SHIELD -> {
                val p = Path().apply {
                    moveTo(12f * u, 2.5f * u)
                    lineTo(19.5f * u, 5.8f * u)
                    lineTo(19.5f * u, 11.5f * u)
                    cubicTo(19.5f * u, 16.5f * u, 16.2f * u, 19.8f * u, 12f * u, 21.5f * u)
                    cubicTo(7.8f * u, 19.8f * u, 4.5f * u, 16.5f * u, 4.5f * u, 11.5f * u)
                    lineTo(4.5f * u, 5.8f * u)
                    close()
                }
                drawPath(p, tint, style = stroke)
            }

            AegisIconType.CLEAN -> {
                val p = Path().apply {
                    moveTo(4f * u, 12f * u)
                    lineTo(8f * u, 12f * u)
                    lineTo(10.2f * u, 5.5f * u)
                    lineTo(13.8f * u, 18.5f * u)
                    lineTo(16f * u, 12f * u)
                    lineTo(20f * u, 12f * u)
                }
                drawPath(p, tint, style = stroke)
            }

            AegisIconType.STAR -> {
                val p = Path().apply {
                    moveTo(12f * u, 2.8f * u)
                    lineTo(14.8f * u, 8.6f * u)
                    lineTo(21.2f * u, 9.5f * u)
                    lineTo(16.6f * u, 14f * u)
                    lineTo(17.7f * u, 20.4f * u)
                    lineTo(12f * u, 17.4f * u)
                    lineTo(6.3f * u, 20.4f * u)
                    lineTo(7.4f * u, 14f * u)
                    lineTo(2.8f * u, 9.5f * u)
                    lineTo(9.2f * u, 8.6f * u)
                    close()
                }
                drawPath(p, tint, style = stroke)
            }

            AegisIconType.CLOCK -> {
                drawCircle(
                    color = tint,
                    radius = 9f * u,
                    center = Offset(12f * u, 12f * u),
                    style = stroke,
                )
                val p = Path().apply {
                    moveTo(12f * u, 7f * u)
                    lineTo(12f * u, 12f * u)
                    lineTo(15.5f * u, 14f * u)
                }
                drawPath(p, tint, style = stroke)
            }

            AegisIconType.GRID -> {
                val r = CornerRadius(2f * u, 2f * u)
                val boxSize = Size(7f * u, 7f * u)
                drawRoundRect(tint, Offset(3.5f * u, 3.5f * u), boxSize, r, style = stroke)
                drawRoundRect(tint, Offset(13.5f * u, 3.5f * u), boxSize, r, style = stroke)
                drawRoundRect(tint, Offset(3.5f * u, 13.5f * u), boxSize, r, style = stroke)
                drawRoundRect(tint, Offset(13.5f * u, 13.5f * u), boxSize, r, style = stroke)
            }

            AegisIconType.DOWNLOAD -> {
                val p = Path().apply {
                    moveTo(12f * u, 3f * u)
                    lineTo(12f * u, 15f * u)
                    moveTo(7.5f * u, 10.5f * u)
                    lineTo(12f * u, 15f * u)
                    lineTo(16.5f * u, 10.5f * u)
                    moveTo(4.5f * u, 20f * u)
                    lineTo(19.5f * u, 20f * u)
                }
                drawPath(p, tint, style = stroke)
            }

            AegisIconType.UPLOAD -> {
                val p = Path().apply {
                    moveTo(12f * u, 16f * u)
                    lineTo(12f * u, 4f * u)
                    moveTo(7.5f * u, 8.5f * u)
                    lineTo(12f * u, 4f * u)
                    lineTo(16.5f * u, 8.5f * u)
                    moveTo(4.5f * u, 20f * u)
                    lineTo(19.5f * u, 20f * u)
                }
                drawPath(p, tint, style = stroke)
            }

            AegisIconType.SPARKLES -> {
                val p = Path().apply {
                    moveTo(12f * u, 3f * u)
                    lineTo(13.9f * u, 8.6f * u)
                    lineTo(19.5f * u, 10.5f * u)
                    lineTo(13.9f * u, 12.4f * u)
                    lineTo(12f * u, 18f * u)
                    lineTo(10.1f * u, 12.4f * u)
                    lineTo(4.5f * u, 10.5f * u)
                    lineTo(10.1f * u, 8.6f * u)
                    close()
                }
                drawPath(p, tint, style = stroke)
            }

            AegisIconType.BAN -> {
                drawCircle(
                    color = tint,
                    radius = 9f * u,
                    center = Offset(12f * u, 12f * u),
                    style = stroke,
                )
                drawLine(
                    color = tint,
                    start = Offset(5.8f * u, 5.8f * u),
                    end = Offset(18.2f * u, 18.2f * u),
                    strokeWidth = sw,
                    cap = StrokeCap.Round,
                )
            }

            AegisIconType.EYE_OFF -> {
                val p = Path().apply {
                    moveTo(3f * u, 12f * u)
                    cubicTo(5.8f * u, 7f * u, 9f * u, 5.5f * u, 12f * u, 5.5f * u)
                    cubicTo(15f * u, 5.5f * u, 18.2f * u, 7f * u, 21f * u, 12f * u)
                    cubicTo(18.2f * u, 17f * u, 15f * u, 18.5f * u, 12f * u, 18.5f * u)
                    cubicTo(9f * u, 18.5f * u, 5.8f * u, 17f * u, 3f * u, 12f * u)
                    close()
                }
                drawPath(p, tint, style = stroke)
                drawLine(
                    color = tint,
                    start = Offset(4f * u, 4f * u),
                    end = Offset(20f * u, 20f * u),
                    strokeWidth = sw,
                    cap = StrokeCap.Round,
                )
            }

            AegisIconType.TARGET -> {
                drawCircle(tint, radius = 9f * u, center = Offset(12f * u, 12f * u), style = stroke)
                drawCircle(tint, radius = 3.5f * u, center = Offset(12f * u, 12f * u), style = stroke)
            }

            AegisIconType.MOON -> {
                val p = Path().apply {
                    moveTo(20.5f * u, 13.2f * u)
                    cubicTo(19.6f * u, 17.5f * u, 15.8f * u, 20.5f * u, 11.4f * u, 20.5f * u)
                    cubicTo(6.5f * u, 20.5f * u, 2.5f * u, 16.5f * u, 2.5f * u, 11.6f * u)
                    cubicTo(2.5f * u, 7.2f * u, 5.5f * u, 3.4f * u, 9.8f * u, 2.5f * u)
                    cubicTo(8.8f * u, 4.2f * u, 8.4f * u, 6.3f * u, 8.9f * u, 8.4f * u)
                    cubicTo(9.7f * u, 11.8f * u, 12.4f * u, 14.5f * u, 15.8f * u, 15.3f * u)
                    cubicTo(17.5f * u, 15.7f * u, 19.1f * u, 14.8f * u, 20.5f * u, 13.2f * u)
                    close()
                }
                drawPath(p, tint, style = stroke)
            }

            AegisIconType.SUN -> {
                drawCircle(tint, radius = 4.2f * u, center = Offset(12f * u, 12f * u), style = stroke)
                val rays = listOf(
                    Offset(12f * u, 2.5f * u) to Offset(12f * u, 4.8f * u),
                    Offset(12f * u, 19.2f * u) to Offset(12f * u, 21.5f * u),
                    Offset(2.5f * u, 12f * u) to Offset(4.8f * u, 12f * u),
                    Offset(19.2f * u, 12f * u) to Offset(21.5f * u, 12f * u),
                    Offset(5.3f * u, 5.3f * u) to Offset(7f * u, 7f * u),
                    Offset(17f * u, 17f * u) to Offset(18.7f * u, 18.7f * u),
                    Offset(5.3f * u, 18.7f * u) to Offset(7f * u, 17f * u),
                    Offset(17f * u, 7f * u) to Offset(18.7f * u, 5.3f * u),
                )
                for ((s, e) in rays) {
                    drawLine(tint, s, e, strokeWidth = sw, cap = StrokeCap.Round)
                }
            }

            AegisIconType.GLOBE -> {
                drawCircle(
                    color = tint,
                    radius = 9f * u,
                    center = Offset(12f * u, 12f * u),
                    style = stroke,
                )
                drawLine(
                    color = tint,
                    start = Offset(3.2f * u, 12f * u),
                    end = Offset(20.8f * u, 12f * u),
                    strokeWidth = sw,
                    cap = StrokeCap.Round,
                )
                val meridian = Path().apply {
                    addOval(
                        Rect(
                            left = 8.2f * u,
                            top = 3f * u,
                            right = 15.8f * u,
                            bottom = 21f * u,
                        )
                    )
                }
                drawPath(meridian, tint, style = stroke)
            }

            AegisIconType.CHEVRON_RIGHT -> {
                val p = Path().apply {
                    moveTo(9.5f * u, 6.5f * u)
                    lineTo(15f * u, 12f * u)
                    lineTo(9.5f * u, 17.5f * u)
                }
                drawPath(p, tint, style = stroke)
            }

            AegisIconType.RESET -> {
                drawArc(
                    color = tint,
                    startAngle = -140f,
                    sweepAngle = 290f,
                    useCenter = false,
                    topLeft = Offset(3.5f * u, 3.5f * u),
                    size = Size(17f * u, 17f * u),
                    style = stroke,
                )
                val arrow = Path().apply {
                    moveTo(3.5f * u, 4f * u)
                    lineTo(3.5f * u, 9f * u)
                    lineTo(8.5f * u, 9f * u)
                }
                drawPath(arrow, tint, style = stroke)
            }

            AegisIconType.INFO -> {
                drawCircle(
                    color = tint,
                    radius = 9f * u,
                    center = Offset(12f * u, 12f * u),
                    style = stroke,
                )
                drawLine(
                    color = tint,
                    start = Offset(12f * u, 11.2f * u),
                    end = Offset(12f * u, 16.5f * u),
                    strokeWidth = sw,
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = tint,
                    radius = 1.0f * u,
                    center = Offset(12f * u, 7.6f * u),
                )
            }

            AegisIconType.HOME -> {
                val roof = Path().apply {
                    moveTo(3.5f * u, 10.5f * u)
                    lineTo(12f * u, 3.5f * u)
                    lineTo(20.5f * u, 10.5f * u)
                }
                drawPath(roof, tint, style = stroke)
                val body = Path().apply {
                    moveTo(5.5f * u, 9.5f * u)
                    lineTo(5.5f * u, 19.5f * u)
                    lineTo(18.5f * u, 19.5f * u)
                    lineTo(18.5f * u, 9.5f * u)
                }
                drawPath(body, tint, style = stroke)
                val door = Path().apply {
                    moveTo(9.8f * u, 19.5f * u)
                    lineTo(9.8f * u, 14f * u)
                    lineTo(14.2f * u, 14f * u)
                    lineTo(14.2f * u, 19.5f * u)
                }
                drawPath(door, tint, style = stroke)
            }

            AegisIconType.SLIDERS -> {
                drawLine(tint, Offset(4f * u, 6.5f * u), Offset(9.5f * u, 6.5f * u), sw, StrokeCap.Round)
                drawLine(tint, Offset(14.5f * u, 6.5f * u), Offset(20f * u, 6.5f * u), sw, StrokeCap.Round)
                drawCircle(tint, radius = 2.2f * u, center = Offset(12f * u, 6.5f * u), style = stroke)

                drawLine(tint, Offset(4f * u, 12f * u), Offset(14.5f * u, 12f * u), sw, StrokeCap.Round)
                drawLine(tint, Offset(19.5f * u, 12f * u), Offset(20f * u, 12f * u), sw, StrokeCap.Round)
                drawCircle(tint, radius = 2.2f * u, center = Offset(17f * u, 12f * u), style = stroke)

                drawLine(tint, Offset(4f * u, 17.5f * u), Offset(5.5f * u, 17.5f * u), sw, StrokeCap.Round)
                drawLine(tint, Offset(10.5f * u, 17.5f * u), Offset(20f * u, 17.5f * u), sw, StrokeCap.Round)
                drawCircle(tint, radius = 2.2f * u, center = Offset(8f * u, 17.5f * u), style = stroke)
            }

            AegisIconType.ARCHIVE -> {
                val r = CornerRadius(2f * u, 2f * u)
                drawRoundRect(tint, Offset(3f * u, 4f * u), Size(18f * u, 4.5f * u), r, style = stroke)
                val box = Path().apply {
                    moveTo(4.8f * u, 8.5f * u)
                    lineTo(4.8f * u, 19f * u)
                    lineTo(19.2f * u, 19f * u)
                    lineTo(19.2f * u, 8.5f * u)
                }
                drawPath(box, tint, style = stroke)
                drawLine(tint, Offset(9.5f * u, 13f * u), Offset(14.5f * u, 13f * u), sw, StrokeCap.Round)
            }

            AegisIconType.LOCK -> {
                val r = CornerRadius(2.5f * u, 2.5f * u)
                drawRoundRect(tint, Offset(5f * u, 11f * u), Size(14f * u, 9.5f * u), r, style = stroke)
                val shackle = Path().apply {
                    moveTo(8f * u, 11f * u)
                    lineTo(8f * u, 7.5f * u)
                    cubicTo(8f * u, 4.8f * u, 9.8f * u, 3.5f * u, 12f * u, 3.5f * u)
                    cubicTo(14.2f * u, 3.5f * u, 16f * u, 4.8f * u, 16f * u, 7.5f * u)
                    lineTo(16f * u, 11f * u)
                }
                drawPath(shackle, tint, style = stroke)
            }

            AegisIconType.COFFEE -> {
                val cup = Path().apply {
                    moveTo(4f * u, 9f * u)
                    lineTo(16.5f * u, 9f * u)
                    lineTo(16.5f * u, 15.5f * u)
                    cubicTo(16.5f * u, 18.5f * u, 14.3f * u, 20.5f * u, 11.3f * u, 20.5f * u)
                    lineTo(9.2f * u, 20.5f * u)
                    cubicTo(6.2f * u, 20.5f * u, 4f * u, 18.5f * u, 4f * u, 15.5f * u)
                    close()
                }
                drawPath(cup, tint, style = stroke)
                val handle = Path().apply {
                    moveTo(16.5f * u, 10.5f * u)
                    lineTo(18.5f * u, 10.5f * u)
                    cubicTo(20.2f * u, 10.5f * u, 21f * u, 11.6f * u, 21f * u, 13f * u)
                    cubicTo(21f * u, 14.4f * u, 20.2f * u, 15.5f * u, 18.5f * u, 15.5f * u)
                    lineTo(16.5f * u, 15.5f * u)
                }
                drawPath(handle, tint, style = stroke)
                drawLine(tint, Offset(7.5f * u, 3.5f * u), Offset(7.5f * u, 6f * u), sw, StrokeCap.Round)
                drawLine(tint, Offset(11.5f * u, 3.5f * u), Offset(11.5f * u, 6f * u), sw, StrokeCap.Round)
            }

            AegisIconType.BELL -> {
                val bell = Path().apply {
                    moveTo(6f * u, 16f * u)
                    lineTo(6f * u, 10f * u)
                    cubicTo(6f * u, 6.7f * u, 8.7f * u, 4f * u, 12f * u, 4f * u)
                    cubicTo(15.3f * u, 4f * u, 18f * u, 6.7f * u, 18f * u, 10f * u)
                    lineTo(18f * u, 16f * u)
                    lineTo(20f * u, 18f * u)
                    lineTo(4f * u, 18f * u)
                    close()
                }
                drawPath(bell, tint, style = stroke)
                val clapper = Path().apply {
                    moveTo(10f * u, 18.5f * u)
                    cubicTo(10.3f * u, 20.2f * u, 11.1f * u, 21f * u, 12f * u, 21f * u)
                    cubicTo(12.9f * u, 21f * u, 13.7f * u, 20.2f * u, 14f * u, 18.5f * u)
                }
                drawPath(clapper, tint, style = stroke)
            }
        }
    }
}
