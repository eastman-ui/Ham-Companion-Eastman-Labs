package com.eastmanlabs.hamcompanion.winlink

import com.eastmanlabs.hamcompanion.winlink.core.B2fSession
import com.eastmanlabs.hamcompanion.winlink.core.WlMessage
import kotlinx.coroutines.runBlocking

/** B2F mailbox over Room. Blocking on purpose: B2fSession runs on its own thread. */
class RoomMailbox(private val dao: WinlinkDao, private val myCall: String, private val sendOutbox: Boolean = true) : B2fSession.Mailbox {
    private val deferred = mutableSetOf<String>() // per session: a new RoomMailbox is made for each

    override fun outbound(): List<WlMessage> = if (!sendOutbox) emptyList() else runBlocking {
        dao.outbox().filter { it.mid !in deferred }.mapNotNull { r -> r.raw?.let { WlMessage.parse(it) } ?: WlMessage.create(myCall, listOf(r.to), emptyList(), r.subject, r.body, r.date) }
    }
    override fun haveInbound(mid: String): Boolean = runBlocking { dao.inInbox(mid) }
    override fun received(m: WlMessage, raw: ByteArray) = runBlocking {
        dao.insert(WlMail(m.mid(), "inbox", WlMessage.display(m.from()), m.to().joinToString(", ") { WlMessage.display(it) },
            m.subject(), m.bodyText(), m.date().takeIf { it > 0 } ?: System.currentTimeMillis(), raw))
    }
    override fun sent(mid: String) = runBlocking { dao.markSent(mid) }
    override fun deferred(mid: String) { deferred += mid } // stays in the outbox; offered again next session
}

/** Moves the old JSON drafts into the outbox once, then empties the file. */
suspend fun migrateDrafts(store: DraftStore, dao: WinlinkDao, myCall: String) {
    if (myCall.isBlank()) return // the drafts wait for a sender
    val drafts = store.list()
    if (drafts.isEmpty()) return
    drafts.forEach { dao.insert(composeOutbox(myCall, it.to, it.subject, it.body, it.at)) }
    store.save(emptyList())
}
