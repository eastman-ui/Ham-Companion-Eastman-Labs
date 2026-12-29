package com.eastmanlabs.hamcompanion.aprs

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.AirportShuttle
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.ChangeHistory
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.LocalPolice
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.PedalBike
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.RvHookup
import androidx.compose.material.icons.filled.Sailing
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.ui.graphics.vector.ImageVector

// Common APRS symbols (primary table "/"; overlays and "\" share most codes). Anything else gets a dot.
private val SYMBOLS: Map<Char, ImageVector> by lazy {
    with(Icons.Filled) {
        mapOf(
            '>' to DirectionsCar, 'k' to LocalShipping, 'u' to LocalShipping, 'v' to AirportShuttle, 'j' to DirectionsCar, '<' to TwoWheeler,
            'b' to PedalBike, '[' to Icons.AutoMirrored.Filled.DirectionsWalk, '-' to Home, '#' to CellTower, '&' to Language, '_' to Cloud,
            '$' to Smartphone, 's' to Sailing, 'Y' to Sailing, '\'' to Flight, '^' to Flight, 'O' to Air, 'r' to CellTower, 'R' to RvHookup,
            'a' to LocalHospital, 'f' to LocalFireDepartment, 'P' to LocalPolice, 'U' to DirectionsBus, 'y' to Radio, 'n' to ChangeHistory,
            'h' to LocalHospital, '+' to Add, 'X' to Flight,
        )
    }
}

/** symbol = table + code (e.g. "/>"). */
fun symbolFor(symbol: String?): ImageVector = symbol?.getOrNull(1)?.let { SYMBOLS[it] } ?: Icons.Filled.FiberManualRecord
