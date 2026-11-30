// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The tools of S-03, in the fixed order of the tool row and of TalkBack (04): Select, Highlight, Underline, Strike-out, Squiggly, Pen, Highlighter pen, Eraser.
 * **Added in WO-17 (m4a-annotation-core), in its interface commit.**
 */
enum class ToolKind {
    Select, Highlight, Underline, StrikeOut, Squiggly, Pen, HighlighterPen, Eraser;

    /** The markup this tool makes when it is dragged across text, or null. */
    val markup: MarkupKind?
        get() = when (this) {
            Highlight -> MarkupKind.Highlight
            Underline -> MarkupKind.Underline
            StrikeOut -> MarkupKind.StrikeOut
            Squiggly -> MarkupKind.Squiggly
            else -> null
        }

    /** True for the tools that draw: one finger or the stylus makes a stroke (WO-20). */
    val drawsInk: Boolean get() = this == Pen || this == HighlighterPen

    /** True for the tools that take the one-finger drag away from scrolling (the markups, the pens and the eraser; Select leaves it to the viewer). */
    val takesOneFingerDrag: Boolean get() = this != Select
}

/**
 * What one tool draws with (F-44): a colour, a thickness and an opacity.
 *
 * @property colorArgb 0xAARRGGBB, full alpha (the opacity is apart).
 * @property thicknessPt the line's width in PDF points; ignored by the text markups.
 * @property opacity 0 to 1; for the highlighter tools (the pens' is 1).
 */
data class ToolStyle(val colorArgb: Int, val thicknessPt: Float, val opacity: Float) {
    init {
        require(opacity in 0f..1f) { "An opacity is 0 to 1: $opacity" }
        require(thicknessPt > 0f) { "A thickness is above 0: $thicknessPt" }
    }
}

/** One preset colour of F-44: a stable [key] (lower case, for example `"yellow"`) and its [argb] (full alpha). The spoken name is a string of each feature, looked up by [key]. */
data class NamedColour(val key: String, val argb: Int)

/** The three families of line thickness: the line of an underline, a strike-out or a squiggly; the pen; the highlighter pen. */
enum class ThicknessFamily { Line, Pen, HighlighterPen }

/**
 * **F-44's presets, in one place** (WO-17, MIN-1 of the interface review): the two lists of eight named colours, the five named thicknesses of each family, the opacity steps, and the
 * nearest named colour to any colour (SH-06 names the colour of another app's annotation). WO-18 (the active-tool line, SH-06) and WO-19 (SH-02) both read it; the spoken names
 * ("Yellow", "Extra fine") stay strings in each feature's resources, keyed by [NamedColour.key] and [thicknessKeys]. The values of the colours are our choice (the design gives names only).
 */
object ToolPalette {
    /** Highlight, Underline, Strike-out, Squiggly and Highlighter pen (F-44), in the order of SH-02. */
    val markupColours: List<NamedColour> = listOf(
        NamedColour("yellow", 0xFFFFEB3B.toInt()),
        NamedColour("orange", 0xFFFB8C00.toInt()),
        NamedColour("red", 0xFFE53935.toInt()),
        NamedColour("pink", 0xFFEC407A.toInt()),
        NamedColour("purple", 0xFF8E24AA.toInt()),
        NamedColour("blue", 0xFF1E88E5.toInt()),
        NamedColour("teal", 0xFF00897B.toInt()),
        NamedColour("green", 0xFF43A047.toInt()),
    )

    /** The Pen (F-44), in the order of SH-02. */
    val penColours: List<NamedColour> = listOf(
        NamedColour("black", 0xFF000000.toInt()),
        NamedColour("grey", 0xFF757575.toInt()),
        NamedColour("red", 0xFFE53935.toInt()),
        NamedColour("orange", 0xFFFB8C00.toInt()),
        NamedColour("green", 0xFF43A047.toInt()),
        NamedColour("teal", 0xFF00897B.toInt()),
        NamedColour("blue", 0xFF1E88E5.toInt()),
        NamedColour("purple", 0xFF8E24AA.toInt()),
    )

