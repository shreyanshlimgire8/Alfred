// Adapted from judejulius/jarvis (MIT, Copyright (c) 2026 Mohammad Joud Julius). See THIRD_PARTY_NOTICES.md.
package com.alfred.app

import android.content.Intent

/** Read only literal text. Shared links stay text, and URI or HTML attachments are never opened. */
internal fun Intent.sharedText(): String? {
    if (action != Intent.ACTION_SEND || !type?.substringBefore(';').equals("text/plain", ignoreCase = true)) return null
    return runCatching {
        val text = getCharSequenceExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
            ?: clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.text
        text?.toString()?.takeIf { it.isNotBlank() }
    }.getOrNull()
}

internal enum class TextAction(val prompt: String) {
    SUMMARY("Summarize the main points of the passage concisely and faithfully."),
    REPLY("Draft one short, natural reply to the message for the user to review. Do not invent facts or commitments."),
}
