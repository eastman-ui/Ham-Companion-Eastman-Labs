package com.eastmanlabs.hamcompanion.aprs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import com.eastmanlabs.hamcompanion.radio.LinkState

/** "Tune to 144.390" notice on the APRS page, until OK is tapped once. */
object TuningBanner {
    private val _visible = MutableStateFlow(true)
    val visible: StateFlow<Boolean> = _visible.asStateFlow()
    private var prefs: android.content.SharedPreferences? = null
    fun load(ctx: android.content.Context) {
        prefs = ctx.applicationContext.getSharedPreferences("hints", android.content.Context.MODE_PRIVATE)
        _visible.value = prefs?.getBoolean(SEEN, false) != true
    }
    fun dismiss() { _visible.value = false; prefs?.edit()?.putBoolean(SEEN, true)?.apply() }
    internal fun reset() { prefs = null; _visible.value = true }
    private const val SEEN = "aprsTuningSeen"
}

const val TUNING_BANNER_TEXT = "Tune your radio to 144.390 MHz to hear APRS (North America)."
const val MINI_APRS_TEXT = "UV-5R Mini: needs HRL firmware. Set your call sign on the radio, open its APRS screen and check that it shows 144.390 (US). Set squelch to 1 or more."
const val QUIET_RADIO_TEXT = "Radio connected but quiet. Is it on 144.390?"

private val everyFifteenSeconds: Flow<Unit> = flow { while (true) { emit(Unit); delay(15_000) } }

class AprsViewModel(
    stations: Flow<List<HeardStation>>,
    inbox: Flow<List<InboxMessage>>,
    private val status: StateFlow<ListenStatus>,
    location: StateFlow<Pair<Double, Double>?>,
    private val now: () -> Long = System::currentTimeMillis,
    tick: Flow<Unit> = everyFifteenSeconds,
    filter: Flow<HeardFilter> = kotlinx.coroutines.flow.flowOf(HeardFilter.All),
) : ViewModel() {
    val rows: StateFlow<List<AprsRow>> = combine(stations, location, tick, filter) { list, loc, _, f ->
        list.filter { it.shownBy(f) }.map { toRow(it, loc?.first, loc?.second, now()) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val inboxUnread: StateFlow<Int> = inbox.map { l -> l.count { !it.read } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val quietHint: StateFlow<Boolean> = combine(status, tick) { _, _ -> quietNow() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun quietNow(): Boolean = status.value.let { ListenPolicy.radioQuiet(it.radio == LinkState.Connected, it.lastFrameAt, it.radioConnectedAt, now()) }
}
