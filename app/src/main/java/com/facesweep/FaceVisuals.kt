package com.facesweep

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** One live frame of the detected face, in the same normalised frame as the preview (x, y, z triplets). */
class LiveFace(val points: FloatArray, val yaw: Float, val width: Float)

// ---------------------------------------------------------------------------------------------
// Procedural 3D head: a dot mesh on a sculpted ellipsoid, used on Home, the practice guide and
// empty states. About 900 points, transformed on the CPU each frame; no textures, no GL context.
// ---------------------------------------------------------------------------------------------

private const val ROWS = 34
private const val COLS = 48
private const val AXIS_COL = COLS / 2

/** Sculpted head surface: positions (x, y, z) then unit normals (nx, ny, nz) for each grid point. */
private val HeadMesh: Pair<FloatArray, FloatArray> by lazy {
    fun g(t: Double) = exp(-t * t)
    fun surface(phi: Double, theta: Double): DoubleArray {
        val x0 = sin(theta) * cos(phi)
        val y0 = sin(phi)
        val z0 = cos(theta) * cos(phi)
        val jaw = when {
            y0 > .26 -> 1 - .56 * ((y0 - .26) / .74).pow(1.05)
            y0 < -.2 -> 1 - .1 * ((-.2 - y0) / .8)
            else -> 1.0
        }
        val fx = x0 * .8 * jaw
        val fy = if (y0 > 0) y0 * 1.1 else y0 * 1.02
        var z = z0 * .84 * (.5 + .5 * jaw)
        val front = maxOf(0.0, z0).pow(.5)
        var d = .26 * g(fx / .085) * g((fy - .14) / .21)
        d += .08 * g(fx / .07) * g((fy - .3) / .07)
        d -= .16 * g((abs(fx) - .27) / .11) * g((fy + .1) / .075)
        d += .06 * g(fx / .42) * g((fy + .25) / .06)
        d += .05 * g((abs(fx) - .42) / .15) * g((fy - .1) / .14)
        d += .06 * g(fx / .18) * g((fy - .55) / .055)
        d -= .03 * g(fx / .2) * g((fy - .66) / .04)
        d += .05 * g(fx / .17) * g((fy - .86) / .08)
        z += d * front
        return doubleArrayOf(fx, fy, z)
    }
    val points = FloatArray(ROWS * COLS * 3)
    val normals = FloatArray(ROWS * COLS * 3)
    val phiStep = 2.55 / (ROWS - 1)
    val thetaStep = 2 * PI / COLS
    for (r in 0 until ROWS) {
        val phi = -1.38 + r * phiStep
        for (c in 0 until COLS) {
            val theta = -PI + c * thetaStep
            val p = surface(phi, theta)
            val a = surface(phi, theta + .02); val b = surface(phi + .02, theta)
            val ux = a[0] - p[0]; val uy = a[1] - p[1]; val uz = a[2] - p[2]
            val vx = b[0] - p[0]; val vy = b[1] - p[1]; val vz = b[2] - p[2]
            var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
            val len = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-9)
            nx /= len; ny /= len; nz /= len
            // Point the normal outward (away from the head centre).
            if (nx * p[0] + ny * p[1] + nz * p[2] < 0) { nx = -nx; ny = -ny; nz = -nz }
            val i = (r * COLS + c) * 3
            points[i] = p[0].toFloat(); points[i + 1] = p[1].toFloat(); points[i + 2] = p[2].toFloat()
            normals[i] = nx.toFloat(); normals[i + 1] = ny.toFloat(); normals[i + 2] = nz.toFloat()
        }
    }
    points to normals
}

/** Scratch size for [drawDotHead]: screen x, y, depth and light for every mesh point. */
const val HEAD_SCRATCH = ROWS * COLS * 4

/**
 * Draws the dot head turned by [yaw] degrees (positive turns the nose to the viewer's right).
 * [light] in -1..1 moves the apricot ring light from the viewer's left to right. Each dot is lit by
 * its surface normal, so the brow, eye sockets, nose and jaw read in relief. The nose-line meridian
 * is the centre axis the sweep follows.
 */
