package io.github.oneshoya.twstockwatch.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast

/** 把提示詞放進剪貼簿，讓使用者貼到自己的 AI（例如 Muse）去問，不用 App 的 AI 額度 */
fun copyPromptToClipboard(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("AI 分析提示詞", text))
    Toast.makeText(ctx, "已複製提示詞（${text.length} 字），可以貼到 Muse 或其他 AI 了", Toast.LENGTH_LONG).show()
}
