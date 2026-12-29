package com.squid.orbit.feature.gym.ui.home

import kotlin.math.*

internal data class Fix(val lat: Double, val lon: Double, val altitude: Double?,
    val meters: Double, val seconds: Double, val cut: Boolean)

internal data class Track(
    val id: Long, val goal: Int, val auto: Boolean, val demo: Boolean = false,
    val points: List<Fix> = emptyList(), val moving: Double = 0.0, val elapsed: Double = 0.0,
    val paused: Boolean = false, val still: Boolean = false, val gain: Double = 0.0,
    val signal: String = "Waiting for GPS"
) {
    val meters get() = points.lastOrNull()?.meters ?: 0.0
    fun add(lat: Double, lon: Double, altitude: Double?, delta: Double, cut: Boolean): Track {
        val prev = points.lastOrNull()?.altitude
        val rise = if (cut || prev == null || altitude == null) 0.0 else max(0.0, altitude-prev)
        return copy(points = points + Fix(lat,lon,altitude,meters + if(cut) 0.0 else delta,moving,cut),
            still=false,gain=gain+rise)
    }
    fun splits(): List<Pair<Double,Double>> = buildList {
        var next = 1000.0
        var last = 0.0
        points.zipWithNext { a,b ->
            while (b.meters >= next) {
                val at = a.seconds+(b.seconds-a.seconds)*(next-a.meters)/(b.meters-a.meters)
                add(1000.0 to (at-last))
                next+=1000
                last=at
            }
        }
        if(meters%1000 > 0.01) add(meters%1000 to (moving-last))
    }
    fun demoStep(): Track {
        val k = points.size*2*PI/110
        val sec = if(points.isEmpty()) 0.0 else moving+7+sin(points.size/18.0)
        val lat = 3.155+.0039*cos(k)
        val lon = 101.71+.0036*sin(k)+.0008*sin(2*k)
        val prev = points.lastOrNull()
        return copy(moving=sec,elapsed=sec,signal="Simulated route").add(lat,lon,35+8*sin(2*k),
            if(prev==null) 0.0 else hypot(lat-prev.lat,lon-prev.lon)*111100,prev==null)
    }
}

internal fun timeLabel(seconds: Double): String {
    val s = seconds.roundToInt().coerceAtLeast(0)
    return "${s/60}:"+ (s%60).toString().padStart(2,'0')
}
internal fun pace(seconds: Double, meters: Double) =
    if(meters>0 && seconds>0) timeLabel(1000*seconds/meters) else "–:––"

internal fun dailyXp(sets: Int, meal: Boolean) =
    (if(sets>=3) 80 else if(sets>0) 60 else 0) + (if(meal) 20 else 0)

// Pure projection of the same eligible activity as XP. No separate reward ledger.
internal fun gateHealth(sets: Int, meal: Boolean): Int =
    (100 - 25 * sets.coerceIn(0, 4) - if (meal) 25 else 0).coerceAtLeast(0)
