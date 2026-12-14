package com.starsyria.lionproxi

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit

/**
 * Arabic is the source language of the UI. When English is selected every string goes through [tr]:
 * exact dictionary match first, then pattern rules (for strings with dynamic parts).
 */
fun tr(s: String): String {
    if (Store.settings.value.lang != Lang.EN) return s
    I18nData.exact[s]?.let { return it }
    for ((rx, tpl) in I18nData.patterns) {
        val m = rx.matchEntire(s) ?: continue
        var out = tpl
        for (i in 1 until m.groupValues.size) out = out.replace("{$i}", tr(m.groupValues[i]))
        return out
    }
    return s
}

/** Drop-in replacement for material3 Text that translates its string. */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
) {
    androidx.compose.material3.Text(
        text = tr(text),
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
    )
}

fun showToast(ctx: Context, msg: String) {
    Toast.makeText(ctx, tr(msg), Toast.LENGTH_LONG).show()
}
