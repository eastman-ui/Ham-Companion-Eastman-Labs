package com.eastmanlabs.hamcompanion.winlink

import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

/** Groups the catalog's other pictures by the part of the world they show. */
enum class Area(val title: String) {
    Satellite("Satellite and radar"), NorthPacific("North Pacific"), EastTropicalPacific("Mexico and the tropical Pacific"), PacificIslands("Hawaii and the Pacific islands"),
    Caribbean("Caribbean and Gulf"), NorthAtlantic("North Atlantic"), Hurricanes("Hurricanes")
}

/** Where a place is on a picture of [width] by [height] pixels. [turn]: quarter turns to the right that put it upright. */
private class MapFrame(val width: Int, val height: Int, val turn: Int = 0, val where: (Double, Double) -> Pair<Double, Double>?)

/** A Mercator chart, upright. [lon] is at [x], the equator at [y], with [scale] pixels to a degree. The map fills [xs] by [ys]. */
private fun chart(w: Int, h: Int, lon: Double, x: Double, y: Double, scale: Double, xs: ClosedRange<Double> = 0.0..w.toDouble(), ys: ClosedRange<Double> = 0.0..h * 0.95, turn: Int = 0) =
    MapFrame(w, h, turn) { la, lo ->
        // Charts of the Pacific cross the date line.
        val east = (lo - lon + 720 + 30) % 360 - 30
        inside(x + scale * east, y - scale * mercator(la), xs, ys, w.toDouble(), h.toDouble())
    }

/** What a satellite above [above] sees. The point below it is at [x] and [y], and a pixel is [size] radians wide. */
private fun view(w: Int, h: Int, above: Double, x: Double, y: Double, size: Double) = MapFrame(w, h) { la, lo ->
    scanAngle(la, lo, above)?.let { (ax, ay) -> inside(x + ax / size, y - ay / size, 0.0..w.toDouble(), 0.0..h * 0.96, w.toDouble(), h.toDouble()) }
}

/** A map seen from above the pole, with [lon] pointing straight down from the pole at [x] and [y]. */
private fun polar(w: Int, h: Int, lon: Double, x: Double, y: Double, scale: Double) = MapFrame(w, h) { la, lo ->
    val r = 2 * tan(PI / 4 - Math.toRadians(la) / 2) * scale; val t = Math.toRadians(lo - lon)
    if (la < 0) null else inside(x + r * sin(t), y + r * cos(t), 0.0..w.toDouble(), 0.0..h * 0.96, w.toDouble(), h.toDouble())
}

