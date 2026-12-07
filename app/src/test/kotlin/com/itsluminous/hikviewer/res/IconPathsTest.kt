package com.itsluminous.hikviewer.res

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * The top bar's logo (`ic_app_logo.xml`) is the launcher icon's glyph (`ic_launcher_foreground.xml`)
 * with its margin cut away: the same paths and colours in a smaller viewport. Changing one file
 * without the other would give the bar a logo that is not the app's icon.
 */
class IconPathsTest {
    private fun attributes(
        name: String,
        attribute: String,
    ): List<String> = Regex("""android:$attribute="([^"]*)"""")
        .findAll(File("src/main/res/drawable/$name.xml").readText())
        .map { it.groupValues[1] }
        .toList()

    @Test
    fun `the bar logo draws the launcher glyph's paths in the launcher glyph's colours`() {
        for (attribute in listOf("pathData", "fillColor")) {
            val launcher = attributes("ic_launcher_foreground", attribute)
            assertThat(launcher).isNotEmpty()
            assertThat(attributes("ic_app_logo", attribute)).containsExactlyElementsIn(launcher).inOrder()
        }
    }

    @Test
    fun `the bar logo's viewport is the launcher glyph's outer circle, edge to edge`() {
        // The outer ring starts at its top point: "M<cx>,<top>a<r>,<r> ...".
        val outer = attributes("ic_launcher_foreground", "pathData").first()
        val ring = checkNotNull(Regex("""M(\d+),(\d+)a(\d+),""").find(outer)) { "no ring in $outer" }
        val (centreX, top, radius) = ring.destructured.toList().map { it.toInt() }
        val left = centreX - radius
        assertThat(attributes("ic_app_logo", "viewportWidth")).containsExactly("${2 * radius}")
        assertThat(attributes("ic_app_logo", "viewportHeight")).containsExactly("${2 * radius}")
        assertThat(attributes("ic_app_logo", "translateX")).containsExactly("${-left}")
        assertThat(attributes("ic_app_logo", "translateY")).containsExactly("${-top}")
    }
}