fun DrawScope.drawDotHead(yaw: Float, pitch: Float, center: Offset, radius: Float, base: Color,
    glow: Color, light: Float, axis: Color?, scratch: FloatArray) {
    val a = Math.toRadians(yaw.toDouble())
    val b = Math.toRadians(pitch.toDouble())
    val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
    val cb = cos(b).toFloat(); val sb = sin(b).toFloat()
    val (mesh, normals) = HeadMesh
    // Light from the front, a little above, swung toward the side given by [light].
    var lx = light * 1.1f; var ly = -.5f; var lz = .8f
    val ll = kotlin.math.sqrt(lx * lx + ly * ly + lz * lz); lx /= ll; ly /= ll; lz /= ll
    for (i in 0 until ROWS * COLS) {
        val x = mesh[i * 3]; val y = mesh[i * 3 + 1]; val z = mesh[i * 3 + 2]
        val x1 = x * ca + z * sa
        val z1 = -x * sa + z * ca
        val y2 = y * cb - z1 * sb
        val z2 = y * sb + z1 * cb
        val nx = normals[i * 3]; val ny = normals[i * 3 + 1]; val nz = normals[i * 3 + 2]
        val nx1 = nx * ca + nz * sa
        val nz1 = -nx * sa + nz * ca
        val ny2 = ny * cb - nz1 * sb
        val nz2 = ny * sb + nz1 * cb
        val f = 3.4f / (3.4f - z2)
        scratch[i * 4] = center.x + x1 * f * radius
        scratch[i * 4 + 1] = center.y + y2 * f * radius
        scratch[i * 4 + 2] = nz2
        scratch[i * 4 + 3] = (nx1 * lx + ny2 * ly + nz2 * lz).coerceIn(0f, 1f)
    }
    val dot = 1.dp.toPx()
    for (r in 1 until ROWS - 1 step 2) for (c in 0 until COLS) {
        val i = r * COLS + c
        val j = r * COLS + (c + 1) % COLS
        if (scratch[i * 4 + 2] > .1f && scratch[j * 4 + 2] > .1f) {
            drawLine(base.copy(alpha = .04f + .1f * scratch[i * 4 + 2]), Offset(scratch[i * 4], scratch[i * 4 + 1]),
                Offset(scratch[j * 4], scratch[j * 4 + 1]), dot * .6f)
        }
    }
    for (i in 0 until ROWS * COLS) {
        val facing = scratch[i * 4 + 2]
        if (facing < -.15f) continue
        val lit = scratch[i * 4 + 3]
        val edge = ((facing + .15f) / .5f).coerceIn(0f, 1f)
        val color = lerp(base, glow, lit.pow(2.4f))
        drawCircle(color.copy(alpha = edge * (.18f + .82f * lit)), dot * (.5f + 1.35f * lit),
            Offset(scratch[i * 4], scratch[i * 4 + 1]))
    }
    if (axis != null) {
        val path = Path()
        var open = false
        for (r in 0 until ROWS) {
            val i = r * COLS + AXIS_COL
            if (scratch[i * 4 + 2] < .05f) { open = false; continue }
            if (!open) path.moveTo(scratch[i * 4], scratch[i * 4 + 1]) else path.lineTo(scratch[i * 4], scratch[i * 4 + 1])
            open = true
        }
        drawPath(path, axis, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))))
    }
}

