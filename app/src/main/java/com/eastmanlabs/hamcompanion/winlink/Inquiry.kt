package com.eastmanlabs.hamcompanion.winlink

import com.eastmanlabs.hamcompanion.winlink.core.WlMessage

/** Attachments of a stored message (e.g. images), read back from its raw B2F form. */
fun attachmentsOf(m: WlMail): List<WlMessage.Attachment> =
    m.raw?.let { runCatching { WlMessage.parse(it).files.toList() }.getOrNull() }.orEmpty()

fun isImage(name: String) = name.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "gif", "png", "tif", "tiff")

/** Winlink's TEST service returns the message to the sender for a round-trip check. */
fun echoTestRequest(from: String, at: Long = System.currentTimeMillis()): WlMail =
    composeOutbox(from, "TEST@winlink.org", "Ham Companion echo test", "Winlink round-trip test.", at)
