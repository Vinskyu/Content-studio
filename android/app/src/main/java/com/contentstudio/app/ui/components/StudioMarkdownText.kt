package com.contentstudio.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.contentstudio.app.ui.theme.StudioDesignSystem

private val DS = StudioDesignSystem

/**
 * Perender markdown ringan untuk pesan agen: heading, bullet, tebal, dan kode.
 * Semua warna diambil dari StudioDesignSystem.
 */
@Composable
fun StudioMarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = DS.TypeBody,
) {
    val blocks = rememberBlocks(text)
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DS.Space6)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Code -> Text(
                    text = block.text,
                    style = DS.TypeBodySmall.copy(fontFamily = FontFamily.Monospace, lineHeight = DS.TypeCodeLineHeight),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DS.BgCanvas, DS.ShapeInner)
                        .padding(DS.Space10),
                )
                is MdBlock.Line -> Text(
                    text = block.annotated,
                    style = block.style ?: style,
                )
            }
        }
    }
}

private sealed interface MdBlock {
    data class Line(val annotated: AnnotatedString, val style: TextStyle?) : MdBlock
    data class Code(val text: String) : MdBlock
}

private fun rememberBlocks(text: String): List<MdBlock> = parseBlocks(text)

private fun parseBlocks(raw: String): List<MdBlock> {
    val out = mutableListOf<MdBlock>()
    val code = StringBuilder()
    var inCode = false
    for (line in raw.replace("\r\n", "\n").split('\n')) {
        val trimmed = line.trim()
        if (trimmed.startsWith("```")) {
            if (inCode) {
                out.add(MdBlock.Code(code.toString().trimEnd()))
                code.clear()
                inCode = false
            } else {
                inCode = true
            }
            continue
        }
        if (inCode) {
            code.append(line).append('\n')
            continue
        }
        if (trimmed.isEmpty()) {
            out.add(MdBlock.Line(buildAnnotatedString { append("") }, null))
            continue
        }
        when {
            trimmed.startsWith("### ") -> out.add(
                MdBlock.Line(inline(trimmed.removePrefix("### ")), DS.TypeHeader),
            )
            trimmed.startsWith("## ") -> out.add(
                MdBlock.Line(inline(trimmed.removePrefix("## ")), DS.TypeHeader),
            )
            trimmed.startsWith("# ") -> out.add(
                MdBlock.Line(inline(trimmed.removePrefix("# ")), DS.TypeTitle),
            )
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> out.add(
                MdBlock.Line(
                    buildAnnotatedString {
                        append("•  ")
                        append(inline(trimmed.drop(2)))
                    },
                    null,
                ),
            )
            else -> out.add(MdBlock.Line(inline(trimmed), null))
        }
    }
    if (inCode && code.isNotBlank()) {
        out.add(MdBlock.Code(code.toString().trimEnd()))
    }
    return out
}

private fun inline(text: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end > i) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = DS.TextPrimary)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                } else {
                    append(text[i])
                    i++
                }
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i) {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            color = DS.TextSecondary,
                        ),
                    ) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append(text[i])
                    i++
                }
            }
            else -> {
                append(text[i])
                i++
            }
        }
    }
}
