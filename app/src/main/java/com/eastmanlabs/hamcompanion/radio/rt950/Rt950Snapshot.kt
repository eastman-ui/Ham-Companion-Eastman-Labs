package com.eastmanlabs.hamcompanion.radio.rt950

import com.eastmanlabs.hamcompanion.radio.RadioGroup
import com.eastmanlabs.hamcompanion.radio.RadioModel
import com.eastmanlabs.hamcompanion.radio.RadioSnapshot
import com.eastmanlabs.hamcompanion.radio.TxBand

/** The RT-950's memory as zones of 99 channels (channels 961–990 are read-only). */
fun rt950Snapshot(address: String, img: Rt950Image, readAt: Long): RadioSnapshot = RadioSnapshot(
    address = address, firmware = img.model,
    groups = (0 until RT_ZONES).map { z ->
        RadioGroup(z, "Zone ${z + 1}", (0 until RT_PER_ZONE).map { s ->
            val i = z * RT_PER_ZONE + s
            Rt950Channel(i, img.mem.copyOfRange(i * RT_CH_SIZE, (i + 1) * RT_CH_SIZE))
        })
    },
    startGroup = 0, txBands = listOf(TxBand(144, 148), TxBand(222, 225), TxBand(420, 450)),
    readAt = readAt, writable = true, notes = emptyList(), model = RadioModel.Rt950, image = img.mem + img.aprs,
)

/** [s] after [written] reached the radio: the image is updated too, so the next write's stale check matches the radio. */
fun rt950Applied(s: RadioSnapshot, written: List<com.eastmanlabs.hamcompanion.staging.SlotChange>): RadioSnapshot {
    val img = (s.image ?: return s).copyOf()
    written.forEach { c -> (c.after as Rt950Channel).let { it.bytes.copyInto(img, it.index * RT_CH_SIZE) } }
    return rt950Snapshot(s.address, Rt950Image(s.firmware, img.copyOf(RT_MEMORY), img.copyOfRange(RT_MEMORY, img.size)), s.readAt)
}
