package com.ahmedsoliman.asmusic.core

import android.content.Context
import java.util.Calendar

/**
 * "Radio for right now": picks a mood from the time of day, the day of the week and
 * what you are doing (the car's Bluetooth connected, the phone charging), then builds
 * a set from your library with the AI DJ, or from your habits when no AI is set up.
 */
object ContextRadio {

    data class Pick(val mood: String, val title: String, val hint: String)

    fun now(ctx: Context): Pick {
        val c = Calendar.getInstance()
        val h = c.get(Calendar.HOUR_OF_DAY)
        val day = c.get(Calendar.DAY_OF_WEEK)
        val inCar = runCatching { CarBluetooth.connectedNow(ctx) }.getOrDefault(false)
        return when {
            inCar -> Pick("driving, steady energy, sing-along", "On the road", "Songs for the drive")
            day == Calendar.FRIDAY && h in 12..23 -> Pick("feel-good, relaxed weekend, family", "Friday vibes", "Easy and happy")
            (day == Calendar.THURSDAY || day == Calendar.SATURDAY) && h >= 19 -> Pick("party, dance, high energy", "Weekend night", "Turn it up")
            h in 5..9 -> Pick("calm morning, gentle, uplifting", "Good morning", "A soft start")
            h in 10..16 -> Pick("focus, steady, background for work", "Focus time", "Keep going")
            h in 17..20 -> Pick("upbeat, energy, wind down after work", "Evening", "Shake off the day")
            h in 21..23 -> Pick("relaxed, romantic, mellow", "Tonight", "Slow it down")
            else -> Pick("slow, sleepy, soft", "Late night", "Quiet and low")
        }
    }

    /** Blocking (the AI call): the songs for [mood]. */
    fun build(library: Library, ai: AiCore, mood: String): List<Song> =
        runCatching { Smart.dj(mood, library, ai) }.getOrDefault(emptyList())
}
