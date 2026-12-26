package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.core.BioPick.Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BioPickTest {
    private fun title(names: List<String>, vararg p: Page) = BioPick.pick(names, p.toList())?.title

    @Test fun oneNameManyPages() = assertEquals("شيرين عبد الوهاب", title(
        listOf("شيرين"),
        Page("شيرين (توضيح)", "صفحة توضيح لويكيميديا", "قد يُقصد من شيرين ما يلي: مغنية", unclear = true),
        Page("شيرين رضا", "ممثلة مصرية", "شيرين رضا ممثلة مصرية."),
        Page("شيرين عبد الوهاب", "مطربة وممثلة مصرية", "شيرين عبد الوهاب مغنية وممثلة مصرية")))

    @Test fun theirNameBeforeTheirWork() {
        assertEquals("أنغام", title(listOf("Angham", "أنغام"), Page("أنغام (فلم)", "فلم مصري أُنتج عام 1986", "أنغام فيلم موسيقي"), Page("أنغام", "مطربة مصرية", "مغنية مصرية")))
        assertNull(title(listOf("عمرو دياب"), Page("قائمة تسجيلات عمرو دياب", "ديسكوغرافيا", "قام المغني المصري عمرو دياب بإصدار"), Page("عمرو مصطفى", "ملحن ومغني مصري", "ملحن مثل عمرو دياب")))
        assertEquals("Amr Diab", title(listOf("Amr Diab"), Page("Allem Alby", "2003 studio album by Amr Diab", "album"), Page("Amr Diab", "Egyptian singer and actor (born 1961)", "is an Egyptian singer")))
    }

    @Test fun cutsAtASentence() {
        assertEquals("جملة.", BioPick.shorten(" جملة. "))
        val s = BioPick.shorten("كلمة ".repeat(60).trim() + ". " + "تانية ".repeat(200), 500)
        assertTrue(s.endsWith(".")); assertTrue(s.length <= 500)
    }
}
