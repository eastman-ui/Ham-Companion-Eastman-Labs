package com.eastmanlabs.hamcompanion.aprs

private const val APRS_MSG_MAX = 67
private const val NEAR_FULL = 60 // bots split at the 67-char limit, often at a word boundary a few characters short
private const val SPLIT_GAP_MS = 60_000L

/**
 * Bots like WXBOT split long replies at APRS's 67-character limit. A near-full (60+ chars) message followed within 60 s
 * by another from the same sender is shown as one. [newestFirst] in, newest first out; joined rows keep the last part's id/time.
 */
fun joinSplitMessages(newestFirst: List<InboxMessage>): List<InboxMessage> {
    val out = mutableListOf<Pair<InboxMessage, InboxMessage>>() // joined, last raw part
    for (m in newestFirst.asReversed()) {
        val last = out.lastOrNull()
        if (last != null && last.second.from == m.from && last.second.text.length >= NEAR_FULL && m.at - last.second.at in 0..SPLIT_GAP_MS)
            // WXBOT cuts at 67 chars; a shorter part means it split at a space and dropped it.
            out[out.lastIndex] = m.copy(text = last.first.text + (if (last.second.text.length < APRS_MSG_MAX && !last.second.text.endsWith(' ')) " " else "") + m.text) to m
        else out += m to m
    }
    return out.map { it.first }.asReversed()
}

/** A full 67-char message that wasn't joined: the bot's next part was never heard (e.g. the iGate didn't pass it). */
fun looksCut(m: InboxMessage) = m.text.length == APRS_MSG_MAX
