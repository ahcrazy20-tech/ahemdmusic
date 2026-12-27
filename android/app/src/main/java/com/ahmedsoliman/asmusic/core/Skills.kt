package com.ahmedsoliman.asmusic.core

/**
 * Bigger jobs "Ask Tarab" knows how to do well. The AI sees only the short list ([menu]) and
 * asks for the steps of the one it needs with the look "skill", so the prompt stays small.
 * Every tool named in the steps must exist: checked in SkillsTest.
 */
object Skills {

    data class Skill(val whenTo: String, val steps: String)

    val ALL: Map<String, Skill> = linkedMapOf(
        "party" to Skill(
            "a party, a wedding, guests dancing",
            "1) `play_sound` value=lively when they have enough songs, otherwise `play` value=\"party, dance\". 2) `setting` value=crossfade n=6. 3) `eq` value=BASS. 4) `repeat` value=all. If they want one mix without gaps to keep or take along: `party` instead."
        ),
        "workout" to Skill(
            "gym, running, sport",
            "1) `play_sound` value=run for running, value=lively for the gym. 2) `eq` value=BASS. Minutes given: `sleep` n=those minutes."
        ),
        "sleep" to Skill(
            "going to sleep, relaxing in bed",
            "1) `play_sound` value=calm, or `quran` when they ask for it. 2) `volume` n=25. 3) `sleep` n=30 or the minutes they said. 4) `setting` value=night_sound on=true."
        ),
        "trip" to Skill(
            "a car trip or a long way",
            "1) `play_minutes` n=the length in minutes (an hour when not said). 2) `setting` value=crossfade n=5. No internet on the way: `playlist_make`, then `playlist_grow` so it is all on the phone. 3) `open` value=car when they are driving now."
        ),
        "discover" to Skill(
            "bored of their songs, wants new music or new singers",
            "1) look `listening`. 2) Think of 3 singers close to that taste whom they don't play yet; look `top_songs` for each. 3) `play_songs` with 9 to 12 of those O refs, taking turns between the singers. Say in one line why these."
        ),
        "artist_mix" to Skill(
            "the best of one or more singers",
            "1) look `top_songs` for each singer. 2) To hear it now: `play_songs` with the refs, best known first. To keep it: `playlist_make` with all the singers, then `playlist_grow`."
        ),
        "tidy" to Skill(
            "clean up or sort out the library",
            "1) `duplicates_remove` (they are asked first). 2) `playlist_merge` without a list. 3) `better_copies`. 4) `downloads_clear`."
        ),
        "sound_fix" to Skill(
            "the sound is bad, weak, unclear or too bassy",
            "1) look `app_state`. 2) Weak: `setting` value=louder n=5. Words unclear: `eq` value=VOCAL. Too much bass: `eq` value=FLAT. Songs differ in loudness: `setting` value=same_volume on=true. Bad recording: `better_copies`. Change only what fits what they said."
        ),
        "find_forgotten" to Skill(
            "a song whose name they forgot, a tune or a line they remember",
            "1) look `which_song` with the line, then again with other words if nothing fits. 2) One clear hit: play it by its ref. Two or three: `clarify` with them. A tune playing near them: `open` value=identify."
        ),
        "memories" to Skill(
            "old songs, nostalgia, what they used to hear",
            "1) look `find_songs` value=most_played n=25 and look `recent`. 2) `play_songs` with S refs that are often played and not in the recent ones. Nothing fits: `play` with n=1 and a singer they like."
        )
    )

    /** One line each, for the prompt. */
    fun menu(): String = ALL.entries.joinToString("; ") { "${it.key} (${it.value.whenTo})" }

    fun steps(name: String): String =
        ALL[name.trim().lowercase()]?.steps ?: "no such skill; there are: " + ALL.keys.joinToString(", ")

    /** The tools the steps name, in backticks. */
    internal fun tools(s: Skill): List<String> = Regex("`(\\w+)`").findAll(s.steps).map { it.groupValues[1] }.toList()
}
