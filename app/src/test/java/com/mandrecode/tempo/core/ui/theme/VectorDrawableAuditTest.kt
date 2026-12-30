package com.mandrecode.tempo.core.ui.theme

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.mandrecode.tempo.R
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class VectorDrawableAuditTest {
    @Test
    fun givenAppIconDrawables_whenAudited_thenAllFollowRoundedVectorContract() {
        val iconFiles = drawableDirectory().listAppIconFiles()
        assertThat(iconFiles).isNotEmpty()

        iconFiles.forEach { file ->
            val root = parseXmlRoot(file)
            assertWithMessage("${file.name} root tag").that(root.tagName).isEqualTo("vector")
            assertWithMessage("${file.name} width").that(root.getAttribute(ATTR_WIDTH)).isEqualTo("24dp")
            assertWithMessage("${file.name} height").that(root.getAttribute(ATTR_HEIGHT)).isEqualTo("24dp")
            assertWithMessage("${file.name} viewportWidth")
                .that(root.getAttribute(ATTR_VIEWPORT_WIDTH))
                .isEqualTo(EXPECTED_VIEWPORT)
            assertWithMessage("${file.name} viewportHeight")
                .that(root.getAttribute(ATTR_VIEWPORT_HEIGHT))
                .isEqualTo(EXPECTED_VIEWPORT)
            assertWithMessage("${file.name} tint").that(root.getAttribute(ATTR_TINT)).isEqualTo(EXPECTED_TINT)

            val paths = root.pathElements()
            assertWithMessage("${file.name} path count").that(paths).isNotEmpty()
            paths.forEach { path ->
                assertWithMessage("${file.name} fillColor")
                    .that(path.getAttribute(ATTR_FILL_COLOR))
                    .isEqualTo(EXPECTED_FILL_COLOR)
                val pathData = path.getAttribute(ATTR_PATH_DATA)
                assertWithMessage("${file.name} pathData must use curved commands")
                    .that(CURVED_PATH_COMMAND.containsMatchIn(pathData))
                    .isTrue()
            }
        }
    }

    @Test
    fun givenDirectionalNavigationIcons_whenAudited_thenAutoMirroredIsEnabled() {
        val dir = drawableDirectory()
        DIRECTIONAL_ICONS.forEach { fileName ->
            val file = File(dir, fileName)
            assertWithMessage("$fileName must exist").that(file.exists()).isTrue()
            val root = parseXmlRoot(file)
            assertWithMessage("$fileName must set autoMirrored=true")
                .that(root.getAttribute(ATTR_AUTO_MIRRORED))
                .isEqualTo("true")
        }
    }

    @Test
    fun givenStatefulNavigationTabs_whenAudited_thenFilledAndOutlinedRoundedPairsExist() {
        val dir = drawableDirectory()
        STATEFUL_NAV_ICON_PAIRS.forEach { (filledName, outlinedName) ->
            val filled = File(dir, filledName)
            val outlined = File(dir, outlinedName)
            assertWithMessage("$filledName must exist").that(filled.exists()).isTrue()
            assertWithMessage("$outlinedName must exist").that(outlined.exists()).isTrue()
        }
    }

    @Test
    fun givenSharedUiAndTempoIcons_whenAudited_thenFilledCounterpartsExistAndAreWired() {
        val dir = drawableDirectory()
        SHARED_FILLED_PAIRS.forEach { (outlinedName, filledName) ->
            assertWithMessage("$outlinedName must exist").that(File(dir, outlinedName).exists()).isTrue()
            assertWithMessage("$filledName must exist").that(File(dir, filledName).exists()).isTrue()
        }

        val tempoIconExpected =
            mapOf(
                TempoIcon.CALENDAR to R.drawable.ic_calendar_filled,
                TempoIcon.EVENT to R.drawable.ic_event_filled,
                TempoIcon.TIMER to R.drawable.ic_timer_filled,
                TempoIcon.REMIND to R.drawable.ic_notifications_filled,
                TempoIcon.SHIELD to R.drawable.ic_shield_filled,
            )
        tempoIconExpected.forEach { (icon, expectedRes) ->
            assertWithMessage("${icon.name} must use its filled rounded drawable")
                .that(icon.iconRes)
                .isEqualTo(expectedRes)
        }
    }

    private fun drawableDirectory(): File {
        val candidates = listOf(File("src/main/res/drawable"), File("app/src/main/res/drawable"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/res/drawable from ${File(".").absolutePath}")
    }

    private fun File.listAppIconFiles(): List<File> =
        listFiles { file ->
            file.isFile &&
                file.name.startsWith("ic_") &&
                file.name.endsWith(".xml") &&
                file.name !in EXCLUDED_IC_DRAWABLES
        }.orEmpty().sortedBy { it.name }

    private fun parseXmlRoot(file: File): Element {
        val factory = DocumentBuilderFactory.newInstance()
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    private fun Element.pathElements(): List<Element> {
        val nodes = getElementsByTagName("path")
        return List(nodes.length) { index -> nodes.item(index) as Element }
    }

    companion object {
        private const val ATTR_WIDTH = "android:width"
        private const val ATTR_HEIGHT = "android:height"
        private const val ATTR_VIEWPORT_WIDTH = "android:viewportWidth"
        private const val ATTR_VIEWPORT_HEIGHT = "android:viewportHeight"
        private const val ATTR_TINT = "android:tint"
        private const val ATTR_AUTO_MIRRORED = "android:autoMirrored"
        private const val ATTR_FILL_COLOR = "android:fillColor"
        private const val ATTR_PATH_DATA = "android:pathData"
        private const val EXPECTED_VIEWPORT = "960"
        private const val EXPECTED_TINT = "?android:attr/colorControlNormal"
        private const val EXPECTED_FILL_COLOR = "@android:color/white"

        private val CURVED_PATH_COMMAND = Regex("[QqCcAa]")

        private val EXCLUDED_IC_DRAWABLES =
            setOf(
                "ic_launcher_foreground.xml",
                "ic_add_task_widget_preview.xml",
            )

        private val DIRECTIONAL_ICONS =
            listOf(
                "ic_arrow_back.xml",
                "ic_chevron_right.xml",
            )

        private val STATEFUL_NAV_ICON_PAIRS =
            listOf(
                "ic_focus.xml" to "ic_focus_outlined.xml",
                "ic_routine.xml" to "ic_routine_outlined.xml",
                "ic_tasks.xml" to "ic_tasks_outlined.xml",
            )

        private val SHARED_FILLED_PAIRS =
            listOf(
                "ic_calendar.xml" to "ic_calendar_filled.xml",
                "ic_event.xml" to "ic_event_filled.xml",
                "ic_timer.xml" to "ic_timer_filled.xml",
                "ic_notifications.xml" to "ic_notifications_filled.xml",
                "ic_shield.xml" to "ic_shield_filled.xml",
            )
    }
}
