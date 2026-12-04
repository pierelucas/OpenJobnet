package de.pierelucas.openjobnet.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import de.pierelucas.openjobnet.session.LetterAccent
import de.pierelucas.openjobnet.session.LetterFont
import de.pierelucas.openjobnet.session.LetterTemplate

/** Layout choice as three thumbnail cards per row. The thumbnail is a schematic page, not a render. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LetterLayoutPicker(
    selected: LetterTemplate,
    accent: LetterAccent,
    onSelect: (LetterTemplate) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gap = 8.dp
        val cardWidth = (maxWidth - gap * 2) / 3
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            LetterTemplate.entries.forEach { template ->
                val isSelected = template == selected
                Card(
                    modifier = Modifier
                        .width(cardWidth)
                        .semantics { contentDescription = "Layout ${template.label}" + if (isSelected) ", gewählt" else "" }
                        .clickable { onSelect(template) },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        if (isSelected) 2.dp else 1.dp,
                        if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    ),
                    colors = CardDefaults.cardColors(
                        containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        else MaterialTheme.colorScheme.surface,
                    ),
                ) {
                    Column(
                        Modifier.padding(8.dp).fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Canvas(Modifier.size(width = 54.dp, height = 76.dp)) { drawThumbnail(template, accent) }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            template.label,
                            style = MaterialTheme.typography.labelMedium,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                        )
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawThumbnail(template: LetterTemplate, accent: LetterAccent) {
    val ink = Color(0xFF9AA0A6)
    val strong = Color(0xFF3C4043)
    val accentColor = Color(0xFF000000 or accent.rgb.toLong())
    val tint = accentColor.copy(alpha = 0.12f)
    val w = size.width
    val h = size.height
    // paper
    drawRoundRect(Color.White, size = size, cornerRadius = CornerRadius(3f, 3f))
    drawRoundRect(Color(0xFFD0D4D9), size = size, cornerRadius = CornerRadius(3f, 3f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f))
    fun line(x: Float, y: Float, len: Float, color: Color = ink, thick: Float = 2f) =
        drawLine(color, Offset(x, y), Offset(x + len, y), strokeWidth = thick)
    fun bodyLines(x: Float, from: Float, width: Float, count: Int) {
        var y = from
        repeat(count) { i -> line(x, y, if (i % 4 == 3) width * 0.6f else width, ink, 1.6f); y += 4.2f }
    }
    val left = w * 0.18f
    val textW = w - left - w * 0.1f
    when (template) {
        LetterTemplate.DinB, LetterTemplate.DinA -> {
            val a = template == LetterTemplate.DinA
            val top = if (a) h * 0.09f else h * 0.15f
            line(left, h * 0.06f, textW * 0.55f, strong, 2.4f)
            line(left, h * 0.06f + 5f, textW * 0.4f, ink, 1.4f)
            // address window and information block
            drawRect(
                Color(0xFFB3C7E6), Offset(w * 0.12f, top + h * 0.06f), Size(w * 0.46f, h * 0.14f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(1.2f),
            )
            line(left, top + h * 0.10f, w * 0.30f, ink, 1.6f)
            line(left, top + h * 0.10f + 4f, w * 0.26f, ink, 1.6f)
            line(w * 0.66f, top + h * 0.07f, w * 0.24f, ink, 1.4f)
            line(w * 0.66f, top + h * 0.07f + 4f, w * 0.18f, ink, 1.4f)
            // fold and punch marks
            val f1 = if (a) h * 0.29f else h * 0.355f
            val f2 = if (a) h * 0.65f else h * 0.71f
            for (y in listOf(f1, f2)) line(0f, y, 5f, strong, 1.2f)
            line(0f, h * 0.5f, 4f, strong, 1.2f)
            bodyLines(left, top + h * 0.34f, textW, 8)
        }
        LetterTemplate.ModernBar -> {
            drawRect(tint, Offset.Zero, Size(w, h * 0.2f))
            line(left, h * 0.07f, textW * 0.55f, accentColor, 3f)
            line(left, h * 0.07f + 6f, textW * 0.4f, ink, 1.4f)
            drawLine(accentColor, Offset(left, h * 0.2f), Offset(w - w * 0.1f, h * 0.2f), 2f)
            line(left, h * 0.30f, w * 0.34f, strong, 1.6f)
            line(left, h * 0.30f + 4f, w * 0.28f, ink, 1.6f)
            bodyLines(left, h * 0.46f, textW, 9)
        }
        LetterTemplate.ModernCenter -> {
            val cx = w / 2
            drawLine(strong, Offset(cx - w * 0.2f, h * 0.09f), Offset(cx + w * 0.2f, h * 0.09f), 3f)
            drawLine(ink, Offset(cx - w * 0.28f, h * 0.09f + 6f), Offset(cx + w * 0.28f, h * 0.09f + 6f), 1.4f)
            drawLine(accentColor, Offset(left, h * 0.2f), Offset(w - w * 0.1f, h * 0.2f), 1.4f)
            line(left, h * 0.30f, w * 0.34f, strong, 1.6f)
            line(left, h * 0.30f + 4f, w * 0.28f, ink, 1.6f)
            bodyLines(left, h * 0.46f, textW, 9)
        }
        LetterTemplate.Minimal -> {
            line(left, h * 0.09f, textW * 0.3f, accentColor, 2.4f)
            line(left, h * 0.09f + 5f, textW * 0.35f, ink, 1.2f)
            line(left, h * 0.09f + 9f, textW * 0.3f, ink, 1.2f)
            line(left, h * 0.34f, w * 0.34f, strong, 1.6f)
            line(left, h * 0.34f + 4f, w * 0.28f, ink, 1.6f)
            bodyLines(left, h * 0.50f, textW, 7)
        }
        LetterTemplate.Sidebar -> {
            drawRect(tint, Offset.Zero, Size(w * 0.32f, h))
            drawRoundRect(accentColor.copy(alpha = 0.45f), Offset(w * 0.05f, h * 0.06f), Size(w * 0.22f, h * 0.2f), CornerRadius(3f, 3f))
            line(w * 0.05f, h * 0.31f, w * 0.2f, accentColor, 2.4f)
            line(w * 0.05f, h * 0.37f, w * 0.2f, ink, 1.2f)
            line(w * 0.05f, h * 0.37f + 4f, w * 0.16f, ink, 1.2f)
            val x = w * 0.4f
            line(x, h * 0.12f, w * 0.3f, strong, 1.6f)
            line(x, h * 0.12f + 4f, w * 0.24f, ink, 1.6f)
            bodyLines(x, h * 0.30f, w * 0.52f, 10)
        }
        LetterTemplate.Compact -> {
            line(w * 0.1f, h * 0.05f, w * 0.8f, ink, 1.2f)
            line(w * 0.1f, h * 0.17f, w * 0.32f, strong, 1.6f)
            line(w * 0.1f, h * 0.17f + 4f, w * 0.26f, ink, 1.6f)
            bodyLines(w * 0.1f, h * 0.32f, w * 0.8f, 12)
        }
    }
}

/** Accent palette as small colour dots. Only the own designs use the colour. */
@Composable
fun AccentDots(selected: LetterAccent, onSelect: (LetterAccent) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        LetterAccent.entries.forEach { item ->
            val isSelected = item == selected
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onSelect(item) }
                    .semantics { contentDescription = "Farbe ${item.label}" + if (isSelected) ", gewählt" else "" }
                    .padding(4.dp),
            ) {
                Row(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF000000 or item.rgb.toLong()))
                        .border(
                            if (isSelected) 3.dp else 1.dp,
                            if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            CircleShape,
                        ),
                ) {}
                Text(item.label, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FontChips(selected: LetterFont, onSelect: (LetterFont) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LetterFont.entries.forEach { font ->
            FilterChip(selected = font == selected, onClick = { onSelect(font) }, label = { Text(font.label) })
        }
    }
}
