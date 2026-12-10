package com.harleytg.puppyclicker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The widget decodes its streamed puppy PNG through a two-pass
 * BitmapFactory decode (bounds, then a power-of-two inSampleSize). These
 * tests pin the sample-size math behind PuppyHomeWidgetProvider.views(),
 * which Play Vitals flagged for decoding without BitmapFactory.Options.
 */
class PuppyHomeWidgetBitmapTest {
    @Test
    fun fullResolutionArtworkIsSampledDown() {
        // 4000 px long edge: 4000/2=2000 and 4000/4=1000 are still >= 512,
        // 4000/8=500 is not, so the sample size is 4 (decoded edge 1000).
        assertEquals(4, PuppyHomeWidgetProvider.widgetSampleSize(4000, 2000))
        assertEquals(4, PuppyHomeWidgetProvider.widgetSampleSize(2000, 4000))
    }

    @Test
    fun decodedLongEdgeLandsBetweenCapAndTwiceCap() {
        val sample = PuppyHomeWidgetProvider.widgetSampleSize(3000, 3000)
        val decoded = 3000 / sample
        assertEquals(750, decoded)
        assertTrue(decoded >= PuppyHomeWidgetProvider.WIDGET_BITMAP_MAX_PX)
        assertTrue(decoded < PuppyHomeWidgetProvider.WIDGET_BITMAP_MAX_PX * 2)
    }

    @Test
    fun smallImagesDecodeAtFullSize() {
        assertEquals(1, PuppyHomeWidgetProvider.widgetSampleSize(512, 512))
        assertEquals(1, PuppyHomeWidgetProvider.widgetSampleSize(100, 50))
        assertEquals(2, PuppyHomeWidgetProvider.widgetSampleSize(1024, 768))
    }

    @Test
    fun invalidDimensionsFallBackToFullDecode() {
        assertEquals(1, PuppyHomeWidgetProvider.widgetSampleSize(0, 0))
        assertEquals(1, PuppyHomeWidgetProvider.widgetSampleSize(-5, 100))
    }
}
