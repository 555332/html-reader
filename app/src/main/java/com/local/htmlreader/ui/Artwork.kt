package com.local.htmlreader.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.local.htmlreader.data.DocumentFormat

// All layers share a 320 x 200 viewport. The small boat sits in the gap between the two banks.
@Composable
internal fun Lake(modifier: Modifier) {
    val dark = isSystemInDarkTheme()
    val ink = if (dark) Color(0xFFACD9C3) else Color(0xFF205749)
    Spacer(modifier.drawWithCache {
        fun path(d: String) = PathParser().parsePathString(d).toPath()
        val ridge = path("M10 131 Q44 111 64 117 Q90 120 128 82 Q140 70 152 81 L168 91 Q175 95 203 72 Q217 62 228 76 Q255 107 310 126 L310 133 Z")
        val shore = path("M34 135 Q103 129 143 112 Q153 106 168 108 Q194 114 220 93 Q238 78 248 85 Q260 96 315 114 L315 135Z")
        val bank = path("M8 116 Q41 91 71 108 Q82 114 98 117 Q124 120 152 133 L9 133Z M221 144 Q253 138 265 123 Q278 112 315 109 L315 145Z")
        val sail = path("M158 163 Q172 146 173 117 L173 163Z M176 163 L176 132 Q181 151 190 163Z")
        val birds = path("M74 70q7 -3 11 2q3 -7 10 -7 M94 57q6 -1 9 3q2 -5 7 -6 M242 49q5 -1 7 2q2 -4 7 -5")
        val waves = path("M73 142h43 M22 150h47 M94 158h31 M129 177h55 M161 183h33 M213 157h39 M248 165h42 M187 140h26")
        onDrawBehind {
            val s = minOf(size.width / 320f, size.height / 200f)
            translate((size.width - s * 320) / 2, (size.height - s * 200) / 2) {
                scale(s, pivot = Offset.Zero) {
                    drawCircle(Color(0xFFE69A70), 26f, Offset(190f, 64f))
                    drawPath(ridge, ink.copy(alpha = .13f))
                    drawPath(shore, ink.copy(alpha = .24f))
                    drawPath(bank, ink.copy(alpha = .54f))
                    drawPath(birds, ink, style = Stroke(1.7f, cap = StrokeCap.Round))
                    drawPath(waves, ink.copy(alpha = .35f), style = Stroke(1.5f, cap = StrokeCap.Round))
                    drawPath(sail, ink)
                    drawLine(ink, Offset(156f, 168f), Offset(190f, 168f), 4f, StrokeCap.Round)
                    for ((x, h) in listOf(54f to 26f, 66f to 41f, 80f to 23f, 281f to 29f, 292f to 38f)) {
                        for (i in 0..2) {
                            val y = 125 - h + i * h / 5
                            val half = h * (.12f + i * .035f)
                            drawPath(Path().apply {
                                moveTo(x, y)
                                lineTo(x - half, y + h * .55f)
                                lineTo(x + half, y + h * .55f)
                                close()
                            }, ink.copy(alpha = .85f))
                        }
                    }
                }
            }
        }
    })
}

@Composable
internal fun BookSpine(format: DocumentFormat) {
    val cover = when (format) {
        DocumentFormat.HTML -> Color(0xFF326A5B)
        DocumentFormat.MARKDOWN -> Color(0xFF485F80)
        DocumentFormat.TEXT -> Color(0xFF915937)
    }
    Box(
        Modifier.size(46.dp, 60.dp).background(cover, RoundedCornerShape(3.dp, 7.dp, 7.dp, 3.dp)),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawLine(Color.White.copy(.24f), Offset(5.dp.toPx(), 0f), Offset(5.dp.toPx(), size.height), 1.dp.toPx())
            drawLine(Color.White.copy(.65f), Offset(size.width * .41f, size.height * .68f),
                Offset(size.width * .69f, size.height * .68f), 1.dp.toPx())
        }
        Text(format.label, Modifier.padding(start = 4.dp, bottom = 4.dp), color = Color.White,
            fontWeight = FontWeight.Bold, fontSize = 10.sp, maxLines = 1)
    }
}