    /** The keys of the five thicknesses, thinnest first: Extra fine, Fine, Medium, Bold, Extra bold. The same five keys name the steps of every family. */
    val thicknessKeys: List<String> = listOf("extra_fine", "fine", "medium", "bold", "extra_bold")

    /** The index of "medium" in [thicknessKeys]: the default step. */
    const val MEDIUM = 2

    /** The five steps of [family] in points, thinnest first. */
    fun thicknessSteps(family: ThicknessFamily): List<Float> = when (family) {
        ThicknessFamily.Line -> listOf(0.5f, 0.75f, 1f, 1.5f, 2f)
        ThicknessFamily.Pen -> listOf(0.5f, 1f, 2f, 3.5f, 6f)
        ThicknessFamily.HighlighterPen -> listOf(6f, 9f, 12f, 16f, 22f)
    }

    /** The opacity steps of the highlighter tools: 10 % to 100 % in 10 % steps (F-44). */
    val opacitySteps: List<Float> = (1..10).map { it / 10f }

    /** The colours [tool] offers: its list, or none for the tools that draw nothing coloured (Select, Eraser). */
    fun coloursOf(tool: ToolKind): List<NamedColour> = when (tool) {
        ToolKind.Pen -> penColours
        ToolKind.Select, ToolKind.Eraser -> emptyList()
        else -> markupColours
    }

    /**
     * The thickness family of [tool], or null when its thickness means nothing: **the four text markups have none** (cycle 64 round 2, F-44: the engine's markup has no line width, so a thickness would do nothing; the tool line and SH-02 offer none),
     * and Select and the Eraser draw no line.
     */
    fun thicknessFamilyOf(tool: ToolKind): ThicknessFamily? = when (tool) {
        ToolKind.Underline, ToolKind.StrikeOut, ToolKind.Squiggly -> null
        ToolKind.Pen -> ThicknessFamily.Pen
        ToolKind.HighlighterPen -> ThicknessFamily.HighlighterPen
        ToolKind.Highlight, ToolKind.Select, ToolKind.Eraser -> null
    }

    /** True for the tools that have an opacity to choose (the highlighter tools: Highlight and Highlighter pen). */
    fun hasOpacity(tool: ToolKind): Boolean = tool == ToolKind.Highlight || tool == ToolKind.HighlighterPen

    /**
     * The named colour of [colours] nearest to [argb] (the alpha is ignored; the distance is the sum of the squares of the red, green and blue differences; the first of two equal ones wins).
     * SH-06 uses it to say the colour of another app's annotation.
     */
    fun nearestColour(argb: Int, colours: List<NamedColour> = markupColours): NamedColour {
        require(colours.isNotEmpty()) { "There are no colours to choose from" }
        return colours.minBy { distance(it.argb, argb) }
    }

    /** The named colour of [tool]'s list nearest to [argb], or null for a tool with no colours. */
    fun nearestColour(argb: Int, tool: ToolKind): NamedColour? = coloursOf(tool).takeIf { it.isNotEmpty() }?.let { nearestColour(argb, it) }

