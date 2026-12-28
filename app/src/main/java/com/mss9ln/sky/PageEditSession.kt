package com.mss9ln.sky

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToInt

// The activity ViewModel owns just the current edit. A large list of marks must
// never enter saved instance state. Bitmaps and unfinished gestures stay in Compose.
internal sealed class PageEditSession(private val draftId: String, val page: Page) {
    // A retake can keep the page ID while replacing the image and its coordinates.
    fun matches(draft: String, current: Page?) = draft == draftId && current === page
    abstract fun result(): Page

    class Cleanup(draft: String, page: Page) : PageEditSession(draft, page) {
        var spots by mutableStateOf(page.spots)
        override fun result() = page.copy(spots = spots)
    }

    class Markup(draft: String, page: Page) : PageEditSession(draft, page) {
        var marks by mutableStateOf(page.marks)
        var tool by mutableStateOf(MarkTool.LINE)
        override fun result() = page.copy(marks = marks)
    }

    class Tones(draft: String, page: Page) : PageEditSession(draft, page) {
        var brightness by mutableFloatStateOf(page.tones.brightness.toFloat())
        var contrast by mutableFloatStateOf(page.tones.contrast.toFloat())
        override fun result() = page.copy(tones = ToneAdjustments(brightness.roundToInt(), contrast.roundToInt()))
    }
}
