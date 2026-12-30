package dev.junjo.anchor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {
    @Test fun extractsFullHttpAndHttpsUrlsWithPunctuationTrimmed() {
        assertEquals(
            "https://example.com/pay?id=42#top",
            Links.firstUrl("Pay bill https://example.com/pay?id=42#top."),
        )
        assertEquals(
            "http://localhost:8080/check",
            Links.firstUrl("Open (http://localhost:8080/check), please!"),
        )
        assertEquals(
            "https://en.wikipedia.org/wiki/ADHD_(medicine)",
            Links.firstUrl("Read https://en.wikipedia.org/wiki/ADHD_(medicine)."),
        )
        assertEquals(
            "https://en.wikipedia.org/wiki/ADHD_(medicine)",
            Links.firstUrl("(see https://en.wikipedia.org/wiki/ADHD_(medicine))"),
        )
    }

    @Test fun normalizesWwwAndCommonBareDomains() {
        assertEquals("https://www.amazon.it/orders", Links.firstUrl("Track www.amazon.it/orders"))
        assertEquals("https://forms.gle/abc123", Links.firstUrl("Fill forms.gle/abc123 tonight"))
        assertEquals("https://youtu.be/dQw4w9WgXcQ", Links.firstUrl("Watch youtu.be/dQw4w9WgXcQ"))
        assertEquals("https://poste.it", Links.firstUrl("Check poste.it."))
        assertEquals("https://example.com:8080/api", Links.firstUrl("Ping example.com:8080/api"))
    }

    @Test fun ignoresEmailsNumbersAndOrdinaryProse() {
        assertNull(Links.firstUrl("Take 2.5mg meds at 10.30"))
        assertNull(Links.firstUrl("Call Dr. Rossi about v0.7.5"))
        assertNull(Links.firstUrl("Email alice@gmail.com or bob@sub.gmail.com"))
        assertNull(Links.firstUrl("Call mom.it's urgent"))
        assertNull(Links.firstUrl("Bare https:// only"))
        assertNull(Links.firstUrl(""))
    }

    @Test fun preservesExactSpansForMultipleLinks() {
        val text = "Compare https://a.com and www.b.org/x!"
        val matches = Links.findAll(text)
        assertEquals(2, matches.size)
        assertEquals("https://a.com", text.substring(matches[0].start, matches[0].end))
        assertEquals("https://a.com", matches[0].url)
        assertEquals("www.b.org/x", text.substring(matches[1].start, matches[1].end))
        assertEquals("https://www.b.org/x", matches[1].url)
        assertTrue(matches[0].end < matches[1].start)
    }
}