// Measured on received pictures: charts on their grid lines, satellite pictures against capes and state corners. Right to about 2 pixels.
private val PAC = chart(1728, 1100, -220.0, 62.0, 1334.0, 15.883); private val PAC_U = chart(1728, 1100, -220.0, 72.0, 1323.6, 15.68); private val PAC_P = chart(1728, 1100, -220.0, 72.0, 1321.0, 15.68)
private val PAC_E = chart(1440, 1728, -170.0, 120.0, 2071.0, 23.975); private val PAC_W = chart(1440, 1728, -220.0, 120.0, 2071.0, 23.975)
private val ATL = chart(1728, 1100, -90.0, 125.0, 1334.0, 15.883); private val ATL_U = chart(1728, 1100, -90.0, 134.0, 1323.6, 15.68); private val ATL_P = chart(1728, 1100, -90.0, 134.0, 1321.0, 15.68)
private val ATL_WEST = chart(1440, 1728, -90.0, 240.0, 2071.0, 23.96); private val ATL_EAST = chart(1440, 1728, -40.0, 240.0, 2071.0, 23.96)
private val ATL_TROPIC = chart(1536, 1728, -60.0, 276.0, 1197.0, 20.04, ys = 0.0..1330.0, turn = 3); private val CAR_US = chart(1536, 1728, -110.0, 376.0, 1197.0, 20.04, ys = 0.0..1330.0, turn = 3)
private val CAR_N = chart(1728, 1100, -80.0, 560.0, 964.0, 24.33, ys = 85.0..960.0); private val CAR_W = chart(1728, 1100, -80.0, 568.0, 984.8, 24.67, ys = 60.0..980.0)
private val CAR_P = chart(1728, 1100, -90.0, 312.0, 972.0, 23.98, ys = 45.0..965.0); private val CAR_F = chart(1728, 1100, -90.0, 312.0, 946.0, 23.98, ys = 45.0..940.0)
private val CAR_C = chart(760, 515, -90.0, 263.0, 350.8, 7.8, xs = 107.0..654.0, ys = 9.0..350.0)
private val MEX_N = chart(1728, 1536, -150.0, 180.0, 778.0, 17.09, xs = 180.0..1547.0, ys = 30.0..1162.0); private val MEX_F = chart(1728, 1100, -140.0, 96.0, 863.0, 23.97, ys = 50.0..970.0)
private val MEX_W = chart(1728, 1100, -130.0, 343.0, 882.0, 22.14, xs = 120.0..1605.0, ys = 55.0..990.0); private val MEX_P = chart(1728, 1100, -140.0, 100.0, 861.5, 24.617, ys = 0.0..1000.0)
private val HAW = chart(1200, 880, -180.0, 556.0, 494.0, 8.8, xs = 116.0..1084.0, ys = 110.0..770.0); private val HAW_N = chart(1000, 600, -180.0, 464.0, 300.0, 7.34, xs = 85.0..915.0, ys = 65.0..531.0, turn = 1)
private val STORM_A = chart(1170, 817, -40.0, 682.0, 695.0, 8.47, xs = 174.0..1021.0, ys = 50.0..760.0); private val STORM_P = chart(1170, 817, -140.0, 454.0, 634.0, 11.9, ys = 60.0..640.0)
private val WEST = view(500, 500, -137.0, 28.0, 1220.0, 1.12e-4); private val EAST = view(500, 500, -75.0, 227.0, 1115.4, 1.12e-4); private val CENTRAL = view(500, 500, -75.0, 513.7, 654.5, 1.12e-4)
private val TROPICS = view(900, 540, -137.0, 490.8, 472.6, 2.24e-4); private val AMERICAS = view(678, 678, -75.0, 338.5, 338.5, 4.48e-4); private val PACIFIC = view(678, 678, -137.0, 338.5, 338.5, 4.48e-4)
private val ASIA = view(601, 601, 140.7, 300.0, 300.0, 5.27e-4)
private val ALASKA = polar(1000, 1000, -150.0, 500.0, -199.3, 1484.1); private val GULF_OF_ALASKA = polar(900, 540, -155.0, 449.7, -227.0, 743.7)

/** One of the other pictures in Winlink's catalog. [key] is the part of its web address the reply can be told by. [frame]: null when places can't be marked on it. */
private class MorePicture(val id: String, val area: Area, val title: String, val sub: String, val bytes: Int, val key: String, val frame: MapFrame?)

