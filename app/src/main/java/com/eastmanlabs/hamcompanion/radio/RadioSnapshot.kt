package com.eastmanlabs.hamcompanion.radio

data class RadioGroup(val index: Int, val name: String, val channels: List<RadioChannel>)

/** Everything read from the radio: each channel keeps its exact bytes so it can be restored. */
data class RadioSnapshot(
    val address: String,
    val firmware: String,
    val groups: List<RadioGroup>,
    val startGroup: Int,
    val txBands: List<TxBand>,
    val readAt: Long,
    val writable: Boolean,
    val notes: List<String>,
    val model: RadioModel = RadioModel.UvPro,
    /** RT-950: the whole 64 KB memory followed by the 128-byte APRS block, so a backup restores everything. */
    val image: ByteArray? = null,
) {
    // ByteArray compares by reference in a data class; compare the image by content.
    override fun equals(other: Any?): Boolean = other is RadioSnapshot && address == other.address && firmware == other.firmware &&
        groups == other.groups && startGroup == other.startGroup && txBands == other.txBands && readAt == other.readAt &&
        writable == other.writable && notes == other.notes && model == other.model &&
        (if (image == null) other.image == null else other.image != null && image.contentEquals(other.image))
    override fun hashCode() = listOf(address, readAt, model, groups).hashCode() * 31 + (image?.contentHashCode() ?: 0)
}
