// Used by the "candidates" job: asks the converter sites with the app's own code and
// downloads what they give. kotlinc Net.kt Race.kt Converters.kt ConvertersCheck.kt
package com.ahmedsoliman.asmusic.core

import java.io.File

/** Stands in for the app's Resolver, which needs Android. */
object Resolver {
    data class Resolved(
        val url: String, val ext: String, val backend: String, val referer: String?,
        val title: String? = null, val hls: Boolean = false
    )
}

fun main() {
    for (name in Converters.NAMES) for (vid in listOf("dQw4w9WgXcQ", "EgmXTmj62ic")) {
        val t = System.currentTimeMillis()
        val r = Converters.resolve(name, vid)
        val f = File("app-$name-$vid.${r?.ext}")
        val n = r?.let { Net.download(it.url, f, it.referer) }
        println("APP $name $vid: ${r?.ext} \"${r?.title}\" $n bytes in ${System.currentTimeMillis() - t} ms")
    }
}