/** A dot head that drifts slowly through the left, front and right views the sweep captures. */
@Composable
fun DotHead(modifier: Modifier, yaw: Float? = null, axis: Color? = Fs.Glow, base: Color = Fs.Muted,
    entrance: Float = 1f) {
    val reduce = LocalReduceMotion.current
    val scratch = remember { FloatArray(HEAD_SCRATCH) }
    val drift: State<Float> = if (yaw == null && !reduce) {
        rememberInfiniteTransition(label = "head").animateFloat(0f, 1f,
            infiniteRepeatable(tween(9000, easing = LinearEasing)), label = "drift")
    } else remember { mutableFloatStateOf(.25f) }
    val turned = yaw ?: (34f * sin(drift.value * 2 * PI).toFloat())
    Canvas(modifier) {
        val radius = minOf(size.width, size.height) * .36f * (.86f + .14f * entrance)
        val center = Offset(size.width / 2, size.height * .5f)
        drawCircle(Brush.radialGradient(listOf(Fs.Glow.copy(alpha = .16f * entrance), Color.Transparent),
            center + Offset(turned / 40f * radius * .5f, 0f), radius * 1.5f), radius * 1.5f,
            center + Offset(turned / 40f * radius * .5f, 0f))
        drawDotHead(turned + (1 - entrance) * -70f, -6f + 4f * sin(drift.value * 4 * PI).toFloat(),
            center, radius, base, Fs.Glow, .75f + turned / 120f,
            axis?.copy(alpha = axis.alpha * entrance), scratch)
    }
}

// ---------------------------------------------------------------------------------------------
// Live camera overlay
// ---------------------------------------------------------------------------------------------

private val FaceOval = intArrayOf(10, 338, 297, 332, 284, 251, 389, 356, 454, 323, 361, 288, 397, 365, 379,
    378, 400, 377, 152, 148, 176, 149, 150, 136, 172, 58, 132, 93, 234, 127, 162, 21, 54, 103, 67, 109)
private val MidLine = intArrayOf(10, 151, 9, 8, 168, 6, 197, 195, 5, 4, 1, 19, 94, 2, 164, 0, 17, 18, 200,
    199, 175, 152)