/** Every picture here was asked for and looked at on January 2, 2027 (UTC). Left out: ones no longer updated, and copies of others. */
private val MORE = listOf(
    MorePicture("WCIR.JPG", Area.Satellite, "US West Coast, infrared", "Works at night", 13_000, "/SECTOR/wus/13/", WEST),
    MorePicture("WCVS.JPG", Area.Satellite, "US West Coast, daylight", "Black at night", 20_000, "/SECTOR/wus/02/", WEST),
    MorePicture("NWATIR4.JPG", Area.Satellite, "US East Coast and Atlantic", "", 16_000, "/SECTOR/eus/GEOCOLOR/", EAST),
    MorePicture("AKSTATE.JPG", Area.Satellite, "Alaska", "", 24_000, "/SECTOR/ak/GEOCOLOR/", ALASKA),
    MorePicture("ALIR.JPG", Area.Satellite, "Alaska, infrared", "Works at night", 16_000, "/SECTOR/ak/13/", ALASKA),
    MorePicture("ALVS.JPG", Area.Satellite, "Alaska, daylight", "Large. Black at night", 60_000, "/SECTOR/ak/02/", ALASKA),
    MorePicture("PACNE_IR.JPG", Area.Satellite, "Northeast Pacific", "", 26_000, "/SECTOR/np/GEOCOLOR/", GULF_OF_ALASKA),
    MorePicture("PACTR_IR.JPG", Area.Satellite, "Tropical Pacific", "", 22_000, "/SECTOR/tpw/GEOCOLOR/", TROPICS),
    MorePicture("CENAMER_VISH", Area.Satellite, "Central America", "", 15_000, "/SECTOR/cam/GEOCOLOR/", CENTRAL),
    MorePicture("CEN_AMER_IRH", Area.Satellite, "Central America, infrared", "Works at night", 16_000, "/SECTOR/cam/15/", CENTRAL),
    MorePicture("GWIR.JPG", Area.Satellite, "Whole Pacific side", "", 23_000, "/FD/GEOCOLOR/", PACIFIC),
    MorePicture("GEIR.JPG", Area.Satellite, "Whole Americas side", "Colored by kind of air", 53_000, "/FD/AirMass/", AMERICAS),
    MorePicture(ASIA_ID, Area.Satellite, "Australia and East Asia", "Every 6 hours", 34_000, "/fd__b13_", ASIA),
    MorePicture("USWXRAD.GIF", Area.Satellite, "US radar, small", "By AccuWeather", 10_000, "accuweather.com", null),
    MorePicture("PYBA90.TIF", Area.NorthPacific, "Fronts, now", "East half", 85_000, "/PYBA90.", PAC_E),
    MorePicture("PYBA91.TIF", Area.NorthPacific, "Fronts, now", "West half", 90_000, "/PYBA91.", PAC_W),
    MorePicture("PPBE10.TIF", Area.NorthPacific, "Fronts, in 24 hours", "", 42_000, "/PPBE10.", PAC),
    MorePicture("PWBI10.TIF", Area.NorthPacific, "Fronts, in 48 hours", "", 38_000, "/PWBI10.", PAC),
    MorePicture("PWBM99.TIF", Area.NorthPacific, "Fronts, in 96 hours", "", 38_000, "/PWBM99.", PAC),
    MorePicture("PWBE10.TIF", Area.NorthPacific, "Wind and waves, in 24 hours", "", 35_000, "/PWBE10.", PAC),
    MorePicture("PJBI10.TIF", Area.NorthPacific, "Wind and waves, in 48 hours", "", 34_000, "/PJBI10.", PAC),
    MorePicture("PJBI20.TIF", Area.NorthPacific, "Time between waves, in 48 hours", "", 34_000, "/PJBI20.", PAC_P),
    MorePicture("PPBA10.TIF", Area.NorthPacific, "Upper air, now", "", 36_000, "/PPBA10.", PAC_U),
    MorePicture("PPBI10.TIF", Area.NorthPacific, "Upper air, in 48 hours", "", 34_000, "/PPBI10.", PAC_U),
    MorePicture("PPBM50.TIF", Area.NorthPacific, "Upper air, in 96 hours", "", 34_000, "/PPBM50.", PAC_U),
    MorePicture("PYFA98.TIF", Area.EastTropicalPacific, "Fronts, now", "", 32_000, "/PYFA98.", MEX_N),
    MorePicture("PYFE80.TIF", Area.EastTropicalPacific, "Fronts, in 24 hours", "", 22_000, "/PYFE80.", MEX_F),
    MorePicture("PYFI82.TIF", Area.EastTropicalPacific, "Fronts, in 48 hours", "", 21_000, "/PYFI82.", MEX_F),
    MorePicture("PYFK84.TIF", Area.EastTropicalPacific, "Fronts, in 72 hours", "", 22_000, "/PYFK84.", MEX_F),
    MorePicture("PKFA10.TIF", Area.EastTropicalPacific, "Waves, now", "", 20_000, "/PKFA10.", MEX_W),
    MorePicture("PWFE10.TIF", Area.EastTropicalPacific, "Wind and waves, in 24 hours", "", 23_000, "/PWFE10.", MEX_W),
    MorePicture("PWFI10.TIF", Area.EastTropicalPacific, "Wind and waves, in 48 hours", "", 22_000, "/PWFI10.", MEX_W),
    MorePicture("PWFK10.TIF", Area.EastTropicalPacific, "Wind and waves, in 72 hours", "", 23_000, "/PWFK10.", MEX_W),
    MorePicture("PJFI11.TIF", Area.EastTropicalPacific, "Time between waves, in 48 hours", "", 63_000, "/PJFI11.", MEX_P),
    MorePicture("PWFA11.TIF", Area.PacificIslands, "Wind, now", "", 15_000, "/PWFA11.", HAW_N),
    MorePicture("PYFE87.TIF", Area.PacificIslands, "Fronts, in 24 hours", "", 14_000, "/PYFE87.", HAW),
    MorePicture("PYFI87.TIF", Area.PacificIslands, "Fronts, in 48 hours", "", 14_000, "/PYFI87.", HAW),
    MorePicture("PYFK87.TIF", Area.PacificIslands, "Fronts, in 72 hours", "", 14_000, "/PYFK87.", HAW),
    MorePicture("ATSA00Z.GIF", Area.Caribbean, "Fronts, at 00 UTC", "In color", 27_000, "/WATL_00Z.", CAR_C),
    MorePicture("PYEB11.TIF", Area.Caribbean, "Fronts, now", "With the US", 44_000, "/PYEB11.", CAR_US),
    MorePicture("PYEE10.TIF", Area.Caribbean, "Fronts, in 24 hours", "", 21_000, "/PYEE10.", CAR_F),
    MorePicture("PYEI10.TIF", Area.Caribbean, "Fronts, in 48 hours", "", 22_000, "/PYEI10.", CAR_F),
    MorePicture("PYEK10.TIF", Area.Caribbean, "Fronts, in 72 hours", "", 23_000, "/PYEK10.", CAR_F),
    MorePicture("PJEA11.TIF", Area.Caribbean, "Waves, now", "", 21_000, "/PJEA11.", CAR_N),
    MorePicture("PWEE11.TIF", Area.Caribbean, "Wind and waves, in 24 hours", "", 25_000, "/PWEE11.", CAR_W),
    MorePicture("PWEI11.TIF", Area.Caribbean, "Wind and waves, in 48 hours", "", 25_000, "/PWEI11.", CAR_W),
    MorePicture("PJEK88.TIF", Area.Caribbean, "Wind and waves, in 72 hours", "", 26_000, "/PJEK88.", CAR_W),
    MorePicture("PJEI88.TIF", Area.Caribbean, "Time between waves, in 48 hours", "", 59_000, "/PJEI88.", CAR_P),
    MorePicture("PYAA12.TIF", Area.NorthAtlantic, "Fronts, now", "West half", 88_000, "/PYAA12.", ATL_WEST),
    MorePicture("PYAA11.TIF", Area.NorthAtlantic, "Fronts, now", "East half", 75_000, "/PYAA11.", ATL_EAST),
    MorePicture("PYEA11.TIF", Area.NorthAtlantic, "Fronts, now", "Tropics, east half", 36_000, "/PYEA11.", ATL_TROPIC),
    MorePicture("PPAE10.TIF", Area.NorthAtlantic, "Fronts, in 24 hours", "", 34_000, "/PPAE10.", ATL),
    MorePicture("QDTM10.TIF", Area.NorthAtlantic, "Fronts, in 48 hours", "", 35_000, "/QDTM10.", ATL),
    MorePicture("PPAK98.TIF", Area.NorthAtlantic, "Fronts, in 72 hours", "", 36_000, "/PPAK98.", ATL),
    MorePicture("PWAM99.TIF", Area.NorthAtlantic, "Fronts, in 96 hours", "", 35_000, "/PWAM99.", ATL),
    MorePicture("PJAA99.TIF", Area.NorthAtlantic, "Waves, at 12 UTC", "", 25_000, "/PJAA99.", ATL),
    MorePicture("PWAE10.TIF", Area.NorthAtlantic, "Wind and waves, in 24 hours", "", 34_000, "/PWAE10.", ATL),
    MorePicture("PJAI10.TIF", Area.NorthAtlantic, "Wind and waves, in 48 hours", "", 34_000, "/PJAI10.", ATL),
    MorePicture("PJAK88.TIF", Area.NorthAtlantic, "Wind and waves, in 72 hours", "", 35_000, "/PJAK88.", ATL),
    MorePicture("PJAM98.TIF", Area.NorthAtlantic, "Wind and waves, in 96 hours", "", 34_000, "/PJAM98.", ATL),
    MorePicture("PJAI20.TIF", Area.NorthAtlantic, "Time between waves, in 48 hours", "", 32_000, "/PJAI20.", ATL_P),
    MorePicture("PKAK88.TIF", Area.NorthAtlantic, "Time between waves, in 72 hours", "", 32_000, "/PKAK88.", ATL_P),
    MorePicture("PPAA10.TIF", Area.NorthAtlantic, "Upper air, now", "", 36_000, "/PPAA10.", ATL_U),
    MorePicture("PPAE11.TIF", Area.NorthAtlantic, "Upper air, in 24 hours", "", 37_000, "/PPAE11.", ATL_U),
    MorePicture("PPAG11.TIF", Area.NorthAtlantic, "Upper air, in 36 hours", "", 38_000, "/PPAG11.", ATL_U),
    MorePicture("PPAI10.TIF", Area.NorthAtlantic, "Upper air, in 48 hours", "", 37_000, "/PPAI10.", ATL_U),
    MorePicture("PHAK50.TIF", Area.NorthAtlantic, "Upper air, in 72 hours", "", 38_000, "/PHAK50.", ATL_U),
    MorePicture("PPAM50.TIF", Area.NorthAtlantic, "Upper air, in 96 hours", "", 37_000, "/PPAM50.", ATL_U),
    MorePicture("PWEK11.TIF", Area.Hurricanes, "Hurricane danger, Atlantic", "Mid-May to November", 15_000, "/PWEK11.", STORM_A),
    MorePicture("EPTCA.GIF", Area.Hurricanes, "Hurricane danger, east Pacific", "Mid-May to November", 67_000, "/danger_pac_", STORM_P),
)

