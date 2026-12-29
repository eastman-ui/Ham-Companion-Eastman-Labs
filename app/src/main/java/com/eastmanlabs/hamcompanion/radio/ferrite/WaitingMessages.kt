package com.eastmanlabs.hamcompanion.radio.ferrite

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.eastmanlabs.hamcompanion.ui.TextButton

/** One of the radio's own APRS messages, not acknowledged yet, so the radio still wants to send it. */
data class WaitingMessage(val to: String, val text: String)

/**
 * The radio's own unsent messages. Ferrite holds them while the app does APRS over the link, and transmits them
 * as soon as the app lets go, which every read or write has to do.
 */
interface WaitingMessages {
    /** Empty when nothing waits, or when the app isn't holding the radio. Throws if the radio didn't say. */
    suspend fun waitingMessages(): List<WaitingMessage>
    /** Cancels [list] on the radio and checks that they stopped. Doesn't transmit. */
    suspend fun stopMessages(list: List<WaitingMessage>)
}

enum class WaitingChoice { Stop, Continue, Cancel }

/** Asked before a read or write; an empty [waiting] means the check itself failed. */
@Composable
fun WaitingMessagesDialog(waiting: List<WaitingMessage>, onChoice: (WaitingChoice) -> Unit) {
    val many = waiting.size > 1
    AlertDialog(
        onDismissRequest = { onChoice(WaitingChoice.Cancel) },
        title = { Text(if (waiting.isEmpty()) "Couldn't check for waiting messages" else if (many) "The radio has messages waiting" else "The radio has a message waiting") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                waiting.forEach { Text("To ${it.to}: ${it.text}", fontWeight = FontWeight.SemiBold) }
                Text(if (waiting.isEmpty()) "The app has to let go of the radio to do this. If the radio has an APRS message of its own waiting, it may transmit it then."
                    else "The app has to let go of the radio to do this, and the radio may then transmit ${if (many) "these APRS messages" else "this APRS message"}. " +
                        "Stop sending cancels ${if (many) "them" else "it"} on the radio.")
            }
        },
        confirmButton = {
            if (waiting.isNotEmpty()) TextButton(onClick = { onChoice(WaitingChoice.Stop) }) { Text("Stop sending") }
            TextButton(onClick = { onChoice(WaitingChoice.Continue) }) { Text("Continue anyway") }
        },
        dismissButton = { TextButton(onClick = { onChoice(WaitingChoice.Cancel) }) { Text("Cancel") } },
    )
}