    private fun distance(a: Int, b: Int): Long {
        val dr = ((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)
        val dg = ((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)
        val db = (a and 0xFF) - (b and 0xFF)
        return (dr * dr + dg * dg + db * db).toLong()
    }
}

/**
 * The style a tool starts with, **taken from [ToolPalette]** (F-44): Highlight 40 % and Highlighter pen 50 % yellow; the markups' lines red; the Pen black; each at its "medium"
 * thickness. So a default is always one of the choices SH-02 shows.
 */
object ToolStyleDefaults {
    fun of(tool: ToolKind): ToolStyle {
        val colour = when (tool) {
            ToolKind.Pen -> ToolPalette.penColours.first { it.key == "black" }
            ToolKind.Underline, ToolKind.StrikeOut, ToolKind.Squiggly -> ToolPalette.markupColours.first { it.key == "red" }
            ToolKind.Highlight, ToolKind.HighlighterPen -> ToolPalette.markupColours.first { it.key == "yellow" }
            ToolKind.Select, ToolKind.Eraser -> ToolPalette.penColours.first { it.key == "black" }
        }
        val family = ToolPalette.thicknessFamilyOf(tool)
        // a tool with no thickness of its own (Highlight, Select, Eraser) gets the medium line step: what it draws ignores the value
        val thickness = if (family == null) ToolPalette.thicknessSteps(ThicknessFamily.Line)[ToolPalette.MEDIUM] else ToolPalette.thicknessSteps(family)[ToolPalette.MEDIUM]
        val opacity = when (tool) {
            ToolKind.Highlight -> 0.4f
            ToolKind.HighlighterPen -> 0.5f
            else -> 1f
        }
        return ToolStyle(colour.argb, thickness, opacity)
    }
}

/**
 * Each tool's remembered style (F-44). **WO-19 implements it** in `data/store` (the choices survive a restart); WO-18 and WO-20 read it. [styleOf] gives the default of the tool until the
 * user chose another ([ToolStyleDefaults]).
 *
 * **It is observable** (MIN-2 of the interface review): [styleVersion] rises by one each time any tool's style changes, so a screen that shows a style (S-03's active-tool line, SH-02) reads
 * [styleOf] again when it sees a new version. An implementation sets it in the same step as the change, and a version is never reused.
 */
interface ToolStyles {
    fun styleOf(tool: ToolKind): ToolStyle

    fun setStyle(tool: ToolKind, style: ToolStyle)

    /** A number that rises each time a style changes (it starts at 0). */
    val styleVersion: StateFlow<Long>
}

/** A [ToolStyles] that keeps its choices in memory, for tests and for a window with no store yet. */
class InMemoryToolStyles : ToolStyles {
    private val styles = HashMap<ToolKind, ToolStyle>()
    private val version = MutableStateFlow(0L)

    override val styleVersion: StateFlow<Long> = version.asStateFlow()

    @Synchronized override fun styleOf(tool: ToolKind): ToolStyle = styles[tool] ?: ToolStyleDefaults.of(tool)

    @Synchronized override fun setStyle(tool: ToolKind, style: ToolStyle) {
        if (styleOf(tool) == style) return // nothing changed: nobody is told
        styles[tool] = style
        version.value += 1
    }
}

/**
 * **The tool switch:** which tool is chosen. WO-18's tool row sets it and WO-20's input reads it, each when a touch begins. **It is observable** (MIN-2 of the interface review): [toolChanges]
 * always holds the chosen tool and tells a screen the moment it changes (07's Back-gesture band while a drawing or marking tool is active; S-03's active-tool line). [ToolKind.Select]
 * is the tool of reading and selecting (no markup, no ink). [tool] and [toolChanges] always agree.
 */
interface ActiveTool {
    var tool: ToolKind

    /** The chosen tool, as a flow: its value is [tool], and it emits when [tool] is set to another tool. */
    val toolChanges: StateFlow<ToolKind>
}

/** An [ActiveTool] kept in memory: the default, and what a test sets directly. */
class SimpleActiveTool(initial: ToolKind = ToolKind.Select) : ActiveTool {
    private val state = MutableStateFlow(initial)

    override val toolChanges: StateFlow<ToolKind> = state.asStateFlow()

    override var tool: ToolKind
        get() = state.value
        set(value) {
            state.value = value
        }
}

/**
 * **The stylus setting** (F-84, S-06 "Draw with stylus only"): when on, only a stylus draws and a finger scrolls. **WO-19 implements it** in `data/store`; WO-20 reads it. Off by default.
 */
interface StylusPrefs {
    var drawWithStylusOnly: Boolean
}

/** A [StylusPrefs] that keeps the choice in memory: the default of a window with no store yet (off). */
class InMemoryStylusPrefs(@Volatile override var drawWithStylusOnly: Boolean = false) : StylusPrefs
