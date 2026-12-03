package com.facesweep

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

enum class ButtonKind { MAIN, SECOND, QUIET }

/** Every tappable thing presses in slightly and springs back, so the finger always gets an answer. */
@Composable
fun Modifier.pressable(enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val reduce = LocalReduceMotion.current
    val scale by animateFloatAsState(if (pressed && !reduce) .965f else 1f,
        spring(dampingRatio = .55f, stiffness = Spring.StiffnessMedium), label = "press")
    return this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(source, indication = null, enabled = enabled, role = role, onClick = onClick)
}

@Composable
@Suppress("ModifierParameter") // kind reads first at call sites: FsButton("Save", ButtonKind.SECOND, ...)
fun FsButton(label: String, kind: ButtonKind = ButtonKind.MAIN, modifier: Modifier = Modifier,
    enabled: Boolean = true, onClick: () -> Unit) {
    val container = when (kind) {
        ButtonKind.MAIN -> if (enabled) Fs.Glow else Fs.Raised
        ButtonKind.SECOND -> Fs.Raised
        ButtonKind.QUIET -> Color.Transparent
    }
    val content = when (kind) {
        ButtonKind.MAIN -> if (enabled) Fs.OnGlow else Fs.Muted
        ButtonKind.SECOND -> Fs.Ink
        ButtonKind.QUIET -> Fs.Glow
    }
    Box(
        modifier
            .heightIn(min = 54.dp)
            .clip(Fs.Pill)
            .background(if (enabled || kind == ButtonKind.MAIN) container else container.copy(alpha = container.alpha * .5f))
            .then(if (kind == ButtonKind.SECOND) Modifier.border(1.dp, Fs.Line, Fs.Pill) else Modifier)
            .pressable(enabled, onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 15.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = FsType.Label, color = content.copy(alpha = if (enabled) 1f else .6f),
            textAlign = TextAlign.Center)
    }
}

/** Round back button and title. The action slot sits on the right. */
@Composable
fun TopBar(title: String, back: (() -> Unit)? = null, action: @Composable (RowScope.() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (back != null) {
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(Fs.Surface)
                    .border(1.dp, Fs.Line, CircleShape)
                    .pressable(onClick = back)
                    .semantics { contentDescription = "Back" },
                contentAlignment = Alignment.Center
            ) {
                Canvas(Modifier.size(16.dp)) {
                    val w = size.width
                    val stroke = 2.dp.toPx()
                    drawLine(Fs.Ink, Offset(w * .68f, w * .12f), Offset(w * .28f, w * .5f), stroke, StrokeCap.Round)
                    drawLine(Fs.Ink, Offset(w * .28f, w * .5f), Offset(w * .68f, w * .88f), stroke, StrokeCap.Round)
                }
            }
            Spacer(Modifier.width(14.dp))
        } else Spacer(Modifier.width(8.dp))
        Text(title, style = FsType.Section, modifier = Modifier.weight(1f))
        action?.invoke(this)
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, padding: Dp = 20.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(Fs.Card).background(Fs.Surface).border(1.dp, Fs.Line, Fs.Card)
            .padding(padding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content
    )
}

/** Segmented control with a sliding glow pill under the chosen option. */
@Composable
fun <T> Segmented(options: List<T>, selected: T, label: (T) -> String, modifier: Modifier = Modifier,
    onSelect: (T) -> Unit) {
    val index = options.indexOf(selected).coerceAtLeast(0)
    val reduce = LocalReduceMotion.current
    BoxWithConstraints(
        modifier.fillMaxWidth().height(50.dp).clip(Fs.Pill).background(Fs.Surface)
            .border(1.dp, Fs.Line, Fs.Pill).padding(4.dp)
    ) {
        val segment = maxWidth / options.size
        val offset by animateDpAsState(segment * index,
            if (reduce) spring(stiffness = Spring.StiffnessHigh)
            else spring(dampingRatio = .78f, stiffness = Spring.StiffnessMediumLow), label = "segment")
        Box(Modifier.offset { IntOffset(offset.roundToPx(), 0) }.width(segment).fillMaxHeight().clip(Fs.Pill).background(Fs.Raised)
            .border(1.dp, Fs.Glow.copy(alpha = .55f), Fs.Pill))
        Row(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, option ->
                val color by animateColorAsState(if (i == index) Fs.Ink else Fs.Muted, label = "segment text")
                Box(
                    Modifier.weight(1f).fillMaxHeight().clip(Fs.Pill)
                        .pressable(role = Role.Tab) { onSelect(option) }
                        .semantics { this.selected = i == index },
                    contentAlignment = Alignment.Center
                ) { Text(label(option), style = FsType.Label, color = color) }
            }
        }
    }
}

/** Small coloured state pill: coral to fix, mint when accepted, neutral otherwise. */
@Composable
fun StatePill(text: String, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(Fs.Pill).background(color.copy(alpha = .14f)).border(1.dp, color.copy(alpha = .4f), Fs.Pill)
            .padding(PaddingValues(horizontal = 12.dp, vertical = 6.dp)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Text(text, style = FsType.Small, color = Fs.Ink)
    }
}

/** A thin meter with a fill, used for clipped light and other 0..1 readings. */
@Composable
fun Meter(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    val reduce = LocalReduceMotion.current
    val value by animateFloatAsState(fraction.coerceIn(0f, 1f),
        if (reduce) spring(stiffness = Spring.StiffnessHigh) else spring(dampingRatio = .9f, stiffness = 60f),
        label = "meter")
    Box(modifier.fillMaxWidth().height(6.dp).clip(Fs.Pill).background(Fs.Raised)) {
        Box(Modifier.fillMaxWidth(value).fillMaxHeight().clip(Fs.Pill).background(color))
    }
}