private const val ASIA_ID = "AUSIR"
/** That picture has four names, one for each time of day it's made. Gives the newest: each is ready well within an hour. */
internal fun asiaLine(at: Long): String { val h = Instant.ofEpochMilli(at - 45 * 60_000L).atZone(ZoneOffset.UTC).hour / 6 * 6; return "AUSIR%02d.JPG".format(java.util.Locale.US, h) }

/** One part of the list to pick from. */
class AreaPictures(val area: Area, val items: List<WeatherItem>)

/** All of them, by area. At a place, areas that show it come first, starting with the one that has it nearest the middle. */
fun morePictures(here: Pair<Double, Double>?, at: Long = System.currentTimeMillis()): List<AreaPictures> = MORE.groupBy { it.area }.map { (area, all) ->
    val off = all.mapNotNull { p -> here?.let { (la, lo) -> p.frame?.where?.invoke(la, lo) }?.let { (x, y) -> hypot(x - 0.5, y - 0.5) } }.minOrNull() ?: 9.0
    (if (area == Area.Hurricanes) 10.0 else if (area == Area.Satellite) -1.0 else off) to AreaPictures(area, all.map { p ->
        WeatherItem(if (area != Area.Satellite) WeatherKind.Chart else if (p.frame == null) WeatherKind.Radar else WeatherKind.Satellite, p.title, p.sub, p.bytes, if (p.id == ASIA_ID) asiaLine(at) else p.id)
    })
}.sortedBy { it.first }.map { it.second }

/** What a reply shows, told by the web address in its [subject]. */
internal fun moreWeatherPicture(subject: String): WeatherPicture? = MORE.firstOrNull { it.key in subject }?.let { p ->
    val satellite = p.area == Area.Satellite
    val title = if (!satellite) p.title else if (p.frame == null) "US radar" else "Satellite picture"
    val place = if (!satellite) if (p.area == Area.Hurricanes) "" else p.area.title else if (p.frame == null) "The whole country" else p.title
    WeatherPicture(title, place, p.frame?.width ?: 400, p.frame?.height ?: 334, located = p.frame != null, turn = p.frame?.turn ?: 0, where = p.frame?.where ?: { _, _ -> null })
}
