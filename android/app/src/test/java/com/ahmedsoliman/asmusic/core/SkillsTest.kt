package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Every tool the AI is told about must really do something: a name nobody handles only answers "I didn't catch that". */
class SkillsTest {

    private fun code(file: String): String {
        val path = "src/main/java/com/ahmedsoliman/asmusic/$file"
        return listOf(path, "app/$path", "/home/user/ahemdmusic/android/app/$path").map { File(it) }.first { it.exists() }.readText()
    }

    @Test fun `every action is carried out somewhere`() {
        val hands = code("core/AppControl.kt").substringAfter("suspend fun run(").substringBefore("fun question(") +
            code("core/AskTarab.kt").substringAfter("private suspend fun music(").substringBefore("private suspend fun info(")
        // these four are handled while the plan is read
        for (a in Acts.KNOWN.keys - setOf("undo", "clarify", "ask")) assertTrue(a, Regex("\"$a\"[^\\n]*->").containsMatchIn(hands))
    }

    @Test fun `every look has an answer`() {
        val eyes = code("core/AgentTools.kt")
        for (l in Agent.LOOKS.keys) assertTrue(l, "\"$l\" ->" in eyes)
    }

    @Test fun `every setting can be switched`() {
        val part = code("core/AppControl.kt").substringAfter("private suspend fun setting(")
        for (s in Acts.SETTINGS) assertTrue(s, "\"${s.substringBefore(' ')}\" ->" in part)
    }

    @Test fun `every page opens`() {
        val ui = code("ui/App.kt") + code("ui/MoreScreen.kt")
        for (p in Acts.pages.filter { !it.startsWith("settings:") }) assertTrue(p, "\"$p\"" in ui)
        val settings = code("ui/SettingsScreen.kt")
        for (p in Acts.pages.filter { it.startsWith("settings:") }) assertTrue(p, "\"${p.substringAfter(':')}\"" in settings)
    }

    @Test fun `the skills only use tools that exist`() {
        for ((name, s) in Skills.ALL) {
            val tools = Skills.tools(s)
            assertTrue(name, tools.isNotEmpty())
            for (t in tools) assertTrue("$name: $t", t in Acts.KNOWN || t in Agent.LOOKS)
            for (v in Regex("`setting` value=(\\w+)").findAll(s.steps).map { it.groupValues[1] }) assertTrue("$name: $v", Acts.SETTINGS.any { it.substringBefore(' ') == v })
        }
        assertTrue("crossfade" in Skills.steps("Party ") && "party" in Skills.steps("nothing like it"))
    }
}
