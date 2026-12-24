package com.ahmedsoliman.asmusic.core

import kotlinx.coroutines.flow.MutableStateFlow

/** Lets code outside the screens open one: "افتح الإعدادات" in Ask Tarab. Page names are the ones in [Acts]. */
object AppNav {
    /** Asked for and not opened yet; AppRoot takes it. */
    val go = MutableStateFlow<String?>(null)
    /** A page inside Settings, taken by SettingsScreen. */
    val settings = MutableStateFlow<String?>(null)
    /** A sheet of the More tab (radio, quran, car…), taken by MoreScreen. */
    val sheet = MutableStateFlow<String?>(null)
}