/** Draws the detected face as a depth-shaded dot mesh, its real outline and its centre axis. */
fun DrawScope.drawLiveFace(face: LiveFace, outline: Color) {
    val p = face.points
    val count = p.size / 3
    val dot = 1.dp.toPx()
    for (i in 0 until count step 2) {
        val depth = (.5f - p[i * 3 + 2] * 9f).coerceIn(0f, 1f)
        drawCircle(Fs.Ink.copy(alpha = .08f + .32f * depth), dot * (.6f + .6f * depth),
            Offset(p[i * 3] * size.width, p[i * 3 + 1] * size.height))
    }
    fun pathOf(indices: IntArray, close: Boolean) = Path().apply {
        indices.forEachIndexed { n, i ->
            if (i >= count) return@forEachIndexed
            val x = p[i * 3] * size.width
            val y = p[i * 3 + 1] * size.height
            if (n == 0) moveTo(x, y) else lineTo(x, y)
        }
        if (close) close()
    }
    val oval = pathOf(FaceOval, true)
    drawPath(oval, Color.Black.copy(alpha = .45f), style = Stroke(5.dp.toPx()))
    drawPath(oval, outline, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    drawPath(pathOf(MidLine, false), outline.copy(alpha = .9f), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
}

/**
 * Template outline shown before a face is found. [push] is -1 (move closer: rings rush inward,
 * like the face coming toward the lens), +1 (move back: rings spread outward) or 0 (rest).
 */
fun DrawScope.drawDepthGuide(box: FaceBox, color: Color, push: Float, phase: Float) {
    fun oval(scale: Float, alpha: Float, width: Float) {
        val w = box.width * size.width * scale
        val h = box.height * size.height * scale
        val left = box.centerX * size.width - w / 2
        val top = box.centerY * size.height - h / 2
        drawOval(color.copy(alpha = alpha), Offset(left, top), Size(w, h), style = Stroke(width))
    }
    val stroke = 2.dp.toPx()
    if (push != 0f) {
        for (k in 0 until 3) {
            val t = (phase + k / 3f) % 1f
            val scale = if (push < 0) 1.35f - .35f * t else .7f + .3f * t
            oval(scale, (if (push < 0) t else 1 - t) * .5f, stroke * .8f)
        }
    }
    oval(1f, 1f, stroke)
    val axisTop = Offset(box.centerX * size.width, (box.top + box.height * .06f) * size.height)
    val axisBottom = Offset(box.centerX * size.width, (box.bottom - box.height * .06f) * size.height)
    drawLine(color.copy(alpha = .8f), axisTop, axisBottom, 1.5.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
}

// ---------------------------------------------------------------------------------------------
// Yaw dial: where the head is now, where it needs to go, and dots that flow toward it.
// ---------------------------------------------------------------------------------------------

private const val DIAL_SPAN = 150f
private fun dialAngle(yaw: Float) = 270f + yaw.coerceIn(-48f, 48f) / 48f * (DIAL_SPAN / 2)
private fun zone(angle: SweepAngle) = when (angle) {
    SweepAngle.LEFT -> -40f to -20f
    SweepAngle.CENTER -> -9f to 9f
    SweepAngle.RIGHT -> 20f to 40f
}

@Composable
fun YawDial(yaw: Float?, target: SweepAngle?, done: Set<SweepAngle>, issue: Boolean, modifier: Modifier) {
    val reduce = LocalReduceMotion.current
    val shown by animateFloatAsState(yaw ?: 0f,
        spring(dampingRatio = .7f, stiffness = if (reduce) Spring.StiffnessHigh else 120f), label = "yaw")
    val flow: State<Float> = if (!reduce && target != null && !issue) {
        rememberInfiniteTransition(label = "dial").animateFloat(0f, 1f,
            infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "flow")
    } else remember { mutableFloatStateOf(0f) }
    Canvas(modifier) {
        val stroke = 5.dp.toPx()
        val r = size.width * .42f
        val c = Offset(size.width / 2, r + stroke * 2.5f)
        val topLeft = Offset(c.x - r, c.y - r)
        val arc = Size(r * 2, r * 2)
        fun pointAt(angleDeg: Float, radius: Float = r): Offset {
            val rad = Math.toRadians(angleDeg.toDouble())
            return Offset(c.x + radius * cos(rad).toFloat(), c.y + radius * sin(rad).toFloat())
        }
        drawArc(Color.White.copy(alpha = .16f), 270f - DIAL_SPAN / 2, DIAL_SPAN, false, topLeft, arc,
            style = Stroke(stroke * .35f, cap = StrokeCap.Round))
        for (angle in SweepAngle.entries) {
            val (from, to) = zone(angle)
            val color = when {
                angle in done -> Fs.Mint
                angle == target -> if (issue) Fs.Coral else Fs.Glow
                else -> Color.White.copy(alpha = .28f)
            }
            drawArc(color, dialAngle(from), dialAngle(to) - dialAngle(from), false, topLeft, arc,
                style = Stroke(stroke, cap = StrokeCap.Round))
        }
        if (target != null && !issue && yaw != null) {
            val (from, to) = zone(target)
            val goal = (from + to) / 2
            if (abs(goal - shown) > 6f) {
                for (k in 0 until 5) {
                    val t = (flow.value + k / 5f) % 1f
                    val at = dialAngle(shown + (goal - shown) * t)
                    drawCircle(Fs.Glow.copy(alpha = .25f + .7f * t), (1.6f + 1.8f * t).dp.toPx(), pointAt(at, r - stroke * 2.4f))
                }
            }
        }
        if (yaw != null) {
            val needle = pointAt(dialAngle(shown))
            drawCircle(Color.Black.copy(alpha = .5f), stroke * 1.7f, needle)
            drawCircle(Fs.Ink, stroke * 1.2f, needle)
            drawLine(Fs.Ink.copy(alpha = .7f), pointAt(dialAngle(shown), r + stroke * 2.2f),
                pointAt(dialAngle(shown), r - stroke * 2.2f), 1.5.dp.toPx(), StrokeCap.Round)
        }
    }
}

/** Far ... close track with the band where the face fits; the marker glides with the face width. */
@Composable
fun DistanceBar(width: Float?, modifier: Modifier = Modifier) {
    val reduce = LocalReduceMotion.current
    val low = .2f; val high = 1f
    fun at(v: Float) = ((v - low) / (high - low)).coerceIn(0f, 1f)
    val marker by animateFloatAsState(at(width ?: .2f),
        spring(dampingRatio = .8f, stiffness = if (reduce) Spring.StiffnessHigh else 90f), label = "distance")
    val fits = width != null && width >= .37f && width <= .94f
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Far", style = FsType.Small, color = Color.White.copy(alpha = .75f))
        Box(Modifier.weight(1f).height(14.dp)) {
            Canvas(Modifier.fillMaxWidth().height(14.dp)) {
                val h = 4.dp.toPx()
                val y = size.height / 2
                drawRoundRect(Color.White.copy(alpha = .2f), Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h))
                val from = at(.37f) * size.width
                val to = at(.94f) * size.width
                drawRoundRect(Fs.Mint.copy(alpha = if (fits) .9f else .45f), Offset(from, y - h / 2),
                    Size(to - from, h), CornerRadius(h))
                if (width != null) {
                    val x = marker * size.width
                    drawCircle(Color.Black.copy(alpha = .5f), 7.dp.toPx(), Offset(x, y))
                    drawCircle(if (fits) Fs.Mint else Fs.Glow, 5.dp.toPx(), Offset(x, y))
                }
            }
        }
        Text("Close", style = FsType.Small, color = Color.White.copy(alpha = .75f))
    }
}

/** Left, front and right as three nodes on a line. A node pops when its frame is accepted. */
@Composable
fun StepTrack(target: SweepAngle?, complete: Boolean, modifier: Modifier = Modifier) {
    val reduce = LocalReduceMotion.current
    val reached = if (complete) 3 else target?.ordinal ?: 0
    val pulse: State<Float> = if (!reduce && !complete && target != null) {
        rememberInfiniteTransition(label = "step").animateFloat(0f, 1f,
            infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "pulse")
    } else remember { mutableFloatStateOf(0f) }
    val fill by animateFloatAsState(reached / 2f,
        if (reduce) spring(stiffness = Spring.StiffnessHigh) else spring(dampingRatio = .8f, stiffness = 80f),
        label = "fill")
    val pops = SweepAngle.entries.map { angle ->
        animateFloatAsState(if (angle.ordinal < reached) 1f else 0f,
            spring(dampingRatio = .38f, stiffness = 260f), label = "pop").value
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val y = size.height / 2
            val inset = 14.dp.toPx()
            val span = size.width - inset * 2
            drawLine(Fs.Line, Offset(inset, y), Offset(inset + span, y), 3.dp.toPx(), StrokeCap.Round)
            drawLine(Fs.Mint, Offset(inset, y), Offset(inset + span * fill.coerceIn(0f, 1f), y), 3.dp.toPx(), StrokeCap.Round)
            SweepAngle.entries.forEachIndexed { i, angle ->
                val center = Offset(inset + span * i / 2f, y)
                val pop = pops[i]
                val active = angle == target && !complete
                if (active) {
                    drawCircle(Fs.Glow.copy(alpha = (1 - pulse.value) * .5f), 9.dp.toPx() + 9.dp.toPx() * pulse.value, center)
                }
                drawCircle(Fs.Ground, 10.dp.toPx(), center)
                drawCircle(when {
                    pop > .01f -> Fs.Mint
                    active -> Fs.Glow
                    else -> Fs.Line
                }, 10.dp.toPx() * (if (pop > .01f) .85f + .15f * pop else 1f), center,
                    style = if (pop > .01f) androidx.compose.ui.graphics.drawscope.Fill else Stroke(2.dp.toPx()))
                if (pop > .01f) {
                    val s = 4.dp.toPx() * pop
                    drawLine(Fs.Ground, center + Offset(-s, 0f), center + Offset(-s * .25f, s * .8f), 2.dp.toPx(), StrokeCap.Round)
                    drawLine(Fs.Ground, center + Offset(-s * .25f, s * .8f), center + Offset(s * 1.1f, -s * .8f), 2.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            SweepAngle.entries.forEach { angle ->
                val active = angle == target && !complete
                Text(angle.label, style = FsType.Small, textAlign = when (angle) {
                    SweepAngle.LEFT -> TextAlign.Start
                    SweepAngle.CENTER -> TextAlign.Center
                    SweepAngle.RIGHT -> TextAlign.End
                }, color = if (active || angle.ordinal < reached) Fs.Ink else Fs.Muted, modifier = Modifier.weight(1f))
            }
        }
    }
}
