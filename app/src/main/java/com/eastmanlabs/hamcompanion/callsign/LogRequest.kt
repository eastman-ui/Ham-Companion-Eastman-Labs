package com.eastmanlabs.hamcompanion.callsign

import kotlinx.coroutines.flow.MutableStateFlow

/** A contact another page wants logged. The Log tab opens it, with where the user is filled in, and clears it. */
object LogRequest { val contact = MutableStateFlow<CallLogEntry?>(null) }
